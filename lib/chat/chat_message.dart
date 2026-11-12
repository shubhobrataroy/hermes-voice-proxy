/// CONTRACT FILE — owned by the orchestrator.
library;

import 'agent_activity.dart';

enum MessageRole { user, assistant, tool }

/// How a user message was entered.
enum MessageOrigin { typed, spoken }

enum MessageStatus {
  /// Assistant reply still streaming (or waiting for its first byte).
  pending,
  complete,
  cancelled,
  failed,
}

class ChatMessage {
  const ChatMessage({
    required this.id,
    required this.role,
    required this.text,
    required this.createdAt,
    this.origin = MessageOrigin.typed,
    this.status = MessageStatus.complete,
    this.toolName,
    this.error,
  });

  final String id;
  final MessageRole role;

  /// User text, assistant text so far, or empty for tool rows.
  final String text;
  final DateTime createdAt;

  /// Only meaningful for [MessageRole.user].
  final MessageOrigin origin;
  final MessageStatus status;

  /// Only for [MessageRole.tool]: e.g. `read_file`.
  final String? toolName;

  /// Human-readable failure reason when [status] is failed.
  final String? error;

  ChatMessage copyWith({String? text, MessageStatus? status, String? error}) {
    return ChatMessage(
      id: id,
      role: role,
      text: text ?? this.text,
      createdAt: createdAt,
      origin: origin,
      status: status ?? this.status,
      toolName: toolName,
      error: error ?? this.error,
    );
  }

  Map<String, dynamic> toJson() => {
    'id': id,
    'role': role.name,
    'text': text,
    'createdAt': createdAt.toIso8601String(),
    'origin': origin.name,
    'status': status.name,
    'toolName': toolName,
    'error': error,
  };

  factory ChatMessage.fromJson(Map<String, dynamic> json) {
    T byName<T extends Enum>(List<T> values, Object? name, T fallback) =>
        values.firstWhere((v) => v.name == name, orElse: () => fallback);
    return ChatMessage(
      id: json['id'] as String,
      role: byName(MessageRole.values, json['role'], MessageRole.user),
      text: json['text'] as String? ?? '',
      createdAt:
          DateTime.tryParse(json['createdAt'] as String? ?? '') ??
          DateTime.fromMillisecondsSinceEpoch(0),
      origin: byName(MessageOrigin.values, json['origin'], MessageOrigin.typed),
      status: byName(
        MessageStatus.values,
        json['status'],
        MessageStatus.complete,
      ),
      toolName: json['toolName'] as String?,
      error: json['error'] as String?,
    );
  }
}

/// The single local conversation the app keeps.
class ConversationState {
  const ConversationState({
    this.messages = const [],
    this.sessionId,
    this.busy = false,
  });

  final List<ChatMessage> messages;

  /// `X-Hermes-Session-Id` of the running server-side session, if any.
  final String? sessionId;

  /// True while a turn is in flight (waiting or streaming).
  final bool busy;

  /// Title for the Chat header: first user message, trimmed, or a default.
  String get title {
    for (final m in messages) {
      if (m.role == MessageRole.user && m.text.trim().isNotEmpty) {
        final t = m.text.trim();
        return t.length <= 28 ? t : '${t.substring(0, 27).trimRight()}…';
      }
    }
    return 'New conversation';
  }

  ConversationState copyWith({
    List<ChatMessage>? messages,
    String? sessionId,
    bool clearSessionId = false,
    bool? busy,
  }) {
    return ConversationState(
      messages: messages ?? this.messages,
      sessionId: clearSessionId ? null : (sessionId ?? this.sessionId),
      busy: busy ?? this.busy,
    );
  }
}

/// Persistence for the local conversation.
abstract class ConversationStore {
  Future<ConversationState?> load();
  Future<void> save(ConversationState state);
}

/// What the voice loop and the Chat screen both use to talk to Hermes.
///
/// Implemented by the conversation controller (a Riverpod notifier).
abstract class ConversationActions {
  /// Appends the user message plus a pending assistant message, runs the turn
  /// and returns the assistant's text as it streams (deltas, not cumulative).
  ///
  /// The returned stream closes when the turn ends, and emits a
  /// `HermesException` as an error if it fails. State is updated regardless of
  /// whether anyone listens. If a turn is already in flight it is cancelled
  /// first.
  Stream<String> send(String text, {MessageOrigin origin});

  /// What the agent is doing during the in-flight turn (tools, reasoning,
  /// status notes). Broadcast; nothing is replayed to late listeners.
  Stream<AgentActivity> get activity;

  /// Aborts the in-flight turn, marking the assistant message cancelled.
  Future<void> cancel();

  /// Clears messages and the server session id.
  Future<void> newConversation();
}
