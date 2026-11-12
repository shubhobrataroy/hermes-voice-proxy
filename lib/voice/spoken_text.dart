/// Working out which language a piece of text is in, so a voice is never
/// handed words it cannot pronounce, and whether a reply was written to be
/// read rather than heard.
///
/// Pure Dart. Markup is stripped by `speakable` in `sentence_splitter.dart`.
library;

/// True when [text] would be read badly as written: it has code, a table,
/// links, lists or headings, or it is long enough that a listener would
/// rather have the gist.
bool looksWrittenForReading(String text, {int longerThan = 700}) {
  if (text.length > longerThan) return true;
  return RegExp(
    r'```|https?://|^[ \t]*\|.*\|[ \t]*$|^[ \t]*#{1,6}[ \t]|^[ \t]*[-*+][ \t]+\S|^[ \t]*\d+[.)][ \t]+\S',
    multiLine: true,
  ).hasMatch(text);
}

/// A language as a voice sees it: the two-letter code, and its English name
/// for prompts and for telling the user what happened.
class SpokenLanguage {
  const SpokenLanguage(this.code, this.name);
  final String code;
  final String name;

  @override
  bool operator ==(Object other) =>
      other is SpokenLanguage && other.code == code;

  @override
  int get hashCode => code.hashCode;

  @override
  String toString() => 'SpokenLanguage($code)';
}

const _names = {
  'en': 'English',
  'bn': 'Bangla',
  'hi': 'Hindi',
  'ur': 'Urdu',
  'ar': 'Arabic',
  'fa': 'Persian',
  'ru': 'Russian',
  'uk': 'Ukrainian',
  'el': 'Greek',
  'he': 'Hebrew',
  'th': 'Thai',
  'ta': 'Tamil',
  'te': 'Telugu',
  'gu': 'Gujarati',
  'pa': 'Punjabi',
  'ml': 'Malayalam',
  'kn': 'Kannada',
  'zh': 'Chinese',
  'ja': 'Japanese',
  'ko': 'Korean',
  'es': 'Spanish',
  'fr': 'French',
  'de': 'German',
  'it': 'Italian',
  'pt': 'Portuguese',
  'nl': 'Dutch',
  'tr': 'Turkish',
  'id': 'Indonesian',
  'vi': 'Vietnamese',
  'pl': 'Polish',
};

/// The two-letter code of a BCP-47 tag (`en-US` -> `en`), or null.
String? languageCodeOf(String? tag) {
  final code = tag?.split(RegExp('[-_]')).first.trim().toLowerCase();
  return code == null || code.isEmpty ? null : code;
}

SpokenLanguage spokenLanguage(String code) =>
    SpokenLanguage(code, _names[code] ?? code.toUpperCase());

/// Unicode blocks that identify a language well enough to choose a voice.
/// The first entry of a shared script (Arabic, Cyrillic, Devanagari, Han) is
/// the language assumed when nothing else is known.
const _scripts = <(int, int, String)>[
  (0x0980, 0x09FF, 'bn'),
  (0x0900, 0x097F, 'hi'),
  (0x0600, 0x06FF, 'ar'),
  (0x0750, 0x077F, 'ar'),
  (0x0400, 0x04FF, 'ru'),
  (0x0370, 0x03FF, 'el'),
  (0x0590, 0x05FF, 'he'),
  (0x0E00, 0x0E7F, 'th'),
  (0x0B80, 0x0BFF, 'ta'),
  (0x0C00, 0x0C7F, 'te'),
  (0x0A80, 0x0AFF, 'gu'),
  (0x0A00, 0x0A7F, 'pa'),
  (0x0D00, 0x0D7F, 'ml'),
  (0x0C80, 0x0CFF, 'kn'),
  (0x3040, 0x30FF, 'ja'),
  (0xAC00, 0xD7AF, 'ko'),
  (0x1100, 0x11FF, 'ko'),
  (0x4E00, 0x9FFF, 'zh'),
  (0x3400, 0x4DBF, 'zh'),
];

/// Languages that are written with the same letters as [code], so a voice
/// for one of them will at least attempt the others.
const _sameScript = <Set<String>>[
  {'ar', 'ur', 'fa'},
  {'ru', 'uk'},
  {'hi'},
];

/// The language [text] is written in, judged by its letters, or null when it
/// has none (numbers, punctuation).
///
/// Latin-script languages cannot be told apart this way; they are reported as
/// [latinFallback] (the user's spoken language when it is a Latin one,
/// otherwise English). That is deliberate: a Latin voice reading French is
/// accented, a Latin voice reading Bangla is silence or noise, and only the
/// second needs handling.
SpokenLanguage? detectLanguage(String text, {String latinFallback = 'en'}) {
  final counts = <String, int>{};
  var latin = 0;
  for (final rune in text.runes) {
    if ((rune >= 0x41 && rune <= 0x5A) ||
        (rune >= 0x61 && rune <= 0x7A) ||
        (rune >= 0xC0 && rune <= 0x24F)) {
      latin++;
      continue;
    }
    if (rune < 0x370) continue;
    for (final (from, to, code) in _scripts) {
      if (rune >= from && rune <= to) {
        counts[code] = (counts[code] ?? 0) + 1;
        break;
      }
    }
  }
  // Japanese text is mostly Han characters with some kana; kana settles it.
  if ((counts['ja'] ?? 0) > 0 && counts.containsKey('zh')) {
    counts['ja'] = counts['ja']! + counts.remove('zh')!;
  }
  if (latin == 0 && counts.isEmpty) return null;
  String? top;
  var topCount = 0;
  counts.forEach((code, n) {
    if (n > topCount) {
      top = code;
      topCount = n;
    }
  });
  // A few Latin words (names, units) inside another script do not make the
  // text Latin; a quoted foreign word inside Latin text does not make it
  // foreign.
  final foreign = top != null && topCount * 2 >= latin;
  return spokenLanguage(foreign ? top! : latinFallback);
}

/// True for languages written with Latin letters (everything this file has
/// no other script for).
bool isLatinLanguage(String code) =>
    !_scripts.any((s) => s.$3 == code) &&
    !_sameScript.any((g) => g.contains(code));

/// Whether a voice that speaks [voiceLanguages] can read text in [language].
/// An empty [voiceLanguages] means "unknown": assume it can.
bool voiceCanRead(SpokenLanguage language, Set<String> voiceLanguages) {
  if (voiceLanguages.isEmpty || voiceLanguages.contains(language.code)) {
    return true;
  }
  // Any Latin-script voice will attempt any Latin-script language.
  if (isLatinLanguage(language.code)) {
    return voiceLanguages.any(isLatinLanguage);
  }
  for (final group in _sameScript) {
    if (group.contains(language.code)) {
      return voiceLanguages.any(group.contains);
    }
  }
  return false;
}
