import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:hermes_voice_proxy/app/providers.dart';
import 'package:hermes_voice_proxy/chat/chat_message.dart';
import 'package:hermes_voice_proxy/chat/conversation_controller.dart';
import 'package:hermes_voice_proxy/core/widgets/app_widgets.dart';
import 'package:hermes_voice_proxy/features/chat/chat_screen.dart';
import 'package:hermes_voice_proxy/routing/app_router.dart';
import 'package:hermes_voice_proxy/voice/voice_session_controller.dart';
import 'package:material_ui/material_ui.dart';

import '../support/fakes_chat.dart';

void _usePhoneViewport(WidgetTester tester) {
  tester.view.physicalSize = const Size(390 * 3, 844 * 3);
  tester.view.devicePixelRatio = 3;
  addTearDown(tester.view.reset);
}

class _Harness {
  _Harness({this.initial = const ConversationState()});

  final FakeHermesApi api = FakeHermesApi();
  final FakeTextToSpeech tts = FakeTextToSpeech();
  final ConversationState initial;
  late final GoRouter router;

  Future<void> pump(WidgetTester tester) async {
    router = GoRouter(
      initialLocation: AppRoutes.chat,
      routes: [
        GoRoute(
          path: AppRoutes.chat,
          builder: (_, _) => const Scaffold(body: ChatScreen()),
        ),
        GoRoute(
          path: AppRoutes.voice,
          builder: (_, _) => const Scaffold(body: Text('Voice route')),
        ),
      ],
    );
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          hermesApiProvider.overrideWithValue(api),
          conversationStoreProvider.overrideWithValue(
            InMemoryConversationStore(),
          ),
          initialConversationProvider.overrideWithValue(initial),
          settingsStoreProvider.overrideWithValue(InMemorySettingsStore()),
          speechToTextProvider.overrideWithValue(FakeSpeechToText()),
          textToSpeechProvider.overrideWithValue(tts),
          systemTextToSpeechProvider.overrideWithValue(tts),
          companionModelProvider.overrideWithValue(null),
          conversationActionsProvider.overrideWith(
            (ref) => ref.watch(conversationControllerProvider.notifier),
          ),
        ],
        child: MaterialApp.router(routerConfig: router),
      ),
    );
    await tester.pump();
  }
}

Finder _button(String label) => find.byWidgetPredicate(
  (w) => w is CircleIconButton && w.semanticLabel == label,
);

ChatMessage _message(
  String id,
  MessageRole role,
  String text, {
  MessageOrigin origin = MessageOrigin.typed,
  MessageStatus status = MessageStatus.complete,
  String? error,
}) => ChatMessage(
  id: id,
  role: role,
  text: text,
  createdAt: DateTime.now(),
  origin: origin,
  status: status,
  error: error,
);

