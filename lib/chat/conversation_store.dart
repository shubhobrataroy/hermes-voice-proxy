/// [ConversationStore] backed by SharedPreferences.
library;

import 'dart:convert';

import 'package:shared_preferences/shared_preferences.dart';

import 'chat_message.dart';

class SharedPrefsConversationStore implements ConversationStore {
  SharedPrefsConversationStore(this._prefs);

  final SharedPreferences _prefs;

  static const String key = 'conversation_v1';
  static const int maxMessages = 200;

  /// Returns null when nothing is stored or the stored data is unreadable.
  /// Messages left `pending` by a killed app become `cancelled`.
  @override
  Future<ConversationState?> load() async {
    final raw = _prefs.getString(key);
    if (raw == null) return null;
    try {
      final json = jsonDecode(raw);
      if (json is! Map) return null;
      final list = json['messages'];
      if (list is! List) return null;
      final messages = <ChatMessage>[
        for (final item in list)
          () {
            final m = ChatMessage.fromJson(
              Map<String, dynamic>.from(item as Map),
            );
            return m.status == MessageStatus.pending
                ? m.copyWith(status: MessageStatus.cancelled)
                : m;
          }(),
      ];
      final sessionId = json['sessionId'];
      return ConversationState(
        messages: messages,
        sessionId: sessionId is String ? sessionId : null,
      );
    } catch (_) {
      return null;
    }
  }

  @override
  Future<void> save(ConversationState state) async {
    final all = state.messages;
    final kept = all.length > maxMessages
        ? all.sublist(all.length - maxMessages)
        : all;
    await _prefs.setString(
      key,
      jsonEncode({
        'sessionId': state.sessionId,
        'messages': [for (final m in kept) m.toJson()],
      }),
    );
  }
}
