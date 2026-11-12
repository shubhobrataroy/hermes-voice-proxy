/// Splits live microphone audio into spoken phrases.
///
/// A direct port of `PhraseSegmenter` from the Transcription SDK
/// (`sbr-transcriber-litert-lm`, `Audio.kt`), with the same thresholds and
/// the same test-suite, plus one extra knob ([minSpeechSamples]) so a voice
/// turn can ask for a little more than a click before it counts.
///
/// Voice activity: a frame is speech when it is louder than both the fixed
/// [threshold] and [noiseRatio] x the tracked background noise floor. The
/// floor drops quickly in quiet gaps and rises slowly, so steady room noise
/// (fans, hum) stops counting as speech after a while, while normal speech,
/// which has pauses between words, keeps the floor low.
library;

import 'dart:math' as math;
import 'dart:typed_data';

class PhraseSegmenter {
  PhraseSegmenter({
    this.sampleRate = 16000,
    int? silenceSamples,
    int? maxSamples,
    int? minSpeechSamples,
    this.threshold = 0.012,
    this.noiseRatio = 2.5,
  }) : silenceSamples = silenceSamples ?? sampleRate * 7 ~/ 10,
       maxSamples = maxSamples ?? sampleRate * 8,
       minSpeechSamples = minSpeechSamples ?? sampleRate ~/ 10;

  final int sampleRate;

  /// Trailing silence that closes a phrase (default 700 ms).
  final int silenceSamples;

  /// Longest phrase before it is split (default 8 s).
  final int maxSamples;

  /// A phrase with less voiced audio than this is dropped (default 100 ms).
  final int minSpeechSamples;

  /// Fixed loudness floor (RMS, 0..1).
  final double threshold;

  /// How far above the tracked noise floor a frame must be.
  final double noiseRatio;

  final List<Int16List> _preroll = [];
  int _prerollSamples = 0;
  final List<Int16List> _phrase = [];
  int _phraseSamples = 0;
  int _trailingSilence = 0;
  int _speechSamples = 0;
  double _noiseFloor = 0;
  double _level = 0;
  bool _lastFrameSpeech = false;

  /// True while a phrase is open: voice was heard and trailing silence has
  /// not ended it yet.
  bool get speaking => _phraseSamples > 0;

  /// Whether the most recent frame was classified as speech.
  bool get lastFrameWasSpeech => _lastFrameSpeech;

  /// RMS of the most recent frame (0..1).
  double get level => _level;

  /// Voiced samples in the open phrase so far.
  int get speechSamples => _speechSamples;

  /// Feed one frame (ideally 20 ms). Returns a finished phrase, or null.
  Int16List? accept(Int16List frame) {
    final level = rms(frame);
    _level = level;
    final speech = level >= math.max(threshold, _noiseFloor * noiseRatio);
    _lastFrameSpeech = speech;
    _trackNoise(level, frame.length);
    if (_phraseSamples == 0 && !speech) {
      _preroll.add(frame);
      _prerollSamples += frame.length;
      // Keep the most recent 200 ms.
      final limit = sampleRate ~/ 5;
      while (_prerollSamples > limit && _preroll.isNotEmpty) {
        final excess = _prerollSamples - limit;
        final first = _preroll.first;
        if (first.length <= excess) {
          _preroll.removeAt(0);
          _prerollSamples -= first.length;
        } else {
          _preroll[0] = Int16List.sublistView(first, excess);
          _prerollSamples -= excess;
        }
      }
      return null;
    }
    if (_phraseSamples == 0) {
      _phrase.addAll(_preroll);
      _phraseSamples += _prerollSamples;
      _preroll.clear();
      _prerollSamples = 0;
    }
    _phrase.add(frame);
    _phraseSamples += frame.length;
    if (speech) {
      _trailingSilence = 0;
      _speechSamples += frame.length;
    } else {
      _trailingSilence += frame.length;
    }
    return (_trailingSilence >= silenceSamples || _phraseSamples >= maxSamples)
        ? flush()
        : null;
  }

  /// Close the open phrase now. Null when there is none, or it held too
  /// little voiced audio to be worth transcribing.
  Int16List? flush() {
    Int16List? result;
    if (_speechSamples >= minSpeechSamples && _phraseSamples > 0) {
      result = Int16List(_phraseSamples);
      var offset = 0;
      for (final f in _phrase) {
        result.setRange(offset, offset + f.length, f);
        offset += f.length;
      }
    }
    _phrase.clear();
    _phraseSamples = 0;
    _preroll.clear();
    _prerollSamples = 0;
    _trailingSilence = 0;
    _speechSamples = 0;
    return result;
  }

  // Fast fall (~0.2 s), slow rise (~40 s); scaled by frame length so frame
  // size does not matter.
  void _trackNoise(double level, int samples) {
    final frames = samples / (sampleRate / 50.0);
    final rate = level < _noiseFloor ? 0.1 : 0.0005;
    _noiseFloor += (level - _noiseFloor) * math.min(1.0, rate * frames);
  }
}

/// Root-mean-square loudness of PCM16 samples, 0..1.
double rms(Int16List frame) {
  if (frame.isEmpty) return 0;
  var sum = 0.0;
  for (final s in frame) {
    final v = s / 32768.0;
    sum += v * v;
  }
  return math.sqrt(sum / frame.length);
}

/// Wraps mono PCM16 samples in a WAV container.
Uint8List wav(Int16List samples, {int sampleRate = 16000}) {
  final dataSize = samples.length * 2;
  final out = ByteData(44 + dataSize);
  void ascii(int offset, String value) {
    for (var i = 0; i < value.length; i++) {
      out.setUint8(offset + i, value.codeUnitAt(i));
    }
  }

  ascii(0, 'RIFF');
  out.setUint32(4, 36 + dataSize, Endian.little);
  ascii(8, 'WAVE');
  ascii(12, 'fmt ');
  out.setUint32(16, 16, Endian.little);
  out.setUint16(20, 1, Endian.little);
  out.setUint16(22, 1, Endian.little);
  out.setUint32(24, sampleRate, Endian.little);
  out.setUint32(28, sampleRate * 2, Endian.little);
  out.setUint16(32, 2, Endian.little);
  out.setUint16(34, 16, Endian.little);
  ascii(36, 'data');
  out.setUint32(40, dataSize, Endian.little);
  for (var i = 0; i < samples.length; i++) {
    out.setInt16(44 + i * 2, samples[i], Endian.little);
  }
  return out.buffer.asUint8List();
}

/// Re-chunks an arbitrary PCM16 little-endian byte stream into fixed frames.
class PcmFramer {
  PcmFramer({this.frameSamples = 320});

  final int frameSamples;
  final BytesBuilder _carry = BytesBuilder(copy: true);

  /// Returns the complete frames now available.
  List<Int16List> add(Uint8List bytes) {
    _carry.add(bytes);
    final frameBytes = frameSamples * 2;
    if (_carry.length < frameBytes) return const [];
    final all = _carry.takeBytes();
    final frames = <Int16List>[];
    var offset = 0;
    final data = ByteData.sublistView(all);
    while (all.length - offset >= frameBytes) {
      final frame = Int16List(frameSamples);
      for (var i = 0; i < frameSamples; i++) {
        frame[i] = data.getInt16(offset + i * 2, Endian.little);
      }
      frames.add(frame);
      offset += frameBytes;
    }
    if (offset < all.length) _carry.add(Uint8List.sublistView(all, offset));
    return frames;
  }

  void reset() => _carry.clear();
}
