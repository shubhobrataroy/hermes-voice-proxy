/// CONTRACT FILE — owned by the orchestrator.
library;

import 'hermes_models.dart';

/// Client for one Hermes Agent API server.
///
/// All methods throw a [HermesException] subtype on failure; nothing else
/// should leak out (no raw `SocketException` / `ClientException`).
abstract class HermesApi {
  HermesEndpoint get endpoint;

  /// `GET /health` (no auth). Completes when the server says it is ok.
  /// Throws [HermesUnreachable] / [HermesHttpError].
  Future<void> health();

  /// `GET /v1/capabilities`.
  Future<HermesCapabilities> capabilities();

  /// Verifies the API key with an authenticated cheap call (`GET /v1/models`).
  /// Throws [HermesUnauthorized] when the key is rejected.
  Future<void> checkAuth();

  /// Streams one chat turn via `POST /v1/chat/completions` with `stream: true`.
  ///
  /// * [messages] is the conversation so far, ending with the new user turn.
  /// * [sessionId] is the `X-Hermes-Session-Id` from an earlier turn, if any.
  ///
  /// Event order: exactly one [ChatStreamOpened], then any number of
  /// [ChatTextDelta] / [ChatToolProgress] / [ChatKeepAlive], then exactly one
  /// [ChatStreamDone]. Failures are delivered as stream errors
  /// ([HermesException]).
  ///
  /// The server may be silent (apart from keepalives) for minutes. The stream
  /// must only time out when *nothing at all* arrives for [idleTimeout].
  ///
  /// Cancelling the subscription aborts the HTTP request.
  Stream<ChatStreamEvent> streamChat({
    required List<ChatTurnMessage> messages,
    String? sessionId,
    Duration idleTimeout = const Duration(seconds: 120),
  });

  /// Releases the underlying HTTP client.
  void close();
}

/// Builds a [HermesApi] for an endpoint. Overridable in tests.
typedef HermesApiFactory = HermesApi Function(HermesEndpoint endpoint);
