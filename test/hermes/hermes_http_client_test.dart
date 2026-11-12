import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/hermes/hermes_http_client.dart';
import 'package:hermes_voice_proxy/hermes/hermes_models.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

final base = Uri.parse('http://hermes.test:8642');
HermesEndpoint ep([String? key = 'secret']) =>
    HermesEndpoint(baseUrl: base, apiKey: key);

List<int> b(String s) => utf8.encode(s);

String chunk(String content, {String? finish}) =>
    'data: ${jsonEncode({
      'choices': [
        {
          'index': 0,
          'delta': content.isEmpty ? {} : {'content': content},
          'finish_reason': finish,
        },
      ],
    })}\n\n';

http.StreamedResponse sse(
  Stream<List<int>> body, {
  int status = 200,
  Map<String, String>? headers,
}) => http.StreamedResponse(
  body,
  status,
  headers: {'content-type': 'text/event-stream', ...?headers},
);

HermesHttpClient clientFor(
  Future<http.StreamedResponse> Function(http.BaseRequest, http.ByteStream) f,
) => HermesHttpClient(ep(), httpClient: MockClient.streaming(f));

http.StreamedResponse json(int status, Object body) => http.StreamedResponse(
  Stream.value(b(jsonEncode(body))),
  status,
  headers: {'content-type': 'application/json'},
);

final userMsg = const ChatTurnMessage(role: 'user', content: 'hi');

