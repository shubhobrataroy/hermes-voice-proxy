/// The single local conversation: runs chat turns against Hermes, keeps the
/// transcript in memory and persists it.
library;

import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../app/providers.dart';
import '../hermes/hermes_api.dart';
import '../hermes/hermes_models.dart';
import 'agent_activity.dart';
import 'chat_message.dart';

final conversationControllerProvider =
    NotifierProvider<ConversationController, ConversationState>(
      ConversationController.new,
    );

class ConversationController extends Notifier<ConversationState>
    implements ConversationActions {
  /// Shown when a turn is started without a server connection.
  static const String notConnectedMessage = 'Not connected to a Hermes server.';

  /// Shown when Hermes finished without producing any text.
  static const String emptyReplyMessage = 'Hermes returned an empty reply.';

  static const Set<String> _finishedStatuses = {
    'completed',
    'complete',
    'done',
    'finished',
    'failed',
    'error',
    'success',
    'ok',
  };

  StreamSubscription<ChatStreamEvent>? _sub;
  StreamController<String>? _out;
  final _activity = StreamController<AgentActivity>.broadcast();

  @override
  Stream<AgentActivity> get activity => _activity.stream;

  /// Id of the pending assistant message; non-null exactly while a turn runs.
  String? _assistantId;

  /// Bumped whenever a turn starts or is aborted; stale callbacks compare it.
  int _turn = 0;
  int _idSeq = 0;

  /// Tool names whose row for the current invocation was already inserted.
  final Set<String> _openTools = {};

  @override
  ConversationState build() {
    ref.onDispose(() {
      _turn++;
      _assistantId = null;
      unawaited(_sub?.cancel());
      _sub = null;
      unawaited(_out?.close());
      _out = null;
    });
    return ref.read(initialConversationProvider).copyWith(busy: false);
  }

  // ---------------------------------------------------------------- commands

  @override
  Stream<String> send(
    String text, {
    MessageOrigin origin = MessageOrigin.typed,
  }) {
    final trimmed = text.trim();
    if (trimmed.isEmpty) return const Stream<String>.empty();

    unawaited(_abort());

    final now = DateTime.now();
    final user = ChatMessage(
      id: _newId('u'),
      role: MessageRole.user,
      text: trimmed,
      createdAt: now,
      origin: origin,
    );
    final assistant = ChatMessage(
      id: _newId('a'),
      role: MessageRole.assistant,
      text: '',
      createdAt: now,
      status: MessageStatus.pending,
    );
    state = state.copyWith(
      messages: [...state.messages, user, assistant],
      busy: true,
    );
    _assistantId = assistant.id;
    _openTools.clear();
    final out = StreamController<String>();
    _out = out;
    final turn = ++_turn;
    _persist();

    final api = ref.read(hermesApiProvider);
    if (api == null) {
      _fail(turn, notConnectedMessage, StateError(notConnectedMessage));
    } else {
      _open(api, turn, retried: false);
    }
    return out.stream;
  }

  @override
  Future<void> cancel() async {
    if (_assistantId == null) return;
    await _abort();
    _persist();
  }

  @override
  Future<void> newConversation() async {
    await _abort();
    state = const ConversationState();
    await _save();
  }

  /// Re-sends the last user message when its reply failed or was cancelled.
  /// Returns the new reply stream, or an empty stream when nothing applies.
  Stream<String> retryLast() {
    final messages = state.messages;
    if (state.busy || messages.isEmpty) return const Stream<String>.empty();
    final last = messages.last;
    if (last.role != MessageRole.assistant ||
        (last.status != MessageStatus.failed &&
            last.status != MessageStatus.cancelled)) {
      return const Stream<String>.empty();
    }
    final userIndex = messages.lastIndexWhere(
      (m) => m.role == MessageRole.user,
    );
    if (userIndex < 0) return const Stream<String>.empty();
    final user = messages[userIndex];
    state = state.copyWith(messages: messages.sublist(0, userIndex));
    return send(user.text, origin: user.origin);
  }

  // ------------------------------------------------------------------- turn

  void _open(HermesApi api, int turn, {required bool retried}) {
    final id = _assistantId!;
    final index = state.messages.indexWhere((m) => m.id == id);
    final history = _history(state.messages.sublist(0, index));
    final sentSession = state.sessionId;
    _openTools.clear();

    final Stream<ChatStreamEvent> stream;
    try {
      stream = api.streamChat(messages: history, sessionId: sentSession);
    } catch (e) {
      _fail(turn, _describe(e), e);
      return;
    }
    _sub = stream.listen(
      (event) => _onEvent(turn, event),
      onError: (Object e, StackTrace _) {
        if (turn != _turn) return;
        final assistant = _assistant();
        final sessionGone =
            e is HermesHttpError &&
            (e.statusCode == 404 || e.statusCode == 410) &&
            sentSession != null &&
            !retried &&
            (assistant?.text.isEmpty ?? true);
        if (sessionGone) {
          state = state.copyWith(clearSessionId: true);
          _open(api, turn, retried: true);
        } else {
          _fail(turn, _describe(e), e);
        }
      },
      onDone: () => _complete(turn),
      cancelOnError: true,
    );
  }

  void _onEvent(int turn, ChatStreamEvent event) {
    if (turn != _turn) return;
    switch (event) {
      case ChatStreamOpened(:final sessionId):
        if (sessionId != null && sessionId.isNotEmpty) {
          state = state.copyWith(sessionId: sessionId);
        }
      case ChatTextDelta(:final text):
        if (text.isEmpty) return;
        _updateAssistant((m) => m.copyWith(text: m.text + text));
        _out?.add(text);
      case ChatToolProgress(:final toolName, :final status, :final preview):
        _onTool(toolName, status);
        if (toolName.isNotEmpty && !toolName.startsWith('_')) {
          final finished = _finishedStatuses.contains(
            (status ?? '').toLowerCase(),
          );
          _activity.add(
            finished
                ? AgentToolFinished(tool: toolName)
                : AgentToolStarted(tool: toolName, label: preview),
          );
        }
      case ChatReasoningDelta(:final text):
        _activity.add(AgentReasoning(text));
      case ChatStatus(:final text):
        _activity.add(AgentStatusNote(text));
      case ChatKeepAlive():
        break;
      case ChatStreamDone():
        _complete(turn);
    }
  }

  void _onTool(String name, String? status) {
    if (name.isEmpty || name.startsWith('_')) return;
    final finished =
        status != null && _finishedStatuses.contains(status.toLowerCase());
    if (_openTools.contains(name)) {
      if (finished) _openTools.remove(name);
      return;
    }
    if (!finished) _openTools.add(name);
    final id = _assistantId;
    if (id == null) return;
    final row = ChatMessage(
      id: _newId('t'),
      role: MessageRole.tool,
      text: '',
      createdAt: DateTime.now(),
      toolName: name,
    );
    final messages = [...state.messages];
    final at = messages.indexWhere((m) => m.id == id);
    messages.insert(at < 0 ? messages.length : at, row);
    state = state.copyWith(messages: messages);
  }

  void _complete(int turn) {
    if (turn != _turn || _assistantId == null) return;
    final empty = (_assistant()?.text.trim().isEmpty) ?? true;
    if (empty) {
      _updateAssistant(
        (m) =>
            m.copyWith(status: MessageStatus.failed, error: emptyReplyMessage),
      );
    } else {
      _updateAssistant((m) => m.copyWith(status: MessageStatus.complete));
    }
    _endTurn()?.close();
    _persist();
  }

  void _fail(int turn, String message, Object error) {
    if (turn != _turn || _assistantId == null) return;
    _updateAssistant(
      (m) => m.copyWith(status: MessageStatus.failed, error: message),
    );
    final out = _endTurn();
    if (out != null) {
      out.addError(error);
      out.close();
    }
    _persist();
  }

  /// Marks the turn as over (no longer in flight) and hands back the output
  /// controller for the caller to finish.
  StreamController<String>? _endTurn() {
    _assistantId = null;
    _sub = null;
    final out = _out;
    _out = null;
    state = state.copyWith(busy: false);
    return out;
  }

  /// Stops the running turn (if any): cancels the HTTP request, marks the
  /// assistant message cancelled and closes the output stream cleanly.
  Future<void> _abort() async {
    if (_assistantId == null) return;
    _turn++;
    _updateAssistant(
      (m) => m.status == MessageStatus.pending
          ? m.copyWith(status: MessageStatus.cancelled)
          : m,
    );
    final sub = _sub;
    final out = _endTurn();
    unawaited(out?.close());
    await sub?.cancel();
  }

  // ---------------------------------------------------------------- helpers

  ChatMessage? _assistant() {
    final id = _assistantId;
    if (id == null) return null;
    for (final m in state.messages) {
      if (m.id == id) return m;
    }
    return null;
  }

  void _updateAssistant(ChatMessage Function(ChatMessage) change) {
    final id = _assistantId;
    if (id == null) return;
    state = state.copyWith(
      messages: [for (final m in state.messages) m.id == id ? change(m) : m],
    );
  }

  List<ChatTurnMessage> _history(List<ChatMessage> messages) {
    return [
      for (final m in messages)
        if (m.role == MessageRole.user)
          ChatTurnMessage(role: 'user', content: m.text)
        else if (m.role == MessageRole.assistant &&
            m.status == MessageStatus.complete &&
            m.text.trim().isNotEmpty)
          ChatTurnMessage(role: 'assistant', content: m.text),
    ];
  }

  String _describe(Object e) => switch (e) {
    HermesUnauthorized() => 'Hermes rejected the API key.',
    HermesUnreachable() => 'Could not reach Hermes.',
    HermesTimeout() => 'Hermes stopped responding.',
    HermesException(:final message) => message,
    _ => 'Something went wrong talking to Hermes.',
  };

  String _newId(String prefix) =>
      '$prefix${DateTime.now().microsecondsSinceEpoch}_${_idSeq++}';

  void _persist() => unawaited(_save());

  Future<void> _save() async {
    try {
      await ref.read(conversationStoreProvider).save(state);
    } catch (_) {
      // Persistence is best effort; the in-memory conversation is intact.
    }
  }
}
