import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/chat/chat_message.dart';
import 'package:hermes_voice_proxy/chat/conversation_store.dart';
import 'package:shared_preferences/shared_preferences.dart';

ChatMessage msg(
  int i, {
  MessageRole role = MessageRole.user,
  MessageStatus status = MessageStatus.complete,
}) => ChatMessage(
  id: 'm$i',
  role: role,
  text: 'text $i',
  createdAt: DateTime.utc(2026, 1, 1, 0, 0, i % 60),
  status: status,
);

Future<(SharedPreferences, SharedPrefsConversationStore)> open([
  Map<String, Object> initial = const {},
]) async {
  SharedPreferences.setMockInitialValues(initial);
  final prefs = await SharedPreferences.getInstance();
  return (prefs, SharedPrefsConversationStore(prefs));
}

void main() {
  test('nothing stored loads null', () async {
    final (_, store) = await open();
    expect(await store.load(), isNull);
  });

  test('round trip keeps messages and session id', () async {
    final (_, store) = await open();
    final original = ConversationState(
      sessionId: 'sess',
      messages: [
        ChatMessage(
          id: 'a',
          role: MessageRole.user,
          text: 'hi',
          createdAt: DateTime.utc(2026, 5, 1, 12),
          origin: MessageOrigin.spoken,
        ),
        ChatMessage(
          id: 'b',
          role: MessageRole.tool,
          text: '',
          createdAt: DateTime.utc(2026, 5, 1, 12, 0, 1),
          toolName: 'read_file',
        ),
        ChatMessage(
          id: 'c',
          role: MessageRole.assistant,
          text: 'oops',
          createdAt: DateTime.utc(2026, 5, 1, 12, 0, 2),
          status: MessageStatus.failed,
          error: 'Could not reach Hermes.',
        ),
      ],
    );
    await store.save(original);
    final loaded = (await store.load())!;
    expect(loaded.sessionId, 'sess');
    expect(loaded.busy, isFalse);
    expect(loaded.messages.map((m) => m.toJson()), [
      for (final m in original.messages) m.toJson(),
    ]);
  });

  test('pending becomes cancelled on load', () async {
    final (_, store) = await open();
    await store.save(
      ConversationState(
        messages: [
          msg(1),
          msg(2, role: MessageRole.assistant, status: MessageStatus.pending),
        ],
      ),
    );
    final loaded = (await store.load())!;
    expect(loaded.messages.last.status, MessageStatus.cancelled);
    expect(loaded.messages.first.status, MessageStatus.complete);
  });

  test('keeps only the last 200 messages', () async {
    final (_, store) = await open();
    await store.save(
      ConversationState(messages: [for (var i = 0; i < 250; i++) msg(i)]),
    );
    final loaded = (await store.load())!;
    expect(loaded.messages, hasLength(200));
    expect(loaded.messages.first.id, 'm50');
    expect(loaded.messages.last.id, 'm249');
  });

  group('corrupt data loads null', () {
    for (final raw in [
      'not json',
      '[]',
      '{"messages": 5}',
      '{"messages": [1, 2]}',
      '{"messages": [{"role": "user"}]}',
    ]) {
      test(raw, () async {
        final (_, store) = await open({SharedPrefsConversationStore.key: raw});
        expect(await store.load(), isNull);
      });
    }
  });
}