void main() {
  group('normalizeServerUrl', () {
    test('adds scheme, trims, strips paths', () {
      expect(
        normalizeServerUrl('  192.168.1.5:8642 ')?.toString(),
        'http://192.168.1.5:8642',
      );
      expect(
        normalizeServerUrl('localhost:8642/')?.toString(),
        'http://localhost:8642',
      );
      expect(
        normalizeServerUrl('http://host:8642/v1')?.toString(),
        'http://host:8642',
      );
      expect(
        normalizeServerUrl('https://example.com/v1/')?.toString(),
        'https://example.com',
      );
      expect(
        normalizeServerUrl('HTTP://Host:1//')?.toString(),
        'http://host:1',
      );
      expect(normalizeServerUrl('myhost')?.toString(), 'http://myhost');
    });
    test('rejects unusable input', () {
      expect(normalizeServerUrl(''), isNull);
      expect(normalizeServerUrl('   '), isNull);
      expect(normalizeServerUrl('ftp://host'), isNull);
      expect(normalizeServerUrl('http://'), isNull);
      expect(normalizeServerUrl('has space'), isNull);
      expect(normalizeServerUrl('host:99999'), isNull);
    });
  });

  group('GET endpoints', () {
    test('health ok, sends no auth header', () async {
      late http.BaseRequest seen;
      final c = clientFor((r, s) async {
        seen = r;
        return json(200, {'status': 'ok'});
      });
      await c.health();
      expect(seen.url.path, '/health');
      expect(seen.headers.containsKey('Authorization'), isFalse);
    });

    test('health non-ok body is protocol error; garbage too', () async {
      final c1 = clientFor((r, s) async => json(200, {'status': 'down'}));
      await expectLater(c1.health(), throwsA(isA<HermesProtocolError>()));
      final c2 = clientFor(
        (r, s) async => sse(Stream.value(b('<html>')), headers: {}),
      );
      await expectLater(c2.health(), throwsA(isA<HermesProtocolError>()));
    });

    test('capabilities parses flags and sends bearer', () async {
      late http.BaseRequest seen;
      final c = clientFor((r, s) async {
        seen = r;
        return json(200, {
          'features': {
            'audio_api': true,
            'realtime_voice': false,
            'session_chat_streaming': true,
            'run_stop': true,
          },
        });
      });
      final caps = await c.capabilities();
      expect(seen.url.path, '/v1/capabilities');
      expect(seen.headers['Authorization'], 'Bearer secret');
      expect(caps.audioApi, isTrue);
      expect(caps.realtimeVoice, isFalse);
      expect(caps.chatStreaming, isTrue);
      expect(caps.runStop, isTrue);
      expect(caps.runSteer, isFalse);
      expect(caps.hasNativeVoice, isTrue);
    });

    test('checkAuth ok / 401 / 403', () async {
      final ok = clientFor((r, s) async => json(200, {'data': []}));
      await ok.checkAuth();
      for (final st in [401, 403]) {
        final c = clientFor(
          (r, s) async => json(st, {
            'error': {'message': 'Invalid'},
          }),
        );
        await expectLater(c.checkAuth(), throwsA(isA<HermesUnauthorized>()));
      }
    });

    test('other non-2xx carries server message', () async {
      final c = clientFor(
        (r, s) async => json(500, {
          'error': {'message': 'boom'},
        }),
      );
      await expectLater(
        c.capabilities(),
        throwsA(
          isA<HermesHttpError>()
              .having((e) => e.statusCode, 'status', 500)
              .having((e) => e.message, 'message', 'boom'),
        ),
      );
      final c2 = clientFor((r, s) async => json(502, {'error': 'plain'}));
      await expectLater(
        c2.checkAuth(),
        throwsA(isA<HermesHttpError>().having((e) => e.message, 'm', 'plain')),
      );
    });

    test('connection failures map to HermesUnreachable', () async {
      for (final err in <Object>[
        const SocketException('refused'),
        http.ClientException('nope'),
        const HandshakeException('tls'),
      ]) {
        final c = clientFor((r, s) async => throw err);
        await expectLater(c.health(), throwsA(isA<HermesUnreachable>()));
        await expectLater(c.checkAuth(), throwsA(isA<HermesUnreachable>()));
      }
    });
  });

  group('streamChat', () {
    test('happy path: order, keepalives, session id header', () async {
      final c = clientFor(
        (r, s) async => sse(
          Stream.fromIterable([
            b(': keepalive\n\n'),
            b(chunk('')), // role chunk without content
            b(': keepalive\n\n'),
            b(chunk('Hel')),
            b(chunk('lo')),
            b(chunk('', finish: 'stop')),
            b('data: [DONE]\n\n'),
          ]),
          headers: {'X-Hermes-Session-Id': 'sess-1'},
        ),
      );
      final ev = await c.streamChat(messages: [userMsg]).toList();
      expect(ev.first, isA<ChatStreamOpened>());
      expect((ev.first as ChatStreamOpened).sessionId, 'sess-1');
      expect(ev.last, isA<ChatStreamDone>());
      expect((ev.last as ChatStreamDone).finishReason, 'stop');
      expect(ev.whereType<ChatKeepAlive>(), hasLength(2));
      expect(ev.whereType<ChatTextDelta>().map((e) => e.text), ['Hel', 'lo']);
      expect(ev.whereType<ChatStreamOpened>(), hasLength(1));
      expect(ev.whereType<ChatStreamDone>(), hasLength(1));
    });

    test('first turn: full messages, bearer, no session header', () async {
      late http.BaseRequest seen;
      late Map<String, dynamic> body;
      final c = clientFor((r, s) async {
        seen = r;
        body = jsonDecode(await s.bytesToString()) as Map<String, dynamic>;
        return sse(Stream.value(b('data: [DONE]\n\n')));
      });
      // Only a DONE: nothing but Opened was received before DONE -> Done ok.
      final ev = await c
          .streamChat(
            messages: [
              const ChatTurnMessage(role: 'system', content: 'be brief'),
              const ChatTurnMessage(role: 'user', content: 'one'),
              const ChatTurnMessage(role: 'assistant', content: 'a'),
              const ChatTurnMessage(role: 'user', content: 'two'),
            ],
          )
          .toList();
      expect(ev.last, isA<ChatStreamDone>());
      expect(seen.method, 'POST');
      expect(seen.url.path, '/v1/chat/completions');
      expect(seen.headers['Authorization'], 'Bearer secret');
      expect(seen.headers.containsKey('X-Hermes-Session-Id'), isFalse);
      expect(body['model'], 'hermes-agent');
      expect(body['stream'], true);
      expect((body['messages'] as List).map((m) => m['content']), [
        'be brief',
        'one',
        'a',
        'two',
      ]);
    });

    test(
      'follow-up turn: session header and only system + new message',
      () async {
        late http.BaseRequest seen;
        late Map<String, dynamic> body;
        final c = clientFor((r, s) async {
          seen = r;
          body = jsonDecode(await s.bytesToString()) as Map<String, dynamic>;
          return sse(
            Stream.value(b('${chunk('x')}data: [DONE]\n\n')),
            headers: {'x-hermes-session-id': 'sess-1'},
          );
        });
        final ev = await c
            .streamChat(
              sessionId: 'sess-1',
              messages: [
                const ChatTurnMessage(role: 'system', content: 'be brief'),
                const ChatTurnMessage(role: 'user', content: 'one'),
                const ChatTurnMessage(role: 'assistant', content: 'a'),
                const ChatTurnMessage(role: 'user', content: 'two'),
              ],
            )
            .toList();
        expect(seen.headers['X-Hermes-Session-Id'], 'sess-1');
        expect((body['messages'] as List).map((m) => m['content']), [
          'be brief',
          'two',
        ]);
        expect((ev.first as ChatStreamOpened).sessionId, 'sess-1');
      },
    );

    test('whole reply in one big chunk with all frames', () async {
      final all =
          ': keepalive\n\n${chunk('Whole ')}${chunk('reply')}'
          '${chunk('', finish: 'stop')}data: [DONE]\n\n';
      final c = clientFor((r, s) async => sse(Stream.value(b(all))));
      final ev = await c.streamChat(messages: [userMsg]).toList();
      expect(ev.map((e) => e.runtimeType).toList(), [
        ChatStreamOpened,
        ChatKeepAlive,
        ChatTextDelta,
        ChatTextDelta,
        ChatStreamDone,
      ]);
      expect((ev.first as ChatStreamOpened).sessionId, isNull);
    });

    test('tool progress frame', () async {
      final frame =
          'event: hermes.tool.progress\ndata: ${jsonEncode({'tool': 'web_search', 'emoji': 'x', 'label': 'search: cats', 'toolCallId': 'c1', 'status': 'running'})}\n\n';
      final c = clientFor(
        (r, s) async =>
            sse(Stream.value(b('$frame${chunk('ok')}data: [DONE]\n\n'))),
      );
      final ev = await c.streamChat(messages: [userMsg]).toList();
      final tp = ev.whereType<ChatToolProgress>().single;
      expect(tp.toolName, 'web_search');
      expect(tp.status, 'running');
      expect(tp.preview, 'search: cats');
      // Tool frame must not be mistaken for text.
      expect(ev.whereType<ChatTextDelta>().single.text, 'ok');
    });

    test('401 on stream errors before Opened', () async {
      final c = clientFor(
        (r, s) async => json(401, {
          'error': {'message': 'Invalid gateway API key'},
        }),
      );
      final events = <ChatStreamEvent>[];
      Object? error;
      try {
        await for (final e in c.streamChat(messages: [userMsg])) {
          events.add(e);
        }
      } catch (e) {
        error = e;
      }
      expect(events, isEmpty);
      expect(error, isA<HermesUnauthorized>());
    });

    test('500 on stream -> HermesHttpError with message, no Opened', () async {
      final c = clientFor(
        (r, s) async => json(500, {
          'error': {'message': 'kaput'},
        }),
      );
      final events = <ChatStreamEvent>[];
      Object? error;
      try {
        await for (final e in c.streamChat(messages: [userMsg])) {
          events.add(e);
        }
      } catch (e) {
        error = e;
      }
      expect(events, isEmpty);
      expect(error, isA<HermesHttpError>());
      expect((error as HermesHttpError).statusCode, 500);
      expect(error.message, 'kaput');
    });

    test('connection failure -> HermesUnreachable', () async {
      final c = clientFor((r, s) async => throw const SocketException('x'));
      await expectLater(
        c.streamChat(messages: [userMsg]).toList(),
        throwsA(isA<HermesUnreachable>()),
      );
    });

    test('error object in a frame becomes a stream error', () async {
      final c = clientFor(
        (r, s) async => sse(
          Stream.value(
            b(
              '${chunk('partial')}data: ${jsonEncode({
                'error': {'message': 'model exploded'},
              })}\n\n',
            ),
          ),
        ),
      );
      final events = <ChatStreamEvent>[];
      Object? error;
      try {
        await for (final e in c.streamChat(messages: [userMsg])) {
          events.add(e);
        }
      } catch (e) {
        error = e;
      }
      expect(events.whereType<ChatTextDelta>(), hasLength(1));
      expect(events.whereType<ChatStreamDone>(), isEmpty);
      expect(error, isA<HermesException>());
      expect((error as HermesException).message, 'model exploded');
    });

    test('malformed JSON frame -> HermesProtocolError', () async {
      final c = clientFor(
        (r, s) async => sse(Stream.value(b('data: {not json\n\n'))),
      );
      await expectLater(
        c.streamChat(messages: [userMsg]).toList(),
        throwsA(isA<HermesProtocolError>()),
      );
    });

    test('close without [DONE] after events -> Done(null)', () async {
      final c = clientFor((r, s) async => sse(Stream.value(b(chunk('abc')))));
      final ev = await c.streamChat(messages: [userMsg]).toList();
      expect(ev.last, isA<ChatStreamDone>());
      expect((ev.last as ChatStreamDone).finishReason, isNull);
      expect(ev.whereType<ChatTextDelta>().single.text, 'abc');
    });

    test('close without [DONE] and trailing blank line still parses', () async {
      final c = clientFor(
        (r, s) async => sse(Stream.value(b(chunk('abc').trimRight()))),
      );
      final ev = await c.streamChat(messages: [userMsg]).toList();
      expect(ev.whereType<ChatTextDelta>().single.text, 'abc');
      expect(ev.last, isA<ChatStreamDone>());
    });

    test('close with nothing but Opened -> HermesProtocolError', () async {
      final c = clientFor((r, s) async => sse(const Stream.empty()));
      final events = <ChatStreamEvent>[];
      Object? error;
      try {
        await for (final e in c.streamChat(messages: [userMsg])) {
          events.add(e);
        }
      } catch (e) {
        error = e;
      }
      expect(events.single, isA<ChatStreamOpened>());
      expect(error, isA<HermesProtocolError>());
    });

    test('idle timeout fires when nothing arrives', () async {
      final ctrl = StreamController<List<int>>();
      final c = clientFor((r, s) async => sse(ctrl.stream));
      final events = <ChatStreamEvent>[];
      Object? error;
      try {
        await for (final e in c.streamChat(
          messages: [userMsg],
          idleTimeout: const Duration(milliseconds: 50),
        )) {
          events.add(e);
        }
      } catch (e) {
        error = e;
      }
      expect(events.single, isA<ChatStreamOpened>());
      expect(error, isA<HermesTimeout>());
      await ctrl.close();
    });

    test('keepalives keep the stream alive past the idle timeout', () async {
      final ctrl = StreamController<List<int>>();
      final c = clientFor((r, s) async => sse(ctrl.stream));
      final events = <ChatStreamEvent>[];
      final done = c
          .streamChat(
            messages: [userMsg],
            idleTimeout: const Duration(milliseconds: 80),
          )
          .forEach(events.add);
      // 6 keepalives 30 ms apart = 180 ms > 80 ms idle timeout.
      for (var i = 0; i < 6; i++) {
        await Future<void>.delayed(const Duration(milliseconds: 30));
        ctrl.add(b(': keepalive\n\n'));
      }
      ctrl.add(b('${chunk('late')}data: [DONE]\n\n'));
      await ctrl.close();
      await done;
      expect(events.whereType<ChatKeepAlive>(), hasLength(6));
      expect(events.whereType<ChatTextDelta>().single.text, 'late');
      expect(events.last, isA<ChatStreamDone>());
    });

    test(
      'partial bytes (no complete frame) also reset the idle timer',
      () async {
        final ctrl = StreamController<List<int>>();
        final c = clientFor((r, s) async => sse(ctrl.stream));
        final events = <ChatStreamEvent>[];
        final done = c
            .streamChat(
              messages: [userMsg],
              idleTimeout: const Duration(milliseconds: 80),
            )
            .forEach(events.add);
        final frame = b('${chunk('slow')}data: [DONE]\n\n');
        for (var i = 0; i < frame.length; i += 20) {
          ctrl.add(
            frame.sublist(i, i + 20 > frame.length ? frame.length : i + 20),
          );
          await Future<void>.delayed(const Duration(milliseconds: 30));
        }
        await ctrl.close();
        await done;
        expect(events.whereType<ChatTextDelta>().single.text, 'slow');
      },
    );

    test(
      'cancelling the subscription cancels the underlying byte stream',
      () async {
        var cancelled = false;
        final ctrl = StreamController<List<int>>(
          onCancel: () => cancelled = true,
        );
        final c = clientFor((r, s) async => sse(ctrl.stream));
        final got = Completer<void>();
        final sub = c.streamChat(messages: [userMsg]).listen((e) {
          if (e is ChatTextDelta && !got.isCompleted) got.complete();
        });
        await Future<void>.delayed(const Duration(milliseconds: 10));
        ctrl.add(b(chunk('hi')));
        await got.future;
        expect(cancelled, isFalse);
        await sub.cancel();
        expect(cancelled, isTrue);
      },
    );

    test('cancelling before headers arrive aborts the request', () async {
      final started = Completer<void>();
      http.BaseRequest? seen;
      final c = HermesHttpClient(
        ep(),
        httpClient: MockClient.streaming((r, s) async {
          seen = r;
          started.complete();
          await Completer<void>().future; // never answers
          throw StateError('unreachable');
        }),
      );
      final sub = c.streamChat(messages: [userMsg]).listen((_) {});
      await started.future;
      await sub.cancel();
      expect(seen, isA<http.Abortable>());
    });

    test('no api key -> no Authorization header', () async {
      late http.BaseRequest seen;
      final c = HermesHttpClient(
        ep(null),
        httpClient: MockClient.streaming((r, s) async {
          seen = r;
          return sse(Stream.value(b('${chunk('x')}data: [DONE]\n\n')));
        }),
      );
      await c.streamChat(messages: [userMsg]).toList();
      expect(seen.headers.containsKey('Authorization'), isFalse);
    });
  });
}
