/// The platform's text-to-speech voice (via the `flutter_tts` plugin).
library;

import 'dart:async';

import 'package:flutter_tts/flutter_tts.dart';

import '../speech_engines.dart';
import '../spoken_text.dart';

class SystemTextToSpeech implements TextToSpeech, VoiceLanguages {
  SystemTextToSpeech({FlutterTts? plugin}) : _plugin = plugin ?? FlutterTts();

  final FlutterTts _plugin;
  bool _ready = false;
  Set<String> _languages = const {};

  /// The languages the phone has a voice for. Empty until the engine has
  /// answered (and when it does not say).
  @override
  Set<String> get languages => _languages;

  Future<void> _loadLanguages() async {
    try {
      final listed = await _plugin.getLanguages;
      if (listed is! List) return;
      _languages = {for (final tag in listed) ?languageCodeOf('$tag')};
    } catch (_) {
      // Unknown stays "anything".
    }
  }

  String? _language;
  Completer<void>? _speaking;

  @override
  String get id => 'system';

  @override
  String get label => 'Android text-to-speech';

  @override
  Future<bool> prepare() async {
    if (_ready) return true;
    try {
      // We track completion ourselves through the handlers so that stop()
      // reliably releases a pending speak().
      await _plugin.awaitSpeakCompletion(false);
      _plugin.setCompletionHandler(_complete);
      _plugin.setCancelHandler(_complete);
      _plugin.setErrorHandler((dynamic message) {
        _completeWithError(
          SpeechEngineException('Speech output failed: $message'),
        );
      });
      _ready = true;
      unawaited(_loadLanguages());
    } catch (e) {
      throw SpeechEngineException('Could not start text-to-speech: $e');
    }
    return _ready;
  }

  @override
  Future<void> speak(String text, {String? locale}) async {
    if (text.trim().isEmpty) return;
    await prepare();
    // Only one utterance at a time.
    _complete();
    if (locale != null && locale != _language) {
      try {
        final available = await _plugin.isLanguageAvailable(locale);
        if (available == true) {
          await _plugin.setLanguage(locale);
          _language = locale;
        }
      } catch (_) {
        // Keep the current voice.
      }
    }
    final completer = Completer<void>();
    _speaking = completer;
    try {
      final result = await _plugin.speak(text);
      if (result != 1 && result != true && result != null) {
        _completeWithError(
          const SpeechEngineException(
            'The text-to-speech engine refused to speak.',
          ),
        );
      }
    } catch (e) {
      _completeWithError(SpeechEngineException('Speech output failed: $e'));
    }
    return completer.future;
  }

  void _complete() {
    final c = _speaking;
    _speaking = null;
    if (c != null && !c.isCompleted) c.complete();
  }

  void _completeWithError(SpeechEngineException e) {
    final c = _speaking;
    _speaking = null;
    if (c != null && !c.isCompleted) c.completeError(e);
  }

  @override
  Future<void> stop() async {
    try {
      await _plugin.stop();
    } finally {
      _complete();
    }
  }

  @override
  Future<void> dispose() => stop();
}
