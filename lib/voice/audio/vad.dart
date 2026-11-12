/// Energy-based voice activity detection and end-of-speech detection over
/// 16-bit PCM frames. Pure Dart so it is unit-testable and engine-agnostic;
/// a neural VAD (Silero via sherpa_onnx) can replace it behind the same API.
library;

import 'dart:math' as math;
import 'dart:typed_data';

enum VadEventType { speechStart, speechEnd }

class VadEvent {
  const VadEvent(this.type);
  final VadEventType type;
}

class VadConfig {
  const VadConfig({
    this.sampleRate = 16000,
    this.frameMs = 30,
    this.startThresholdDb = 9,
    this.endThresholdDb = 5,
    this.minSpeechMs = 150,
    this.endSilenceMs = 900,
    this.minNoiseFloor = 60,
  });

  final int sampleRate;
  final int frameMs;

  /// Speech starts when frame energy exceeds the noise floor by this much.
  final double startThresholdDb;

  /// Speech continues while energy stays this far above the noise floor.
  final double endThresholdDb;

  /// Consecutive loud time needed before speech is declared.
  final int minSpeechMs;

  /// Quiet time after speech that ends the utterance.
  final int endSilenceMs;

  /// Lower bound for the RMS noise floor (int16 units) so that digital
  /// silence does not make every tiny sound look like speech.
  final double minNoiseFloor;

  int get frameSamples => sampleRate * frameMs ~/ 1000;
}

/// Feed PCM16 mono with [addPcm]; get [VadEvent]s back.
class EnergyVad {
  EnergyVad([this.config = const VadConfig()]);

  final VadConfig config;

  final List<int> _pending = [];
  double _noiseFloor = 0;
  bool _inSpeech = false;
  int _loudMs = 0;
  int _quietMs = 0;
  double _level = 0;

  bool get inSpeech => _inSpeech;

  /// Smoothed 0..1 loudness of the latest frame, for visualisers.
  double get level => _level;

  void reset() {
    _pending.clear();
    _noiseFloor = 0;
    _inSpeech = false;
    _loudMs = 0;
    _quietMs = 0;
    _level = 0;
  }

  /// [bytes] is little-endian PCM16 mono at [VadConfig.sampleRate].
  List<VadEvent> addPcm(Uint8List bytes) {
    final data = ByteData.sublistView(bytes);
    for (var i = 0; i + 1 < bytes.length; i += 2) {
      _pending.add(data.getInt16(i, Endian.little));
    }
    final events = <VadEvent>[];
    final n = config.frameSamples;
    var offset = 0;
    while (_pending.length - offset >= n) {
      final e = _processFrame(_pending, offset, n);
      if (e != null) events.add(e);
      offset += n;
    }
    if (offset > 0) _pending.removeRange(0, offset);
    return events;
  }

  VadEvent? _processFrame(List<int> samples, int start, int n) {
    var sum = 0.0;
    for (var i = start; i < start + n; i++) {
      final s = samples[i].toDouble();
      sum += s * s;
    }
    final rms = math.sqrt(sum / n);

    if (_noiseFloor == 0) {
      _noiseFloor = math.max(rms, config.minNoiseFloor);
    } else if (!_inSpeech) {
      // Track the floor quickly downward, slowly upward.
      final rate = rms < _noiseFloor ? 0.2 : 0.02;
      _noiseFloor = math.max(
        _noiseFloor + (rms - _noiseFloor) * rate,
        config.minNoiseFloor,
      );
    }

    final db = 20 * math.log(math.max(rms, 1) / _noiseFloor) / math.ln10;
    // 0 dB over floor -> 0, 30 dB over floor -> 1.
    final instant = (db / 30).clamp(0.0, 1.0);
    _level = _level * 0.6 + instant * 0.4;

    final ms = config.frameMs;
    if (!_inSpeech) {
      if (db >= config.startThresholdDb) {
        _loudMs += ms;
        if (_loudMs >= config.minSpeechMs) {
          _inSpeech = true;
          _quietMs = 0;
          return const VadEvent(VadEventType.speechStart);
        }
      } else {
        _loudMs = 0;
      }
    } else {
      if (db < config.endThresholdDb) {
        _quietMs += ms;
        if (_quietMs >= config.endSilenceMs) {
          _inSpeech = false;
          _loudMs = 0;
          return const VadEvent(VadEventType.speechEnd);
        }
      } else {
        _quietMs = 0;
      }
    }
    return null;
  }
}
