// ignore_for_file: prefer_initializing_formals
/// Adapter that turns any "PCM in, text out" model into a [SpeechToText]:
/// it owns microphone capture and end-of-speech detection, and hands the
/// finished utterance to a [Transcriber].
///
/// This is the slot for Whisper / sherpa-onnx / Gemma 3n / LFM3 Omni: each
/// only has to implement [Transcriber]. No transcriber ships in milestone 1
/// (the platform recogniser is used instead), so this path is covered by
/// unit tests only.
library;

import 'dart:async';
import 'dart:typed_data';

import '../audio/mic_source.dart';
import '../audio/vad.dart';
import '../speech_engines.dart';

/// Transcribes one complete utterance.
abstract class Transcriber {
  String get id;
  String get label;

  /// Loads the model. Returns false when it is not installed/usable.
  Future<bool> load();

  /// [pcm16] is little-endian mono PCM16 at [sampleRate].
  Future<String> transcribe(
    Uint8List pcm16, {
    required int sampleRate,
    String? locale,
  });

  Future<void> unload();
}

class PcmSpeechToText implements SpeechToText {
  PcmSpeechToText({
    required MicSource mic,
    required Transcriber transcriber,
    VadConfig vadConfig = const VadConfig(),
    this.noSpeechTimeout = const Duration(seconds: 8),
    this.maxUtterance = const Duration(seconds: 60),
    this.preRollMs = 300,
  }) : _mic = mic,
       _transcriber = transcriber,
       _vadConfig = vadConfig;

  final MicSource _mic;
  final Transcriber _transcriber;
  final VadConfig _vadConfig;

  /// Give up (empty transcript) when nobody speaks for this long.
  final Duration noSpeechTimeout;

  /// Hard cap on one utterance.
  final Duration maxUtterance;

  /// Audio kept from before speech was detected, so first syllables survive.
  final int preRollMs;

  _Utterance? _current;

  @override
  String get id => _transcriber.id;

  @override
  String get label => _transcriber.label;

  @override
  Future<bool> prepare() => _transcriber.load();

  @override
  Stream<SttEvent> listen({String? locale}) {
    _current?.abort();
    final utterance = _Utterance(this, locale);
    _current = utterance;
    return utterance.stream;
  }

  @override
  Future<void> stop() async => _current?.finish();

  @override
  Future<void> cancel() async {
    _current?.abort();
    _current = null;
  }

  @override
  Future<void> dispose() async {
    await cancel();
    await _transcriber.unload();
  }
}

class _Utterance {
  _Utterance(this._owner, this._locale) {
    _out = StreamController<SttEvent>(onListen: _start, onCancel: abort);
  }

  final PcmSpeechToText _owner;
  final String? _locale;
  late final StreamController<SttEvent> _out;
  late final EnergyVad _vad = EnergyVad(_owner._vadConfig);

  StreamSubscription<Uint8List>? _micSub;
  Timer? _noSpeechTimer;
  Timer? _maxTimer;
  final BytesBuilder _speech = BytesBuilder(copy: false);
  final List<Uint8List> _preRoll = [];
  int _preRollBytes = 0;
  bool _heardSpeech = false;
  bool _ended = false;

  Stream<SttEvent> get stream => _out.stream;

  int get _preRollLimit =>
      _owner._mic.sampleRate * 2 * _owner.preRollMs ~/ 1000;

  void _start() {
    _noSpeechTimer = Timer(_owner.noSpeechTimeout, () {
      if (!_heardSpeech) finish();
    });
    _maxTimer = Timer(_owner.maxUtterance, finish);
    _micSub = _owner._mic.open().listen(
      _onAudio,
      onError: (Object e) {
        _fail(
          e is SpeechEngineException
              ? e
              : SpeechEngineException('Microphone error: $e'),
        );
      },
      onDone: finish,
    );
  }

  void _onAudio(Uint8List chunk) {
    if (_ended) return;
    if (_heardSpeech) {
      _speech.add(chunk);
    } else {
      _preRoll.add(chunk);
      _preRollBytes += chunk.length;
      while (_preRoll.length > 1 &&
          _preRollBytes - _preRoll.first.length >= _preRollLimit) {
        _preRollBytes -= _preRoll.removeAt(0).length;
      }
    }
    final events = _vad.addPcm(chunk);
    _out.add(SttLevel(_vad.level));
    for (final e in events) {
      switch (e.type) {
        case VadEventType.speechStart:
          if (!_heardSpeech) {
            _heardSpeech = true;
            _noSpeechTimer?.cancel();
            for (final c in _preRoll) {
              _speech.add(c);
            }
            _preRoll.clear();
            _preRollBytes = 0;
          }
        case VadEventType.speechEnd:
          finish();
          return;
      }
    }
  }

  /// End of utterance: stop the mic, transcribe, emit the final event.
  Future<void> finish() async {
    if (_ended) return;
    _ended = true;
    await _release();
    if (!_heardSpeech) {
      _emitFinal('');
      return;
    }
    try {
      final text = await _owner._transcriber.transcribe(
        _speech.takeBytes(),
        sampleRate: _owner._mic.sampleRate,
        locale: _locale,
      );
      _emitFinal(text.trim());
    } catch (e) {
      if (!_out.isClosed) {
        _out.addError(
          e is SpeechEngineException
              ? e
              : SpeechEngineException('Transcription failed: $e'),
        );
        await _out.close();
      }
    }
  }

  void _emitFinal(String text) {
    if (_out.isClosed) return;
    _out.add(SttFinal(text));
    _out.close();
  }

  void _fail(SpeechEngineException e) {
    if (_ended) return;
    _ended = true;
    _release();
    if (!_out.isClosed) {
      _out.addError(e);
      _out.close();
    }
  }

  /// Stop without a result.
  Future<void> abort() async {
    _ended = true;
    await _release();
    // Not awaited: close() only completes once a listener has seen "done".
    if (!_out.isClosed) unawaited(_out.close());
  }

  Future<void> _release() async {
    _noSpeechTimer?.cancel();
    _maxTimer?.cancel();
    final sub = _micSub;
    _micSub = null;
    await sub?.cancel();
  }
}
