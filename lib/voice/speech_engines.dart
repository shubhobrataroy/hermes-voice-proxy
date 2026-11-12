/// The two jobs every voice route does on the phone side: transcribe the
/// user, then voice Hermes's text. An ASR+TTS pair, an omni model (Gemma 3n,
/// LFM3 Omni) or the platform services all plug in behind these interfaces.
///
/// CONTRACT FILE — owned by the orchestrator.
library;

/// Events from one listening attempt.
sealed class SttEvent {
  const SttEvent();
}

/// Microphone level, 0..1, for the visualiser.
class SttLevel extends SttEvent {
  const SttLevel(this.level);
  final double level;
}

/// Best guess so far; replaced by later partials.
class SttPartial extends SttEvent {
  const SttPartial(this.text);
  final String text;
}

/// The utterance ended (end-of-speech detected or [SpeechToText.stop] called)
/// and this is the transcript. Empty text means nothing intelligible was
/// heard. Always the last event of a listen stream.
class SttFinal extends SttEvent {
  const SttFinal(this.text);
  final String text;
}

class SpeechEngineException implements Exception {
  const SpeechEngineException(this.message, {this.permissionDenied = false});
  final String message;
  final bool permissionDenied;

  @override
  String toString() => 'SpeechEngineException: $message';
}

/// Speech recognition for one utterance at a time.
///
/// An engine may own the microphone itself (platform recogniser) or be fed
/// 16 kHz PCM by the audio pipeline (see `PcmSpeechToText`); callers cannot
/// tell the difference.
abstract class SpeechToText {
  /// Stable id, e.g. `system`, `whisper-tiny`, `gemma-3n`.
  String get id;

  /// Label for UI, e.g. "Android speech recognition".
  String get label;

  /// Loads models / asks for microphone permission. Returns false if the
  /// engine cannot be used on this device. Safe to call repeatedly.
  Future<bool> prepare();

  /// Listens for a single utterance and detects its end.
  ///
  /// Emits [SttLevel] / [SttPartial] while the user talks and exactly one
  /// [SttFinal] at the end, then closes. Failures are stream errors of type
  /// [SpeechEngineException]. Cancelling the subscription is equivalent to
  /// [cancel].
  ///
  /// [locale] is a BCP-47 tag or null for the engine default / auto-detect.
  Stream<SttEvent> listen({String? locale});

  /// End the utterance now and deliver the final transcript.
  Future<void> stop();

  /// Abort without a result.
  Future<void> cancel();

  Future<void> dispose();
}

/// Speech synthesis, one chunk (normally a sentence) at a time.
abstract class TextToSpeech {
  String get id;
  String get label;

  Future<bool> prepare();

  /// Speaks [text] and completes when playback finished or [stop] was called.
  /// Throws [SpeechEngineException] on failure.
  Future<void> speak(String text, {String? locale});

  /// Stops playback immediately; any pending [speak] future completes.
  Future<void> stop();

  Future<void> dispose();
}

/// Optional capability of a [TextToSpeech]: saying which languages it can
/// pronounce, so text in any other language is rewritten, routed to another
/// voice, or reported instead of being read as noise.
abstract class VoiceLanguages {
  /// Two-letter language codes (`en`, `bn`). Empty means "not known yet",
  /// which callers treat as "anything".
  Set<String> get languages;
}

/// Optional capability of a [TextToSpeech]: start preparing a chunk that
/// will be spoken next, so there is no gap between sentences.
abstract class PrefetchingTextToSpeech {
  /// Hint only; must never throw.
  void prefetch(String text);
}
