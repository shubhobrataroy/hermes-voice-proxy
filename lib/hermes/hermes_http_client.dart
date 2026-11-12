/// `package:http` implementation of [HermesApi]. Pure Dart (no Flutter).
library;

import 'dart:async';
import 'dart:convert';
import 'dart:io' show HandshakeException, SocketException, TlsException;

import 'package:http/http.dart' as http;

import 'hermes_api.dart';
import 'hermes_models.dart';
import 'sse_parser.dart';

/// Default factory used by the app.
HermesApi defaultHermesApiFactory(HermesEndpoint e) => HermesHttpClient(e);

/// Turns what a user typed into a base URL (`scheme://host[:port]`), or null.
///
/// Trims, assumes `http://` when no scheme was typed, drops any path
/// (`/v1`, trailing slashes), query and fragment.
Uri? normalizeServerUrl(String input) {
  var s = input.trim();
  if (s.isEmpty || RegExp(r'\s').hasMatch(s)) return null;
  if (!s.contains('://')) s = 'http://$s';
  final u = Uri.tryParse(s);
  if (u == null) return null;
  final scheme = u.scheme.toLowerCase();
  if (scheme != 'http' && scheme != 'https') return null;
  if (u.host.isEmpty) return null;
  if (u.hasPort && (u.port <= 0 || u.port > 65535)) return null;
  return Uri(scheme: scheme, host: u.host, port: u.hasPort ? u.port : null);
}

class HermesHttpClient implements HermesApi {
  HermesHttpClient(this.endpoint, {http.Client? httpClient})
    : _client = httpClient ?? http.Client(),
      _ownsClient = httpClient == null;

  @override
  final HermesEndpoint endpoint;

  final http.Client _client;
  final bool _ownsClient;

  /// Model name sent with chat requests.
  static const String modelName = 'hermes-agent';

  /// Timeout for connecting / receiving headers and for non-streaming GETs.
  static const Duration requestTimeout = Duration(seconds: 10);

  Uri _uri(String path) => endpoint.baseUrl.replace(path: path);

  Map<String, String> _headers({bool auth = true, bool json = false}) {
    final key = endpoint.apiKey;
    return {
      'Accept': json ? 'text/event-stream' : 'application/json',
      if (auth && key != null && key.isNotEmpty) 'Authorization': 'Bearer $key',
    };
  }

  // ---- non-streaming -------------------------------------------------------

  Future<String> _get(String path, {bool auth = true}) async {
    try {
      final res = await _client
          .get(_uri(path), headers: _headers(auth: auth))
          .timeout(requestTimeout);
      _throwIfBad(res.statusCode, res.body);
      return res.body;
    } on HermesException {
      rethrow;
    } catch (e) {
      throw _mapTransportError(e);
    }
  }

  @override
  Future<void> health() async {
    final body = await _get('/health', auth: false);
    final j = _decodeObject(body);
    final status = j['status'];
    if (status != null && status != 'ok') {
      throw HermesProtocolError('Server health status: $status');
    }
  }

  @override
  Future<HermesCapabilities> capabilities() async {
    final body = await _get('/v1/capabilities');
    return HermesCapabilities.fromJson(_decodeObject(body));
  }

  @override
  Future<void> checkAuth() async {
    await _get('/v1/models');
  }

  // ---- streaming -----------------------------------------------------------

