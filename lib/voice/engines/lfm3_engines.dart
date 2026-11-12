/// LFM3 Omni on the phone: one native engine (LiteRT graphs, Android) that
/// both listens and speaks. Recognition is fed by the app's phrase
/// segmentation like every other model; speech is streamed by the native
/// side, which plays audio while the rest of the sentence is still being
/// made.
library;

import 'dart:async';
import 'dart:convert';

import 'package:flutter/services.dart';

import '../../models/model_types.dart';
import '../speech_engines.dart';
import 'pcm_speech_to_text.dart';

const _channel = MethodChannel('hermes_voice/lfm3');

/// Where the engine's files are.
class Lfm3Paths {
  const Lfm3Paths({required this.bundle, required this.workDir, this.voiceDir});

  /// From the recognition entry's spec and folder, plus the voice entry's
  /// folder when it is installed.
  factory Lfm3Paths.of(ModelSpec base, String baseDir, {String? voiceDir}) =>
      Lfm3Paths(
        bundle: '$baseDir/${base.params['model']}',
        workDir: '$baseDir/${base.params['work'] ?? 'work'}',
        voiceDir: voiceDir,
      );

  final String bundle;
  final String workDir;
  final String? voiceDir;
}

Map<String, Object?> _decode(String? json) =>
    json == null ? const {} : (jsonDecode(json) as Map).cast<String, Object?>();

Future<T> _guard<T>(String what, Future<T> Function() call) async {
  try {
    return await call();
  } on PlatformException catch (e) {
    throw SpeechEngineException(e.message ?? '$what failed.');
  } on MissingPluginException {
    throw const SpeechEngineException('LFM3 Omni only runs on Android.');
  }
}

/// How fast this phone makes LFM3 speech, as last measured.
class Lfm3Speed {
  const Lfm3Speed({required this.rtf, required this.depthAccel});

  /// Seconds of compute per second of speech. Above 1 the phone cannot keep
  /// up and playback is held back before each sentence.
  final double rtf;

  /// Where the depth decoder runs: `gpu16` or `cpu`.
  final String depthAccel;

  bool get keepsUp => rtf < 1.0;

  /// Null when nothing has been measured on this phone yet.
  static Future<Lfm3Speed?> read(String workDir) async {
    try {
      final json = await _channel.invokeMethod<String>('speed', {
        'workDir': workDir,
      });
      if (json == null) return null;
      final m = _decode(json);
      final rtf = (m['rtf'] as num?)?.toDouble();
      if (rtf == null || rtf <= 0) return null;
      return Lfm3Speed(rtf: rtf, depthAccel: '${m['depth_accel'] ?? ''}');
    } catch (_) {
      return null;
    }
  }
}

/// The system prompt for recognition. The model card documents English
/// only; another spoken language is passed through as asked, untested.
String lfm3AsrPrompt(String? locale) {
  final code = locale?.split(RegExp('[-_]')).first.toLowerCase();
  const names = {
    'bn': 'Bengali',
    'hi': 'Hindi',
    'es': 'Spanish',
    'fr': 'French',
    'de': 'German',
    'ja': 'Japanese',
    'ko': 'Korean',
    'zh': 'Chinese',
    'ar': 'Arabic',
  };
  return 'Perform ASR in ${names[code] ?? 'English'}.';
}

class Lfm3Transcriber implements Transcriber {
  Lfm3Transcriber({required this.spec, required this.paths});
  final ModelSpec spec;
  final Lfm3Paths paths;
  Future<void>? _loaded;

  @override
  String get id => spec.id;

  @override
  String get label => spec.name;

  /// Timings of the last [transcribe] (milliseconds, from the native side).
  Map<String, Object?> lastStats = const {};

  @override
  Future<bool> load() async {
    await (_loaded ??=
        _guard('Loading ${spec.name}', () async {
          await _channel.invokeMethod<String>('load', {
            'bundlePath': paths.bundle,
            'workDir': paths.workDir,
            'recognition': true,
          });
        }).catchError((Object e) {
          _loaded = null;
          throw e;
        }));
    return true;
  }

  @override
  Future<String> transcribe(
    Uint8List pcm16, {
    required int sampleRate,
    String? locale,
  }) async {
    await load();
    final json = await _guard(
      'Transcription',
      () => _channel.invokeMethod<String>('transcribe', {
        'pcm': pcm16,
        'sampleRate': sampleRate,
        'system': lfm3AsrPrompt(locale),
      }),
    );
    lastStats = _decode(json);
    return '${lastStats['text'] ?? ''}';
  }

  /// The engine is shared with the voice; it stays loaded.
  @override
  Future<void> unload() async {}
}

class Lfm3TextToSpeech implements TextToSpeech, PrefetchingTextToSpeech {
  Lfm3TextToSpeech({required this.spec, required this.paths})
    : assert(paths.voiceDir != null);
  final ModelSpec spec;
  final Lfm3Paths paths;
  Future<void>? _loaded;

  @override
  String get id => spec.id;

  @override
  String get label => spec.name;

  /// Timings of the last sentence spoken to the end.
  Map<String, Object?> lastStats = const {};

  /// What loading reported (times, where the depth decoder runs).
  Map<String, Object?> loadRecord = const {};

  @override
  Future<bool> prepare() async {
    await (_loaded ??=
        _guard('Loading ${spec.name}', () async {
          loadRecord = _decode(
            await _channel.invokeMethod<String>('load', {
              'bundlePath': paths.bundle,
              'workDir': paths.workDir,
              'speechDir': paths.voiceDir,
              'recognition': false,
            }),
          );
        }).catchError((Object e) {
          _loaded = null;
          throw e;
        }));
    return true;
  }

  @override
  Future<void> speak(String text, {String? locale}) async {
    if (text.trim().isEmpty) return;
    await prepare();
    final stats = _decode(
      await _guard(
        'Speaking',
        () => _channel.invokeMethod<String>('speak', {'text': text}),
      ),
    );
    if (stats['cancelled'] != true) lastStats = stats;
  }

  @override
  void prefetch(String text) {
    if (_loaded == null || text.trim().isEmpty) return;
    unawaited(
      _channel
          .invokeMethod<void>('prefetch', {'text': text})
          .catchError((Object _) {}),
    );
  }

  /// Stops the sentence mid-word; the pending [speak] completes.
  @override
  Future<void> stop() async {
    try {
      await _channel.invokeMethod<void>('stop');
    } on MissingPluginException {
      // Not on Android: nothing is playing.
    }
  }

  /// Measures the depth decoder on the GPU and on the CPU with a silent
  /// sentence and keeps the faster one. Returns both results, keyed
  /// `gpu16` / `cpu`, plus `chosen`.
  Future<Map<String, Object?>> benchmark([String? text]) async {
    await prepare();
    return _decode(
      await _guard(
        'Measuring',
        () => _channel.invokeMethod<String>('benchmark', {'text': ?text}),
      ),
    );
  }

  @override
  Future<void> dispose() => stop();
}
