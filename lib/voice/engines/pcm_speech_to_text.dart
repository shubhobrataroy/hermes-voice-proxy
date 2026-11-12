// ignore_for_file: prefer_initializing_formals
/// Adapter that turns any "PCM in, text out" model into a [SpeechToText].
/// It owns microphone capture, phrase segmentation and end-of-turn detection,
/// and hands each finished phrase to a [Transcriber].
///
/// How a turn is heard (the same recipe as the Transcription SDK, plus a
/// turn boundary on top):
///
/// * [PhraseSegmenter] decides what is speech, using an adaptive noise floor,
///   so steady hum and short clicks never open a phrase worth transcribing.
/// * A phrase closes after 700 ms of quiet and is transcribed straight away,
///   in the background, while the microphone stays open.
/// * The turn only ends once [TurnConfig.endSilence] has passed since the
///   last speech AND at least one phrase produced real words. A pause to
///   think therefore does not cut the speaker off (they just start the next
///   phrase), and a cough, a door or a keyboard never becomes a turn: it
///   either has too little voiced audio or transcribes to nothing, and the
///   engine simply keeps listening.
library;

import 'dart:async';
import 'dart:typed_data';

import '../audio/mic_source.dart';
import '../audio/phrase_segmenter.dart';
import '../speech_engines.dart';

/// Transcribes one complete phrase.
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

/// Timing of a spoken turn.
class TurnConfig {
  const TurnConfig({
    this.phraseSilence = const Duration(milliseconds: 700),
    this.endSilence = const Duration(milliseconds: 1400),
    this.minSpeech = const Duration(milliseconds: 200),
    this.maxPhrase = const Duration(seconds: 8),
    this.noSpeechTimeout = const Duration(seconds: 8),
    this.maxTurn = const Duration(seconds: 90),
  });

  /// Quiet that closes a phrase and sends it to the transcriber.
  final Duration phraseSilence;

  /// Quiet since the last speech that ends the whole turn.
  final Duration endSilence;

  /// Voiced audio a phrase needs before it is worth transcribing.
  final Duration minSpeech;

  /// Longest phrase before it is split.
  final Duration maxPhrase;

  /// Give up (empty transcript) when nobody says anything for this long.
  final Duration noSpeechTimeout;

  /// Hard cap on one turn.
  final Duration maxTurn;
}

class PcmSpeechToText implements SpeechToText {
  PcmSpeechToText({
    required MicSource mic,
    required Transcriber transcriber,
    this.turn = const TurnConfig(),
  }) : _mic = mic,
       _transcriber = transcriber;

  final MicSource _mic;
  final Transcriber _transcriber;
  final TurnConfig turn;

  _Turn? _current;

  @override
  String get id => _transcriber.id;

  @override
  String get label => _transcriber.label;

  @override
  Future<bool> prepare() => _transcriber.load();

  @override
  Stream<SttEvent> listen({String? locale}) {
    _current?.abort();
    final t = _Turn(this, locale);
    _current = t;
    return t.stream;
  }

  @override
  Future<void> stop() async => _current?.finishNow();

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

/// Removes non-speech annotations some models emit ("[BLANK_AUDIO]",
/// "(coughs)", "♪") and returns '' when no words are left.
String cleanTranscript(String raw) {
  var text = raw
      .replaceAll(RegExp(r'\[[^\]]*\]'), ' ')
      .replaceAll(RegExp(r'\([^)]*\)'), ' ')
      .replaceAll(RegExp(r'<\|[^|]*\|>'), ' ')
      .replaceAll(RegExp(r'[♪♫*]'), ' ')
      .replaceAll(RegExp(r'\s+'), ' ')
      .trim();
  if (!RegExp(r'[\p{L}\p{N}]', unicode: true).hasMatch(text)) text = '';
  return text;
}

class _Turn {
  _Turn(this._owner, this._locale) {
    _out = StreamController<SttEvent>(onListen: _start, onCancel: abort);
    final rate = _owner._mic.sampleRate;
    final cfg = _owner.turn;
    int samples(Duration d) => rate * d.inMilliseconds ~/ 1000;
    _segmenter = PhraseSegmenter(
      sampleRate: rate,
      silenceSamples: samples(cfg.phraseSilence),
      maxSamples: samples(cfg.maxPhrase),
      minSpeechSamples: samples(cfg.minSpeech),
    );
    _framer = PcmFramer(frameSamples: rate ~/ 50);
    _endSilence = samples(cfg.endSilence);
    _noSpeech = samples(cfg.noSpeechTimeout);
    _maxTurn = samples(cfg.maxTurn);
  }