  @override
  Stream<ChatStreamEvent> streamChat({
    required List<ChatTurnMessage> messages,
    String? sessionId,
    Duration idleTimeout = const Duration(seconds: 120),
  }) {
    late final StreamController<ChatStreamEvent> controller;
    StreamSubscription<List<int>>? sub;
    Timer? idle;
    final abort = Completer<void>();
    var finished = false;
    var sawEvent = false;
    String? finishReason;
    final parser = SseParser();

    void stopAll() {
      idle?.cancel();
      idle = null;
      if (!abort.isCompleted) abort.complete();
      final s = sub;
      sub = null;
      s?.cancel();
    }

    void fail(Object error) {
      if (finished) return;
      finished = true;
      stopAll();
      if (!controller.isClosed) {
        controller.addError(error);
        controller.close();
      }
    }

    void finish(String? reason) {
      if (finished) return;
      finished = true;
      stopAll();
      if (!controller.isClosed) {
        controller.add(ChatStreamDone(finishReason: reason));
        controller.close();
      }
    }

    void emit(ChatStreamEvent e) {
      if (finished || controller.isClosed) return;
      sawEvent = true;
      controller.add(e);
    }

    void armIdle() {
      idle?.cancel();
      idle = Timer(idleTimeout, () => fail(const HermesTimeout()));
    }

    void handleFrame(SseFrame f) {
      if (finished) return;
      if (f.isComment) {
        emit(const ChatKeepAlive());
        return;
      }
      final data = f.data.trim();
      if (data == '[DONE]') {
        finish(finishReason);
        return;
      }
      if (data.isEmpty) return;
      Object? decoded;
      try {
        decoded = jsonDecode(data);
      } on FormatException {
        fail(const HermesProtocolError('Malformed JSON in event stream.'));
        return;
      }
      if (decoded is! Map) {
        fail(const HermesProtocolError('Unexpected event payload.'));
        return;
      }
      final json = Map<String, dynamic>.from(decoded);
      final err = json['error'];
      if (err != null || f.event == 'error') {
        fail(
          HermesProtocolError(
            _errorMessage(err ?? json) ?? 'The server reported an error.',
          ),
        );
        return;
      }
      if (f.event == 'hermes.tool.progress') {
        final tool = json['tool'] ?? json['tool_name'] ?? json['name'];
        emit(
          ChatToolProgress(
            toolName: tool is String ? tool : 'tool',
            status: json['status'] is String ? json['status'] as String : null,
            preview: json['label'] is String
                ? json['label'] as String
                : (json['preview'] is String
                      ? json['preview'] as String
                      : null),
          ),
        );
        return;
      }
      if (f.event == 'hermes.status') {
        final text = json['text'];
        if (text is String && text.trim().isNotEmpty) {
          emit(
            ChatStatus(
              kind: json['kind'] is String ? json['kind'] as String : '',
              text: text.trim(),
            ),
          );
        }
        return;
      }
      if (f.event != null && f.event!.isNotEmpty) return; // other named events
      final choices = json['choices'];
      if (choices is List && choices.isNotEmpty && choices.first is Map) {
        final choice = choices.first as Map;
        final delta = choice['delta'];
        if (delta is Map) {
          final content = delta['content'];
          final reasoning = delta['reasoning_content'];
          if (reasoning is String && reasoning.isNotEmpty) {
            emit(ChatReasoningDelta(reasoning));
          }
          if (content is String && content.isNotEmpty) {
            emit(ChatTextDelta(content));
          }
        }
        final fr = choice['finish_reason'];
        if (fr is String) finishReason = fr;
      }
    }

    void feed(List<SseFrame> frames) {
      for (final f in frames) {
        handleFrame(f);
        if (finished) return;
      }
    }

    Future<void> run() async {
      final List<ChatTurnMessage> toSend;
      if (sessionId != null && sessionId.isNotEmpty) {
        // The server loads history from its own session store when the
        // header is present; send system prompts plus only the new turn.
        toSend = [...messages.where((m) => m.role == 'system'), messages.last];
      } else {
        toSend = messages;
      }
      final req =
          http.AbortableRequest(
              'POST',
              _uri('/v1/chat/completions'),
              abortTrigger: abort.future,
            )
            ..headers.addAll(_headers(json: true))
            ..headers['Content-Type'] = 'application/json'
            ..headers.addAll({
              if (sessionId != null && sessionId.isNotEmpty)
                'X-Hermes-Session-Id': sessionId,
            })
            ..body = jsonEncode({
              'model': modelName,
              'stream': true,
              'messages': [for (final m in toSend) m.toJson()],
            });

      final http.StreamedResponse res;
      try {
        res = await _client.send(req).timeout(requestTimeout);
      } catch (e) {
        if (finished) return;
        fail(_mapTransportError(e));
        return;
      }
      if (finished) return;

      if (res.statusCode < 200 || res.statusCode >= 300) {
        String body = '';
        try {
          body = await res.stream.bytesToString().timeout(requestTimeout);
        } catch (_) {}
        try {
          _throwIfBad(res.statusCode, body);
        } on HermesException catch (e) {
          fail(e);
        }
        return;
      }

      controller.add(
        ChatStreamOpened(
          sessionId: _header(res.headers, 'x-hermes-session-id'),
        ),
      );
      armIdle();
      sub = res.stream.listen(
        (chunk) {
          armIdle();
          try {
            feed(parser.addBytes(chunk));
          } catch (e) {
            fail(e is HermesException ? e : const HermesProtocolError());
          }
        },
        onError: (Object e) {
          if (!finished) fail(_mapTransportError(e));
        },
        onDone: () {
          if (finished) return;
          feed(parser.close());
          if (finished) return;
          if (!sawEvent) {
            fail(
              const HermesProtocolError(
                'The connection closed before any reply arrived.',
              ),
            );
          } else {
            finish(finishReason);
          }
        },
        cancelOnError: true,
      );
      if (controller.isPaused) sub?.pause();
    }

    controller = StreamController<ChatStreamEvent>(
      onListen: () {
        run().catchError((Object e) {
          fail(e is HermesException ? e : _mapTransportError(e));
        });
      },
      onPause: () => sub?.pause(),
      onResume: () => sub?.resume(),
      onCancel: () {
        finished = true;
        stopAll();
      },
    );
    return controller.stream;
  }

