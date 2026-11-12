/// Sends each sentence to a voice that can pronounce it.
///
/// The chosen voice (say an English neural voice) speaks whatever it can.
/// A sentence in a language it cannot read goes to the fallback voice (the
/// phone's own text-to-speech, which usually has many languages installed),
/// with the language set to match the sentence rather than the app setting.
library;

import '../speech_engines.dart';
import '../spoken_text.dart';

class LanguageRoutingTextToSpeech
    implements TextToSpeech, PrefetchingTextToSpeech, VoiceLanguages {
  LanguageRoutingTextToSpeech({required this.primary, TextToSpeech? fallback})
    : fallback = identical(primary, fallback) ? null : fallback;

  final TextToSpeech primary;
  final TextToSpeech? fallback;

  @override
  String get id => primary.id;

  @override
  String get label => primary.label;

  static Set<String>? _languagesOf(TextToSpeech engine) {
    if (engine is! VoiceLanguages) return null;
    final languages = (engine as VoiceLanguages).languages;
    return languages.isEmpty ? null : languages;
  }

  /// Everything either voice can read; empty (unknown) when either voice
  /// does not say what it can read.
  @override
  Set<String> get languages {
    final first = _languagesOf(primary);
    if (first == null) return const {};
    final other = fallback;
    if (other == null) return first;
    final second = _languagesOf(other);
    return second == null ? const {} : {...first, ...second};
  }

  @override
  Future<bool> prepare() => primary.prepare();

  /// The voice for [language], and whether it is the fallback.
  TextToSpeech _engineFor(SpokenLanguage? language) {
    final other = fallback;
    if (language == null || other == null) return primary;
    if (voiceCanRead(language, _languagesOf(primary) ?? const {})) {
      return primary;
    }
    return voiceCanRead(language, _languagesOf(other) ?? const {})
        ? other
        : primary;
  }

  static String _latinFallback(String? locale) {
    final code = languageCodeOf(locale);
    return code != null && isLatinLanguage(code) ? code : 'en';
  }

  @override
  Future<void> speak(String text, {String? locale}) {
    final language = detectLanguage(
      text,
      latinFallback: _latinFallback(locale),
    );
    return _engineFor(language)
        .speak(text, locale: _localeFor(language, locale));
  }

  /// The app's spoken language is kept unless the sentence is plainly in
  /// another one (a different script), in which case the sentence wins.
  static String? _localeFor(SpokenLanguage? language, String? locale) {
    if (language == null) return locale;
    final chosen = languageCodeOf(locale);
    if (chosen == language.code) return locale;
    final textLatin = isLatinLanguage(language.code);
    if (textLatin && (chosen == null || isLatinLanguage(chosen))) return locale;
    return language.code;
  }

  @override
  void prefetch(String text) {
    final engine = _engineFor(detectLanguage(text));
    if (engine is PrefetchingTextToSpeech) {
      (engine as PrefetchingTextToSpeech).prefetch(text);
    }
  }

  @override
  Future<void> stop() async {
    await primary.stop();
    await fallback?.stop();
  }

  @override
  Future<void> dispose() async {
    await primary.dispose();
    await fallback?.dispose();
  }
}
