// ignore_for_file: avoid_print
// Live smoke test: dart run tool/hermes_smoke.dart <baseUrl>
// Reads the API key from the HERMES_API_KEY environment variable (never printed).
import 'dart:io';

import 'package:hermes_voice_proxy/hermes/hermes_http_client.dart';
import 'package:hermes_voice_proxy/hermes/hermes_models.dart';

Future<void> main(List<String> args) async {
  if (args.isEmpty) {
    stderr.writeln('usage: dart run tool/hermes_smoke.dart <baseUrl>');
    exit(64);
  }
  final base = normalizeServerUrl(args.first);
  if (base == null) {
    stderr.writeln('Unusable URL: ${args.first}');
    exit(64);
  }
  final key = Platform.environment['HERMES_API_KEY'];
  final api = HermesHttpClient(HermesEndpoint(baseUrl: base, apiKey: key));
  final sw = Stopwatch()..start();
  String t() => '[${(sw.elapsedMilliseconds / 1000).toStringAsFixed(2)}s]';
  var code = 0;
  try {
    print('server: $base  key: ${key == null || key.isEmpty ? "(none)" : "(set)"}');
    await api.health();
    print('${t()} health: ok');
    await api.checkAuth();
    print('${t()} checkAuth: ok');
    final caps = await api.capabilities();
    print('${t()} capabilities: audio_api=${caps.audioApi} '
        'realtime_voice=${caps.realtimeVoice} chatStreaming=${caps.chatStreaming}');
    await for (final e in api.streamChat(
      messages: const [
        ChatTurnMessage(role: 'user', content: 'Reply with exactly: pong'),
      ],
      idleTimeout: const Duration(minutes: 5),
    )) {
      switch (e) {
        case ChatStreamOpened(:final sessionId):
          print('${t()} ChatStreamOpened sessionId=$sessionId');
        case ChatTextDelta(:final text):
          print('${t()} ChatTextDelta ${text.length} chars: ${_q(text)}');
        case ChatToolProgress(:final toolName, :final status, :final preview):
          print('${t()} ChatToolProgress $toolName $status ${preview ?? ""}');
        case ChatReasoningDelta(:final text):
          print('${t()} ChatReasoningDelta ${text.length} chars');
        case ChatStatus(:final kind, :final text):
          print('${t()} ChatStatus $kind ${_q(text)}');
        case ChatKeepAlive():
          print('${t()} ChatKeepAlive');
        case ChatStreamDone(:final finishReason):
          print('${t()} ChatStreamDone finishReason=$finishReason');
      }
    }
  } on HermesException catch (e) {
    print('${t()} FAILED: $e');
    code = 1;
  } finally {
    api.close();
  }
  exit(code);
}

String _q(String s) {
  final one = s.replaceAll('\n', r'\n');
  return '"${one.length > 120 ? '${one.substring(0, 120)}...' : one}"';
}
