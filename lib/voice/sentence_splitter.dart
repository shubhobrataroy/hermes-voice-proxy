/// Turns a stream of text deltas into speakable sentences.
library;

/// Incremental sentence chunker.
///
/// Feed it deltas with [add]; it returns the sentences that are certainly
/// complete (terminator followed by whitespace). Call [flush] when the stream
/// ends to get the remainder.
class SentenceSplitter {
  SentenceSplitter({this.maxChunkLength = 240});

  /// A chunk without sentence punctuation is force-split at a soft break
  /// (comma / space) once it grows past this, so speech can start.
  final int maxChunkLength;

  final StringBuffer _buf = StringBuffer();

  static final RegExp _boundary = RegExp(
    r'''([.!?…]+["')\]*_`]*|[。！？]+)(\s+)|(\n\s*\n|\n)''',
  );

  // Dots that do not end a sentence.
  static final RegExp _abbrev = RegExp(
    r'(?:\b(?:e\.g|i\.e|etc|vs|mr|mrs|ms|dr|prof|sr|jr|st|no)\.|\b[A-Za-z]\.|^\s*\d+\.)$',
    caseSensitive: false,
  );

  List<String> add(String delta) {
    if (delta.isEmpty) return const [];
    _buf.write(delta);
    return _drain(force: false);
  }

  /// Returns whatever is left as a final chunk (possibly empty list).
  List<String> flush() => _drain(force: true);

  void reset() => _buf.clear();

  List<String> _drain({required bool force}) {
    final out = <String>[];
    var text = _buf.toString();
    var searchFrom = 0;
    while (true) {
      final m = _firstBoundary(text, searchFrom);
      if (m == null) break;
      final isNewline = m.group(3) != null;
      final cutEnd = isNewline ? m.start : m.start + m.group(1)!.length;
      final candidate = text.substring(0, cutEnd);
      if (!isNewline && _abbrev.hasMatch(candidate)) {
        searchFrom = m.end;
        continue;
      }
      _emit(out, candidate);
      text = text.substring(m.end);
      searchFrom = 0;
    }
    while (text.length > maxChunkLength) {
      final window = text.substring(0, maxChunkLength);
      var cut = window.lastIndexOf(RegExp(r'[,;:]\s'));
      if (cut < maxChunkLength ~/ 3) cut = window.lastIndexOf(' ');
      if (cut <= 0) cut = maxChunkLength - 1;
      _emit(out, text.substring(0, cut + 1));
      text = text.substring(cut + 1);
    }
    if (force) {
      _emit(out, text);
      text = '';
    }
    _buf
      ..clear()
      ..write(text);
    return out;
  }

  Match? _firstBoundary(String text, int from) {
    for (final m in _boundary.allMatches(text, from)) {
      return m;
    }
    return null;
  }

  void _emit(List<String> out, String raw) {
    final s = speakable(raw);
    if (s.isNotEmpty) out.add(s);
  }
}

/// Strips markdown and other things a TTS voice would read aloud badly.
String speakable(String text) {
  var s = text;
  // Fenced code blocks -> short placeholder.
  s = s.replaceAll(RegExp(r'```[\s\S]*?```'), ' code block. ');
  s = s.replaceAll('```', ' ');
  // Links: [label](url) -> label ; bare urls -> "link".
  s = s.replaceAllMapped(RegExp(r'\[([^\]]+)\]\([^)]*\)'), (m) => m.group(1)!);
  s = s.replaceAll(RegExp(r'https?://\S+'), 'link');
  // Headings, list bullets, block quotes at line starts.
  s = s.replaceAll(RegExp(r'^\s{0,3}(#{1,6}|[-*+]|>)\s+', multiLine: true), '');
  // Emphasis / inline code markers.
  s = s.replaceAll(RegExp(r'[*_`~]+'), '');
  // Table pipes.
  s = s.replaceAll('|', ' ');
  s = s.replaceAll(RegExp(r'\s+'), ' ').trim();
  // Nothing but punctuation is not worth speaking.
  if (!RegExp(r'[\p{L}\p{N}]', unicode: true).hasMatch(s)) return '';
  return s;
}
