import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/chat/chat_message.dart';
import 'package:hermes_voice_proxy/chat/conversation_controller.dart';
import 'package:hermes_voice_proxy/hermes/hermes_models.dart';

import '../support/fakes_chat.dart';

void main() {
  late FakeHermesApi api;
  late InMemoryConversationStore store;

  setUp(() {
    api = FakeHermesApi();
    store = InMemoryConversationStore();
  });

  List<MessageRole> roles(ConversationState s) => [
    for (final m in s.messages) m.role,
  ];

  test('happy path: messages, deltas, session id and history', () async {
    final c = makeContainer(api: api, store: store);
    final ctl = c.read(conversationControllerProvider.notifier);

    final deltas = <String>[];
    var closed = false;
    ctl.send('  Hello  ').listen(deltas.add, onDone: () => closed = true);

    var s = c.read(conversationControllerProvider);
    expect(s.busy, isTrue);
    expect(s.messages.map((m) => m.text), ['Hello', '']);
    expect(s.messages.last.status, MessageStatus.pending);
    expect(s.messages.first.origin, MessageOrigin.typed);
    expect(api.last.sessionId, isNull);
    expect(api.last.messages.map((m) => '${m.role}:${m.content}'), [
      'user:Hello',
    ]);

    api.last
      ..open('sess-1')
      ..delta('Hi ')
      ..delta('there');
    await flush();
    s = c.read(conversationControllerProvider);
    expect(s.sessionId, 'sess-1');
    expect(s.messages.last.text, 'Hi there');
    expect(deltas, ['Hi ', 'there']);

    api.last.done();
    await flush();
    s = c.read(conversationControllerProvider);
    expect(s.busy, isFalse);
    expect(s.messages.last.status, MessageStatus.complete);
    expect(closed, isTrue);
    expect(store.saved!.messages.last.status, MessageStatus.complete);
    expect(store.saved!.sessionId, 'sess-1');

    ctl.send('And now?', origin: MessageOrigin.spoken).listen((_) {});
    expect(api.last.sessionId, 'sess-1');
    expect(api.last.messages.map((m) => '${m.role}:${m.content}'), [
      'user:Hello',
      'assistant:Hi there',
      'user:And now?',
    ]);
    expect(
      c.read(conversationControllerProvider).messages[2].origin,
      MessageOrigin.spoken,
    );
    api.last.done();
    await flush();
  });

  test('empty text is ignored', () async {
    final c = makeContainer(api: api);
    final stream = c.read(conversationControllerProvider.notifier).send('  ');
    expect(await stream.toList(), isEmpty);
    expect(c.read(conversationControllerProvider).messages, isEmpty);
    expect(api.turns, isEmpty);
  });

  test('single-chunk reply after keepalives', () async {
    final c = makeContainer(api: api);
    final deltas = <String>[];
    c
        .read(conversationControllerProvider.notifier)
        .send('Q')
        .listen(deltas.add);
    api.last
      ..open('s')
      ..keepAlive()
      ..keepAlive();
    await flush();
    expect(c.read(conversationControllerProvider).messages.last.text, '');
    expect(c.read(conversationControllerProvider).busy, isTrue);
    api.last
      ..delta('The whole answer.')
      ..done();
    await flush();
    final s = c.read(conversationControllerProvider);
    expect(deltas, ['The whole answer.']);
    expect(s.messages.last.status, MessageStatus.complete);
    expect(s.busy, isFalse);
  });

  test('tool progress adds one row per invocation before the reply', () async {
    final c = makeContainer(api: api);
    c.read(conversationControllerProvider.notifier).send('Q').listen((_) {});
    api.last
      ..open('s')
      ..tool('_thinking', 'started')
      ..tool('read_file', 'started')
      ..tool('read_file', 'completed')
      ..tool('terminal', 'started')
      ..tool('terminal', 'running')
      ..tool('terminal', 'completed')
      ..tool('read_file', 'started')
      ..delta('done')
      ..done();
    await flush();
    final s = c.read(conversationControllerProvider);
    expect(roles(s), [
      MessageRole.user,
      MessageRole.tool,
      MessageRole.tool,
      MessageRole.tool,
      MessageRole.assistant,
    ]);
    expect(
      s.messages
          .where((m) => m.role == MessageRole.tool)
          .map((m) => m.toolName),
      ['read_file', 'terminal', 'read_file'],
    );
    // Tool rows are not sent back as history.
    c.read(conversationControllerProvider.notifier).send('next').listen((_) {});
    expect(api.last.messages.map((m) => m.role), ['user', 'assistant', 'user']);
    api.last.done();
    await flush();
  });

  group('error mapping', () {
    final cases = <String, HermesException>{
      'Hermes rejected the API key.': const HermesUnauthorized(),
      'Could not reach Hermes.': const HermesUnreachable(),
      'Hermes stopped responding.': const HermesTimeout(),
      'Server returned HTTP 500.': const HermesHttpError(500),
    };
    cases.forEach((message, error) {
      test(message, () async {
        final c = makeContainer(api: api, store: store);
        final events = <String>[];
        var closed = false;
        c
            .read(conversationControllerProvider.notifier)
            .send('Q')
            .listen(
              events.add,
              onError: (Object e) => events.add('error:${e.runtimeType}'),
              onDone: () => closed = true,
            );
        api.last
          ..open('s')
          ..delta('partial');
        await flush();
        api.last.fail(error);
        await flush();
        final s = c.read(conversationControllerProvider);
        expect(s.busy, isFalse);
        expect(s.messages.last.status, MessageStatus.failed);
        expect(s.messages.last.text, 'partial');
        expect(s.messages.last.error, message);
        expect(events, ['partial', 'error:${error.runtimeType}']);
        expect(closed, isTrue);
        expect(store.saved!.messages.last.status, MessageStatus.failed);
      });
    });
  });

  test('cancel() aborts the request and closes the stream cleanly', () async {
    final c = makeContainer(api: api, store: store);
    final ctl = c.read(conversationControllerProvider.notifier);
    final deltas = <String>[];
    var closed = false;
    Object? error;
    ctl
        .send('Q')
        .listen(
          deltas.add,
          onError: (Object e) => error = e,
          onDone: () => closed = true,
        );
    api.last
      ..open('s')
      ..delta('part');
    await flush();

    await ctl.cancel();
    await flush();
    final s = c.read(conversationControllerProvider);
    expect(api.last.cancelled, isTrue);
    expect(s.busy, isFalse);
    expect(s.messages.last.status, MessageStatus.cancelled);
    expect(s.messages.last.text, 'part');
    expect(closed, isTrue);
    expect(error, isNull);
    expect(store.saved!.messages.last.status, MessageStatus.cancelled);

    // Idle: no-op.
    final saves = store.saves;
    await ctl.cancel();
    expect(store.saves, saves);
  });

  test('send while busy cancels the first turn', () async {
    final c = makeContainer(api: api);
    final ctl = c.read(conversationControllerProvider.notifier);
    var firstClosed = false;
    ctl.send('one').listen((_) {}, onDone: () => firstClosed = true);
    api.last.open('s');
    await flush();
    final first = api.last;

    ctl.send('two').listen((_) {});
    await flush();
    expect(first.cancelled, isTrue);
    expect(firstClosed, isTrue);
    final s = c.read(conversationControllerProvider);
    expect(s.busy, isTrue);
    expect(s.messages.map((m) => m.status), [
      MessageStatus.complete,
      MessageStatus.cancelled,
      MessageStatus.complete,
      MessageStatus.pending,
    ]);
    // The cancelled reply is not part of the history.
    expect(api.last.messages.map((m) => m.content), ['one', 'two']);

    // Late events of the first turn are ignored.
    first.controller.add(const ChatTextDelta('stale'));
    api.last
      ..delta('fresh')
      ..done();
    await flush();
    expect(c.read(conversationControllerProvider).messages.last.text, 'fresh');
  });

  test('not connected fails the reply and the stream', () async {
    final c = makeContainer(api: null, store: store);
    Object? error;
    var closed = false;
    c
        .read(conversationControllerProvider.notifier)
        .send('Q')
        .listen(
          (_) {},
          onError: (Object e) => error = e,
          onDone: () => closed = true,
        );
    await flush();
    expect(error, isA<StateError>());
    expect((error! as StateError).message, 'Not connected to a Hermes server.');
    expect(closed, isTrue);
    final s = c.read(conversationControllerProvider);
    expect(s.busy, isFalse);
    expect(s.messages.last.status, MessageStatus.failed);
    expect(s.messages.last.error, 'Not connected to a Hermes server.');
  });

  test('empty reply is a failure', () async {
    final c = makeContainer(api: api);
    c.read(conversationControllerProvider.notifier).send('Q').listen((_) {});
    api.last
      ..open('s')
      ..keepAlive()
      ..done();
    await flush();
    final m = c.read(conversationControllerProvider).messages.last;
    expect(m.status, MessageStatus.failed);
    expect(m.error, 'Hermes returned an empty reply.');
    expect(c.read(conversationControllerProvider).busy, isFalse);
  });

  test('404 with a session id retries once without it', () async {
    final c = makeContainer(
      api: api,
      initial: const ConversationState(sessionId: 'old'),
    );
    final deltas = <String>[];
    c
        .read(conversationControllerProvider.notifier)
        .send('Q')
        .listen(deltas.add);
    expect(api.turns, hasLength(1));
    expect(api.last.sessionId, 'old');
    api.last.fail(const HermesHttpError(404));
    await flush();
    expect(api.turns, hasLength(2));
    expect(api.last.sessionId, isNull);
    expect(c.read(conversationControllerProvider).sessionId, isNull);
    expect(c.read(conversationControllerProvider).busy, isTrue);

    api.last
      ..open('new')
      ..delta('ok')
      ..done();
    await flush();
    final s = c.read(conversationControllerProvider);
    expect(s.sessionId, 'new');
    expect(s.messages.last.status, MessageStatus.complete);
    expect(deltas, ['ok']);
  });

  test('404 without a session id is an ordinary failure', () async {
    final c = makeContainer(api: api);
    c
        .read(conversationControllerProvider.notifier)
        .send('Q')
        .listen((_) {}, onError: (Object _) {});
    api.last.fail(const HermesHttpError(404));
    await flush();
    expect(api.turns, hasLength(1));
    expect(
      c.read(conversationControllerProvider).messages.last.status,
      MessageStatus.failed,
    );
  });

  test('a second 404 does not retry again', () async {
    final c = makeContainer(
      api: api,
      initial: const ConversationState(sessionId: 'old'),
    );
    c
        .read(conversationControllerProvider.notifier)
        .send('Q')
        .listen((_) {}, onError: (Object _) {});
    api.last.fail(const HermesHttpError(410));
    await flush();
    api.last.fail(const HermesHttpError(404));
    await flush();
    expect(api.turns, hasLength(2));
    expect(
      c.read(conversationControllerProvider).messages.last.status,
      MessageStatus.failed,
    );
  });

  test('retryLast re-sends the user text with the same origin', () async {
    final c = makeContainer(api: api);
    final ctl = c.read(conversationControllerProvider.notifier);
    ctl
        .send('Q', origin: MessageOrigin.spoken)
        .listen((_) {}, onError: (Object _) {});
    api.last.fail(const HermesTimeout());
    await flush();

    ctl.retryLast().listen((_) {});
    var s = c.read(conversationControllerProvider);
    expect(s.messages, hasLength(2));
    expect(s.messages.first.text, 'Q');
    expect(s.messages.first.origin, MessageOrigin.spoken);
    expect(s.messages.last.status, MessageStatus.pending);
    expect(api.last.messages.map((m) => m.content), ['Q']);
    api.last
      ..delta('fine')
      ..done();
    await flush();
    s = c.read(conversationControllerProvider);
    expect(s.messages.last.status, MessageStatus.complete);

    // Nothing to retry when the last reply succeeded.
    expect(await ctl.retryLast().toList(), isEmpty);
    expect(api.turns, hasLength(2));
  });

  test('newConversation clears messages and session id', () async {
    final c = makeContainer(api: api, store: store);
    final ctl = c.read(conversationControllerProvider.notifier);
    ctl.send('Q').listen((_) {});
    api.last
      ..open('s')
      ..delta('x');
    await flush();

    await ctl.newConversation();
    final s = c.read(conversationControllerProvider);
    expect(api.last.cancelled, isTrue);
    expect(s.messages, isEmpty);
    expect(s.sessionId, isNull);
    expect(s.busy, isFalse);
    expect(store.saved!.messages, isEmpty);
    expect(store.saved!.sessionId, isNull);
  });
}
