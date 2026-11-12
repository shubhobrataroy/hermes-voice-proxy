/// Android's built-in speech recogniser (via the `speech_to_text` plugin).
///
/// The platform service owns the microphone and does its own end-of-speech
/// detection. With [preferOnDevice] the recogniser is asked to stay offline
/// (works when the language pack is installed on the phone).
library;

import 'dart:async';

import 'package:speech_to_text/speech_recognition_error.dart';
import 'package:speech_to_text/speech_recognition_result.dart';
import 'package:speech_to_text/speech_to_text.dart' as stt;

import '../speech_engines.dart';

class SystemSpeechToText implements SpeechToText {
  SystemSpeechToText({
    stt.SpeechToText? plugin,
    this.preferOnDevice = false,
    this.pauseFor = const Duration(seconds: 2),
    this.listenFor = const Duration(seconds: 60),
  }) : _plugin = plugin ?? stt.SpeechToText();

  final stt.SpeechToText _plugin;

  /// Force offline recognition. Fails on phones without the offline language
  /// pack, so it is off by default; the system recogniser still prefers
  /// on-device models when it has them.
  final bool preferOnDevice;

  /// Silence that ends the utterance.
  final Duration pauseFor;

  /// Hard cap on one utterance.
  final Duration listenFor;

  bool _ready = false;
  StreamController<SttEvent>? _out;
  String _lastWords = '';

  @override
  String get id => 'system';

  @override
  String get label => 'Android speech recognition';

  @override
  Future<bool> prepare() async {
    if (_ready) return true;
    try {
      _ready = await _plugin.initialize(
        onError: _onError,
        onStatus: _onStatus,
        finalTimeout: const Duration(seconds: 2),
      );
    } catch (e) {
      throw SpeechEngineException('Could not start speech recognition: $e');
    }
    if (!_ready) {
      final denied = !(await _plugin.hasPermission);
      if (denied) {
        throw const SpeechEngineException(
          'Microphone permission is needed to listen.',
          permissionDenied: true,
        );
      }
    }
    return _ready;
  }

  @override
  Stream<SttEvent> listen({String? locale}) {
    // One utterance at a time: a new listen replaces the previous one.
    final previous = _out;
    _out = null;
    previous?.close();

    late final StreamController<SttEvent> controller;
    controller = StreamController<SttEvent>(
      onListen: () => _start(controller, locale),
      onCancel: () async {
        if (identical(_out, controller)) {
          _out = null;
          await _plugin.cancel();
        }
      },
    );
    _out = controller;
    _lastWords = '';
    return controller.stream;
  }

  Future<void> _start(
    StreamController<SttEvent> controller,
    String? locale,
  ) async {
    try {
      if (_plugin.isListening) await _plugin.cancel();
      await _plugin.listen(
        onResult: (SpeechRecognitionResult r) {
          if (!identical(_out, controller)) return;
          _lastWords = r.recognizedWords;
          if (r.finalResult) {
            _finish(controller, _lastWords);
          } else if (_lastWords.isNotEmpty) {
            controller.add(SttPartial(_lastWords));
          }
        },
        onSoundLevelChange: (double db) {
          if (!identical(_out, controller)) return;
          // Android reports roughly -2..10 dB.
          controller.add(SttLevel(((db + 2) / 12).clamp(0.0, 1.0)));
        },
        listenOptions: stt.SpeechListenOptions(
          partialResults: true,
          onDevice: preferOnDevice,
          cancelOnError: true,
          listenMode: stt.ListenMode.dictation,
          autoPunctuation: true,
          pauseFor: pauseFor,
          listenFor: listenFor,
          localeId: locale?.replaceAll('-', '_'),
        ),
      );
    } catch (e) {
      _failWith(controller, SpeechEngineException('Listening failed: $e'));
    }
  }

  void _onStatus(String status) {
    final controller = _out;
    if (controller == null) return;
    // "done" without a final result: nothing (more) was recognised.
    if (status == stt.SpeechToText.doneStatus) {
      // Give a late final result a moment to arrive first.
      Future<void>.delayed(const Duration(milliseconds: 250), () {
        if (identical(_out, controller)) _finish(controller, _lastWords);
      });
    }
  }

  void _onError(SpeechRecognitionError error) {
    final controller = _out;
    if (controller == null) return;
    switch (error.errorMsg) {
      // Silence or unintelligible audio is a normal, empty utterance.
      case 'error_no_match':
      case 'error_speech_timeout':
        _finish(controller, _lastWords);
      case 'error_permission':
      case 'error_insufficient_permissions':
        _failWith(
          controller,
          const SpeechEngineException(
            'Microphone permission is needed to listen.',
            permissionDenied: true,
          ),
        );
      case 'error_language_not_supported':
      case 'error_language_unavailable':
        _failWith(
          controller,
          const SpeechEngineException(
            'This language is not available for speech recognition on this phone.',
          ),
        );
      case 'error_network':
      case 'error_network_timeout':
      case 'error_server':
      case 'error_server_disconnected':
        _failWith(
          controller,
          const SpeechEngineException(
            'Speech recognition needs its offline language pack or a network connection.',
          ),
        );
      default:
        _failWith(
          controller,
          SpeechEngineException(
            'Speech recognition error (${error.errorMsg}).',
          ),
        );
    }
  }

  void _finish(StreamController<SttEvent> controller, String text) {
    if (!identical(_out, controller)) return;
    _out = null;
    controller.add(SttFinal(text));
    controller.close();
  }

  void _failWith(
    StreamController<SttEvent> controller,
    SpeechEngineException e,
  ) {
    if (!identical(_out, controller)) return;
    _out = null;
    controller.addError(e);
    controller.close();
  }

  @override
  Future<void> stop() async {
    if (_out == null) return;
    // The plugin answers with a final result (or "done"), which closes the
    // stream through the normal path.
    await _plugin.stop();
  }

  @override
  Future<void> cancel() async {
    final controller = _out;
    _out = null;
    await _plugin.cancel();
    await controller?.close();
  }

  @override
  Future<void> dispose() => cancel();
}
