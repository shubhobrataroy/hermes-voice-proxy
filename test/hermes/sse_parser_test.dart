import 'dart:async';
import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/hermes/sse_parser.dart';

Future<List<SseFrame>> decode(List<List<int>> chunks) =>
    Stream.fromIterable(chunks).transform(const SseDecoder()).toList();

List<int> b(String s) => utf8.encode(s);

void main() {
  test('simple data frame', () async {
    final f = await decode([b('data: hello\n\n')]);
    expect(f, hasLength(1));
    expect(f.single.data, 'hello');
    expect(f.single.event, isNull);
    expect(f.single.isComment, isFalse);
  });

  test('optional space after colon', () async {
    final f = await decode([b('data:a\n\ndata: b\n\ndata:  c\n\n')]);
    expect(f.map((e) => e.data), ['a', 'b', ' c']);
  });

  test('event name and data', () async {
    final f = await decode([
      b('event: hermes.tool.progress\ndata: {"tool":"x"}\n\n'),
    ]);
    expect(f.single.event, 'hermes.tool.progress');
    expect(f.single.data, '{"tool":"x"}');
  });

  test('multi-line data joined with newline', () async {
    final f = await decode([b('data: a\ndata: b\ndata\ndata: c\n\n')]);
    expect(f.single.data, 'a\nb\n\nc');
  });

  test('comment lines become comment frames', () async {
    final f = await decode([b(': keepalive\n\ndata: x\n\n')]);
    expect(f, hasLength(2));
    expect(f[0].isComment, isTrue);
    expect(f[0].comment, 'keepalive');
    expect(f[1].data, 'x');
  });

  test('comment between data lines does not split the frame', () async {
    final f = await decode([b('data: a\n: ping\ndata: b\n\n')]);
    expect(f.where((e) => !e.isComment).single.data, 'a\nb');
    expect(f.where((e) => e.isComment), hasLength(1));
  });

  test('CRLF, CR and LF line endings', () async {
    for (final nl in ['\r\n', '\r', '\n']) {
      final f = await decode([b('event: e${nl}data: 1$nl${nl}data: 2$nl$nl')]);
      expect(f.map((e) => e.data), ['1', '2'], reason: 'nl=${nl.codeUnits}');
      expect(f.first.event, 'e');
    }
  });

  test('CRLF split between chunks does not create a blank line', () async {
    final f = await decode([b('data: a\r'), b('\ndata: b\r\n\r'), b('\n')]);
    expect(f.single.data, 'a\nb');
  });

  test(
    'frame split across arbitrary chunk boundaries (byte by byte)',
    () async {
      final bytes = b('event: x\ndata: héllo ✓\n\n: ka\n\ndata: 2\n\n');
      final f = await decode([
        for (final x in bytes) [x],
      ]);
      expect(f.where((e) => !e.isComment).map((e) => e.data), ['héllo ✓', '2']);
      expect(f.first.event, 'x');
      expect(f.where((e) => e.isComment), hasLength(1));
    },
  );

  test('multibyte UTF-8 split across chunks', () async {
    final bytes = b('data: 日本語🙂\n\n');
    final f = await decode([bytes.sublist(0, 8), bytes.sublist(8)]);
    expect(f.single.data, '日本語🙂');
  });

  test('final frame without trailing blank line is flushed', () async {
    final f = await decode([b('data: one\n\ndata: tail')]);
    expect(f.map((e) => e.data), ['one', 'tail']);
  });

  test('final frame with only a single newline is flushed', () async {
    final f = await decode([b('data: tail\n')]);
    expect(f.single.data, 'tail');
  });

  test('event without data is dropped; event name does not leak', () async {
    final f = await decode([b('event: lonely\n\ndata: x\n\n')]);
    expect(f.single.event, isNull);
    expect(f.single.data, 'x');
  });

  test('unknown fields and ids are ignored', () async {
    final f = await decode([b('id: 5\nretry: 10\nfoo: bar\ndata: x\n\n')]);
    expect(f.single.data, 'x');
  });

  test('empty stream yields nothing', () async {
    expect(await decode([]), isEmpty);
  });

  test('cancelling the decoded stream cancels the source', () async {
    var cancelled = false;
    final c = StreamController<List<int>>(onCancel: () => cancelled = true);
    final sub = c.stream.transform(const SseDecoder()).listen((_) {});
    c.add(b('data: x\n\n'));
    await Future<void>.delayed(Duration.zero);
    await sub.cancel();
    expect(cancelled, isTrue);
  });
}
