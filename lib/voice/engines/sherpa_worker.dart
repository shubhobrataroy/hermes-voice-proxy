/// A background isolate that owns the sherpa-onnx models, so synthesis and
/// transcription never block the UI.
library;

import 'dart:async';
import 'dart:isolate';
import 'dart:typed_data';

import 'package:sherpa_onnx/sherpa_onnx.dart' as sherpa;

import '../../models/model_types.dart';

/// Synthesized speech: mono float samples in [-1, 1].
class SynthesizedAudio {
  const SynthesizedAudio(this.samples, this.sampleRate);
  final Float32List samples;
  final int sampleRate;
}

class SherpaWorker {
  SherpaWorker._();

  /// One worker for the whole app.
  static final SherpaWorker instance = SherpaWorker._();

  SendPort? _commands;
  Future<void>? _starting;
  int _nextId = 0;
  final Map<int, Completer<Object?>> _pending = {};

  Future<void> _ensureStarted() {
    return _starting ??= () async {
      final ready = Completer<SendPort>();
      final replies = ReceivePort();
      replies.listen((dynamic message) {
        if (message is SendPort) {
          ready.complete(message);
          return;
        }
        final map = message as Map;
        final completer = _pending.remove(map['id']);
        if (completer == null) return;
        if (map['error'] != null) {
          completer.completeError(StateError(map['error'] as String));
        } else {
          completer.complete(map['result']);
        }
      });
      await Isolate.spawn(
        _workerMain,
        replies.sendPort,
        debugName: 'sherpa-worker',
      );
      _commands = await ready.future;
    }();
  }

  Future<Object?> _call(String op, Map<String, Object?> args) async {
    await _ensureStarted();
    final id = _nextId++;
    final completer = Completer<Object?>();
    _pending[id] = completer;
    _commands!.send({'id': id, 'op': op, ...args});
    return completer.future;
  }

  /// Loads a voice. [dir] is the installed model folder.
  Future<void> loadTts({
    required ModelRuntime runtime,
    required String dir,
    required Map<String, Object> params,
  }) =>
      _call('loadTts', {'runtime': runtime.name, 'dir': dir, 'params': params});

  Future<SynthesizedAudio> synthesize(String text, {double speed = 1.0}) async {
    final r = await _call('tts', {'text': text, 'speed': speed}) as Map;
    final data = (r['samples'] as TransferableTypedData).materialize();
    return SynthesizedAudio(data.asFloat32List(), r['sampleRate'] as int);
  }

  Future<void> unloadTts() => _call('unloadTts', const {});

  /// Loads a recogniser. [dir] is the installed model folder.
  Future<void> loadStt({
    required ModelRuntime runtime,
    required String dir,
    required Map<String, Object> params,
  }) =>
      _call('loadStt', {'runtime': runtime.name, 'dir': dir, 'params': params});

  /// [pcm16] is little-endian mono PCM16.
  Future<String> transcribe(Uint8List pcm16, int sampleRate) async {
    final r = await _call('stt', {
      'pcm': TransferableTypedData.fromList([pcm16]),
      'sampleRate': sampleRate,
    });
    return r as String;
  }

  Future<void> unloadStt() => _call('unloadStt', const {});
}

// ------------------------------------------------------------- isolate side

void _workerMain(SendPort replies) {
  final commands = ReceivePort();
  replies.send(commands.sendPort);
  var bound = false;
  sherpa.OfflineTts? tts;
  int ttsSid = 0;
  sherpa.OfflineRecognizer? recognizer;

  String join(String dir, Object? name) => '$dir/$name';

  commands.listen((dynamic message) {
    final m = message as Map;
    final id = m['id'];
    try {
      if (!bound) {
        sherpa.initBindings();
        bound = true;
      }
      Object? result;
      switch (m['op'] as String) {
        case 'loadTts':
          tts?.free();
          tts = null;
          final p = (m['params'] as Map).cast<String, Object>();
          final sub = p['dir'];
          final dir = sub == null
              ? m['dir'] as String
              : join(m['dir'] as String, sub);
          ttsSid = (p['sid'] as int?) ?? 0;
          final sherpa.OfflineTtsModelConfig model;
          if (m['runtime'] == ModelRuntime.sherpaKokoro.name) {
            model = sherpa.OfflineTtsModelConfig(
              kokoro: sherpa.OfflineTtsKokoroModelConfig(
                model: join(dir, p['model']),
                voices: join(dir, p['voices']),
                tokens: join(dir, p['tokens']),
                dataDir: join(dir, p['dataDir']),
                lexicon: p['lexicon'] == null ? '' : join(dir, p['lexicon']),
              ),
              numThreads: 4,
            );
          } else {
            model = sherpa.OfflineTtsModelConfig(
              vits: sherpa.OfflineTtsVitsModelConfig(
                model: join(dir, p['model']),
                tokens: join(dir, p['tokens']),
                dataDir: join(dir, p['dataDir']),
              ),
              numThreads: 2,
            );
          }
          tts = sherpa.OfflineTts(sherpa.OfflineTtsConfig(model: model));
        case 'tts':
          final engine = tts;
          if (engine == null) throw StateError('No voice is loaded.');
          final audio = engine.generate(
            text: m['text'] as String,
            sid: ttsSid,
            speed: (m['speed'] as num).toDouble(),
          );
          result = {
            'samples': TransferableTypedData.fromList([audio.samples]),
            'sampleRate': audio.sampleRate,
          };
        case 'unloadTts':
          tts?.free();
          tts = null;
        case 'loadStt':
          recognizer?.free();
          recognizer = null;
          final p = (m['params'] as Map).cast<String, Object>();
          final dir = m['dir'] as String;
          recognizer = sherpa.OfflineRecognizer(
            sherpa.OfflineRecognizerConfig(
              model: sherpa.OfflineModelConfig(
                moonshine: sherpa.OfflineMoonshineModelConfig(
                  preprocessor: join(dir, p['preprocessor']),
                  encoder: join(dir, p['encoder']),
                  uncachedDecoder: join(dir, p['uncachedDecoder']),
                  cachedDecoder: join(dir, p['cachedDecoder']),
                ),
                tokens: join(dir, p['tokens']),
                numThreads: 2,
              ),
            ),
          );
        case 'stt':
          final engine = recognizer;
          if (engine == null) throw StateError('No recogniser is loaded.');
          final bytes = (m['pcm'] as TransferableTypedData)
              .materialize()
              .asUint8List();
          final data = ByteData.sublistView(bytes);
          final samples = Float32List(bytes.length ~/ 2);
          for (var i = 0; i < samples.length; i++) {
            samples[i] = data.getInt16(i * 2, Endian.little) / 32768.0;
          }
          final stream = engine.createStream();
          try {
            stream.acceptWaveform(
              samples: samples,
              sampleRate: m['sampleRate'] as int,
            );
            engine.decode(stream);
            result = engine.getResult(stream).text;
          } finally {
            stream.free();
          }
        case 'unloadStt':
          recognizer?.free();
          recognizer = null;
      }
      replies.send({'id': id, 'result': result});
    } catch (e) {
      replies.send({'id': id, 'error': e.toString()});
    }
  });
}
