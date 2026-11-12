/// Pure-Dart, transport-independent Server-Sent Events decoder.
library;

import 'dart:async';
import 'dart:convert';

/// One decoded SSE unit: either a dispatched event or a comment line.
class SseFrame {
  const SseFrame({
    this.event,
    this.data = '',
    this.isComment = false,
    this.comment,
  });

  /// Value of the `event:` field, if any.
  final String? event;

  /// Joined `data:` lines (separated by `\n`). Empty for comment frames.
  final String data;

  /// True for `: ...` comment lines (e.g. `: keepalive`).
  final bool isComment;

  /// Comment text without the leading colon and optional single space.
  final String? comment;

  @override
  String toString() => isComment
      ? 'SseFrame(comment: $comment)'
      : 'SseFrame(event: $event, data: $data)';
}

/// Incremental parser. Feed bytes (or strings) and collect frames.
class SseParser {
  SseParser() {
    _utf8 = const Utf8Decoder(allowMalformed: true)
        .startChunkedConversion(StringConversionSink.fromStringSink(_decoded));
  }

  final StringBuffer _decoded = StringBuffer();
  late final Sink<List<int>> _utf8;
  final StringBuffer _line = StringBuffer();
  final List<String> _dataLines = [];
  String? _event;
  bool _skipLf = false;
  bool _closed = false;

  /// Feeds raw bytes; UTF-8 sequences may be split across calls.
  List<SseFrame> addBytes(List<int> bytes) {
    _utf8.add(bytes);
    final text = _decoded.toString();
    _decoded.clear();
    return addString(text);
  }

  /// Feeds already-decoded text.
  List<SseFrame> addString(String text) {
    final out = <SseFrame>[];
    for (var i = 0; i < text.length; i++) {
      final c = text.codeUnitAt(i);
      if (c == 0x0A) {
        if (_skipLf) {
          _skipLf = false;
          continue;
        }
        _endLine(out);
      } else if (c == 0x0D) {
        _skipLf = true;
        _endLine(out);
      } else {
        _skipLf = false;
        _line.writeCharCode(c);
      }
    }
    return out;
  }

  /// Signals end of stream; flushes a final unterminated line/frame.
  List<SseFrame> close() {
    if (_closed) return const [];
    _closed = true;
    _utf8.close();
    final out = <SseFrame>[];
    final rest = _decoded.toString();
    _decoded.clear();
    if (rest.isNotEmpty) out.addAll(addString(rest));
    if (_line.isNotEmpty) _endLine(out);
    _dispatch(out);
    return out;
  }

  void _endLine(List<SseFrame> out) {
    final line = _line.toString();
    _line.clear();
    if (line.isEmpty) {
      _dispatch(out);
      return;
    }
    if (line.codeUnitAt(0) == 0x3A) {
      var c = line.substring(1);
      if (c.startsWith(' ')) c = c.substring(1);
      out.add(SseFrame(isComment: true, comment: c));
      return;
    }
    final idx = line.indexOf(':');
    final String field;
    var value = '';
    if (idx < 0) {
      field = line;
    } else {
      field = line.substring(0, idx);
      value = line.substring(idx + 1);
      if (value.startsWith(' ')) value = value.substring(1);
    }
    switch (field) {
      case 'data':
        _dataLines.add(value);
      case 'event':
        _event = value;
      default:
        break; // id, retry and unknown fields are ignored.
    }
  }

  void _dispatch(List<SseFrame> out) {
    if (_dataLines.isNotEmpty) {
      out.add(SseFrame(event: _event, data: _dataLines.join('\n')));
    }
    _dataLines.clear();
    _event = null;
  }
}

/// Stream transformer: raw bytes -> [SseFrame]s.
class SseDecoder extends StreamTransformerBase<List<int>, SseFrame> {
  const SseDecoder();

  @override
  Stream<SseFrame> bind(Stream<List<int>> stream) {
    // Not an async* generator: cancelling those while they await the source
    // is deferred until the next yield, which would never come on a silent
    // connection.
    late final StreamController<SseFrame> out;
    StreamSubscription<List<int>>? sub;
    out = StreamController<SseFrame>(
      onListen: () {
        final parser = SseParser();
        sub = stream.listen(
          (chunk) {
            for (final f in parser.addBytes(chunk)) {
              out.add(f);
            }
          },
          onError: out.addError,
          onDone: () {
            for (final f in parser.close()) {
              out.add(f);
            }
            out.close();
          },
        );
      },
      onPause: () => sub?.pause(),
      onResume: () => sub?.resume(),
      onCancel: () => sub?.cancel(),
    );
    return out.stream;
  }
}