  @override
  void close() {
    if (_ownsClient) _client.close();
  }

  // ---- helpers -------------------------------------------------------------

  static String? _header(Map<String, String> headers, String name) {
    for (final e in headers.entries) {
      if (e.key.toLowerCase() == name) {
        final v = e.value.trim();
        return v.isEmpty ? null : v;
      }
    }
    return null;
  }

  static Map<String, dynamic> _decodeObject(String body) {
    try {
      final d = jsonDecode(body);
      if (d is Map) return Map<String, dynamic>.from(d);
    } on FormatException {
      // fall through
    }
    throw const HermesProtocolError();
  }

  static void _throwIfBad(int status, String body) {
    if (status >= 200 && status < 300) return;
    if (status == 401 || status == 403) throw const HermesUnauthorized();
    String? msg;
    try {
      msg = _errorMessage(jsonDecode(body));
    } catch (_) {}
    throw HermesHttpError(status, msg);
  }

  /// Extracts a message from `{"error": {"message": ...}}`, `{"error": "..."}`
  /// or `{"message": ...}`.
  static String? _errorMessage(Object? decoded) {
    if (decoded is Map) {
      final e = decoded['error'];
      if (e is String && e.isNotEmpty) return e;
      if (e is Map) {
        final m = e['message'];
        if (m is String && m.isNotEmpty) return m;
      }
      final m = decoded['message'];
      if (m is String && m.isNotEmpty) return m;
    } else if (decoded is String && decoded.isNotEmpty) {
      return decoded;
    }
    return null;
  }

  static HermesException _mapTransportError(Object e) {
    if (e is HermesException) return e;
    if (e is TimeoutException) {
      return const HermesUnreachable('Timed out connecting to the server.');
    }
    if (e is SocketException ||
        e is http.ClientException ||
        e is HandshakeException ||
        e is TlsException) {
      return const HermesUnreachable();
    }
    return HermesUnreachable('Connection failed: $e');
  }
}