void main() {
  testWidgets('empty state', (tester) async {
    _usePhoneViewport(tester);
    final h = _Harness();
    await h.pump(tester);

    expect(
      find.text('Ask Hermes anything. Type below or tap the mic to talk.'),
      findsOneWidget,
    );
    expect(find.text('No messages yet'), findsOneWidget);
    expect(
      find.text('New conversation'),
      findsOneWidget,
    ); // title + nothing else
    expect(_button('Switch to voice'), findsOneWidget);
    expect(_button('Send message'), findsNothing);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('mic button switches to the voice route', (tester) async {
    _usePhoneViewport(tester);
    final h = _Harness();
    await h.pump(tester);

    await tester.tap(_button('Switch to voice'));
    await tester.pumpAndSettle();
    expect(find.text('Voice route'), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('typing and sending shows the turn through to Play again', (
    tester,
  ) async {
    _usePhoneViewport(tester);
    final h = _Harness();
    await h.pump(tester);

    await tester.enterText(find.byType(TextField), 'Draft the changelog');
    await tester.pump();
    expect(_button('Send message'), findsOneWidget);
    expect(_button('Switch to voice'), findsNothing);

    await tester.tap(_button('Send message'));
    await tester.pump();

    expect(find.text('Draft the changelog'), findsWidgets);
    expect(find.text('Typed'), findsOneWidget);
    expect(find.text('Working…'), findsOneWidget);
    expect(find.text('Stop'), findsOneWidget);
    expect(find.text('1 message · text'), findsOneWidget);
    // The field was cleared and the mic is back.
    expect(_button('Switch to voice'), findsOneWidget);
    expect(h.api.last.messages.last.content, 'Draft the changelog');

    h.api.last
      ..open('s')
      ..tool('read_file', 'started')
      ..delta('Here is the draft.')
      ..done();
    await tester.pump();
    await tester.pump();

    expect(find.text('Working…'), findsNothing);
    expect(find.text('Hermes used a tool'), findsOneWidget);
    expect(find.text('read_file'), findsOneWidget);
    expect(find.text('Here is the draft.'), findsOneWidget);
    expect(find.text('Play again'), findsOneWidget);

    await tester.tap(find.text('Play again'));
    await tester.pump();
    await tester.pump();
    expect(h.tts.spoken, ['Here is the draft.']);

    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('keyboard send action sends the message', (tester) async {
    _usePhoneViewport(tester);
    final h = _Harness();
    await h.pump(tester);

    await tester.enterText(find.byType(TextField), 'ping');
    await tester.testTextInput.receiveAction(TextInputAction.send);
    await tester.pump();
    expect(h.api.turns, hasLength(1));
    expect(find.text('Working…'), findsOneWidget);

    h.api.last
      ..delta('pong')
      ..done();
    await tester.pump();
    await tester.pump();
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('Stop cancels a pending reply', (tester) async {
    _usePhoneViewport(tester);
    final h = _Harness();
    await h.pump(tester);

    await tester.enterText(find.byType(TextField), 'slow one');
    await tester.pump();
    await tester.tap(_button('Send message'));
    await tester.pump();
    await tester.tap(find.text('Stop'));
    await tester.pump();
    await tester.pump();

    expect(h.api.last.cancelled, isTrue);
    expect(find.text('Stopped'), findsOneWidget);
    expect(find.text('Working…'), findsNothing);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('spoken messages are labelled and counted as voice', (
    tester,
  ) async {
    _usePhoneViewport(tester);
    final h = _Harness(
      initial: ConversationState(
        messages: [
          _message(
            'u',
            MessageRole.user,
            'What is open?',
            origin: MessageOrigin.spoken,
          ),
          _message('a', MessageRole.assistant, 'Two items.'),
        ],
      ),
    );
    await h.pump(tester);

    expect(find.text('Spoken · transcribed on device'), findsOneWidget);
    expect(find.text('2 messages · voice'), findsOneWidget);
    expect(find.text('What is open?'), findsWidgets);
    expect(find.text('Play again'), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('Play again turns into Stop while speaking', (tester) async {
    _usePhoneViewport(tester);
    final h = _Harness(
      initial: ConversationState(
        messages: [
          _message('u', MessageRole.user, 'Hi'),
          _message('a', MessageRole.assistant, 'Hello there.'),
        ],
      ),
    );
    h.tts.gate = Completer<void>();
    await h.pump(tester);

    await tester.tap(find.text('Play again'));
    await tester.pump();
    await tester.pump();
    expect(find.text('Stop'), findsOneWidget);
    expect(find.text('Play again'), findsNothing);

    await tester.tap(find.text('Stop'));
    await tester.pump();
    await tester.pump();
    expect(find.text('Play again'), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('failed reply shows the error and Retry', (tester) async {
    _usePhoneViewport(tester);
    final h = _Harness(
      initial: ConversationState(
        messages: [
          _message('u', MessageRole.user, 'Hi'),
          _message(
            'a',
            MessageRole.assistant,
            '',
            status: MessageStatus.failed,
            error: 'Could not reach Hermes.',
          ),
        ],
      ),
    );
    await h.pump(tester);

    expect(find.text('Could not reach Hermes.'), findsOneWidget);
    expect(find.text('Retry'), findsOneWidget);

    await tester.tap(find.text('Retry'));
    await tester.pump();
    expect(h.api.turns, hasLength(1));
    expect(h.api.last.messages.last.content, 'Hi');
    expect(find.text('Retry'), findsNothing);
    expect(find.text('Working…'), findsOneWidget);

    h.api.last
      ..delta('Back again.')
      ..done();
    await tester.pump();
    await tester.pump();
    expect(find.text('Back again.'), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('New conversation clears the transcript', (tester) async {
    _usePhoneViewport(tester);
    final h = _Harness(
      initial: ConversationState(
        messages: [
          _message('u', MessageRole.user, 'Hi'),
          _message('a', MessageRole.assistant, 'Hello.'),
        ],
      ),
    );
    await h.pump(tester);

    await tester.tap(_button('New conversation'));
    await tester.pump();
    await tester.pump();
    expect(
      find.text('Ask Hermes anything. Type below or tap the mic to talk.'),
      findsOneWidget,
    );
    await tester.pumpWidget(const SizedBox());
  });
}
