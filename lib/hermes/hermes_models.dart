/// Shared data types for talking to a Hermes Agent API server.
///
/// CONTRACT FILE — owned by the orchestrator. Implementations live in
/// `hermes_http_client.dart`; do not change shapes here without coordinating.
library;

/// Where the server is and how to authenticate.
class HermesEndpoint {
  const HermesEndpoint({required this.baseUrl, this.apiKey});

  /// e.g. `http://192.168.20.166:8642` (no trailing slash, no path).
  final Uri baseUrl;

  /// Bearer key; null or empty means "send no Authorization header".
  final String? apiKey;

  @override
  bool operator ==(Object other) =>
      other is HermesEndpoint &&
      other.baseUrl == baseUrl &&
      other.apiKey == apiKey;

  @override
  int get hashCode => Object.hash(baseUrl, apiKey);
}

/// Parsed `GET /v1/capabilities` -> `features`.
class HermesCapabilities {
  const HermesCapabilities({
    required this.audioApi,
    required this.realtimeVoice,
    required this.chatStreaming,
    required this.runStop,
    required this.runSteer,
    this.raw = const {},
  });

  /// `features.audio_api` — server can do speech in/out over HTTP.
  final bool audioApi;

  /// `features.realtime_voice` — server has a realtime voice model.
  final bool realtimeVoice;

  /// True when the server can stream chat replies (SSE).
  final bool chatStreaming;
  final bool runStop;
  final bool runSteer;

  /// The whole decoded capabilities document, for diagnostics.
  final Map<String, dynamic> raw;

  /// Whether a Hermes-side voice route exists at all.
  bool get hasNativeVoice => audioApi || realtimeVoice;

  /// Tolerant parser: missing keys are `false`.
  factory HermesCapabilities.fromJson(Map<String, dynamic> json) {
    final features = (json['features'] is Map)
        ? Map<String, dynamic>.from(json['features'] as Map)
        : const <String, dynamic>{};
    bool flag(String k) => features[k] == true;
    return HermesCapabilities(
      audioApi: flag('audio_api'),
      realtimeVoice: flag('realtime_voice'),
      chatStreaming:
          flag('session_chat_streaming') ||
          flag('chat_completions_streaming') ||
          flag('streaming'),
      runStop: flag('run_stop'),
      runSteer: flag('run_steer'),
      raw: json,
    );
  }
}

/// One message of a chat turn as sent to the server.
class ChatTurnMessage {
  const ChatTurnMessage({required this.role, required this.content});

  /// `user` | `assistant` | `system`.
  final String role;
  final String content;

  Map<String, dynamic> toJson() => {'role': role, 'content': content};
}

/// Events produced while one chat turn streams back.
sealed class ChatStreamEvent {
  const ChatStreamEvent();
}

/// Response headers arrived. [sessionId] is `X-Hermes-Session-Id` (may be null
/// on servers that do not send it). Always the first event of a stream.
class ChatStreamOpened extends ChatStreamEvent {
  const ChatStreamOpened({this.sessionId});
  final String? sessionId;
}

/// A piece of assistant text.
class ChatTextDelta extends ChatStreamEvent {
  const ChatTextDelta(this.text);
  final String text;
}

/// The agent started/finished using a tool (`hermes.tool.progress` frames).
class ChatToolProgress extends ChatStreamEvent {
  const ChatToolProgress({required this.toolName, this.status, this.preview});
  final String toolName;

  /// Free-form server status such as `started` / `completed` / `failed`.
  final String? status;
  final String? preview;
}

/// A piece of the model's reasoning (`delta.reasoning_content`). Not part of
/// the answer; only sent by models and servers that expose it.
class ChatReasoningDelta extends ChatStreamEvent {
  const ChatReasoningDelta(this.text);
  final String text;
}

/// The server explains why the stream is quiet (`hermes.status` frames):
/// waiting for a provider, retrying, switching model.
class ChatStatus extends ChatStreamEvent {
  const ChatStatus({required this.kind, required this.text});
  final String kind;
  final String text;
}

/// A `: keepalive` comment line arrived — the server is alive and working.
class ChatKeepAlive extends ChatStreamEvent {
  const ChatKeepAlive();
}

/// The turn ended normally (`data: [DONE]`). Always the last event.
class ChatStreamDone extends ChatStreamEvent {
  const ChatStreamDone({this.finishReason});
  final String? finishReason;
}

/// Errors surfaced by [HermesApi] implementations.
sealed class HermesException implements Exception {
  const HermesException(this.message);
  final String message;

  @override
  String toString() => '$runtimeType: $message';
}

/// HTTP 401/403 — key missing or wrong.
class HermesUnauthorized extends HermesException {
  const HermesUnauthorized([
    super.message = 'The server rejected the API key.',
  ]);
}

/// DNS failure, refused connection, TLS failure, connect timeout.
class HermesUnreachable extends HermesException {
  const HermesUnreachable([super.message = 'Could not reach the server.']);
}

/// No bytes (not even keepalives) for longer than the idle timeout.
class HermesTimeout extends HermesException {
  const HermesTimeout([super.message = 'The server stopped responding.']);
}

/// Any other non-2xx status.
class HermesHttpError extends HermesException {
  const HermesHttpError(this.statusCode, [String? message])
    : super(message ?? 'Server returned HTTP $statusCode.');
  final int statusCode;
}

/// The server answered but the body was not what the API promises.
class HermesProtocolError extends HermesException {
  const HermesProtocolError([
    super.message = 'Unexpected response from server.',
  ]);
}