  final PcmSpeechToText _owner;
  final String? _locale;
  late final StreamController<SttEvent> _out;
  late final PhraseSegmenter _segmenter;
  late final PcmFramer _framer;
  late final int _endSilence;
  late final int _noSpeech;
  late final int _maxTurn;

  StreamSubscription<Uint8List>? _micSub;
  final List<String> _texts = [];
  Future<void> _queue = Future<void>.value();
  int _pending = 0;
  int _quietSamples = 0;
  int _turnSamples = 0;
  bool _turnOpen = false;
  bool _ended = false;

  Stream<SttEvent> get stream => _out.stream;

  void _start() {
    _micSub = _owner._mic.open().listen(
      _onAudio,
      onError: (Object e) {
        _fail(
          e is SpeechEngineException
              ? e
              : SpeechEngineException('Microphone error: $e'),
        );
      },
      onDone: finishNow,
    );
  }

  void _onAudio(Uint8List chunk) {
    if (_ended) return;
    for (final frame in _framer.add(chunk)) {
      if (_ended) return;
      final phrase = _segmenter.accept(frame);
      if (_segmenter.lastFrameWasSpeech) {
        _quietSamples = 0;
      } else {
        _quietSamples += frame.length;
      }
      if (_turnOpen) _turnSamples += frame.length;
      if (!_out.isClosed) {
        _out.add(SttLevel((_segmenter.level * 8).clamp(0.0, 1.0)));
      }
      if (phrase != null) _transcribe(phrase);
      _check();
    }
  }

  void _transcribe(Int16List phrase) {
    _turnOpen = true;
    _pending++;
    final bytes = phrase.buffer.asUint8List(
      phrase.offsetInBytes,
      phrase.lengthInBytes,
    );
    _queue = _queue.then((_) async {
      if (_out.isClosed) return;
      try {
        final raw = await _owner._transcriber.transcribe(
          bytes,
          sampleRate: _owner._mic.sampleRate,
          locale: _locale,
        );
        final text = cleanTranscript(raw);
        if (text.isNotEmpty && !_out.isClosed) {
          _texts.add(text);
          _out.add(SttPartial(_texts.join(' ')));
        }
      } catch (e) {
        _fail(
          e is SpeechEngineException
              ? e
              : SpeechEngineException('Transcription failed: $e'),
        );
      } finally {
        _pending--;
      }
      if (_pending == 0 && _texts.isEmpty) {
        // Everything heard so far was noise: this is not a turn yet.
        _turnOpen = false;
        _turnSamples = 0;
      }
      _check();
    });
  }

  /// Decides whether the turn is over.
  void _check() {
    if (_ended || _pending > 0 || _segmenter.speaking) {
      if (!_ended && _turnOpen && _turnSamples >= _maxTurn) finishNow();
      return;
    }
    if (_texts.isNotEmpty) {
      if (_quietSamples >= _endSilence) finishNow();
    } else if (_quietSamples >= _noSpeech) {
      finishNow();
    }
  }

  /// End of turn: close the open phrase, stop the mic, wait for the
  /// transcriber, emit the final event.
  Future<void> finishNow() async {
    if (_ended) return;
    _ended = true;
    final last = _segmenter.flush();
    if (last != null) _transcribe(last);
    await _release();
    await _queue;
    if (_out.isClosed) return;
    _out.add(SttFinal(_texts.join(' ')));
    await _out.close();
  }

  void _fail(SpeechEngineException e) {
    if (_out.isClosed) return;
    _ended = true;
    unawaited(_release());
    _out.addError(e);
    unawaited(_out.close());
  }

  /// Stop without a result.
  Future<void> abort() async {
    _ended = true;
    await _release();
    // Not awaited: close() only completes once a listener has seen "done".
    if (!_out.isClosed) unawaited(_out.close());
  }

  Future<void> _release() async {
    final sub = _micSub;
    _micSub = null;
    await sub?.cancel();
  }
}
