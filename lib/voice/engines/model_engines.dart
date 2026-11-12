// ignore_for_file: prefer_initializing_formals
/// Speech engines backed by downloaded models.
library;

import 'dart:async';
import 'dart:typed_data';

import 'package:flutter/services.dart';

import '../../models/model_types.dart';
import '../audio/phrase_segmenter.dart';
import '../speech_engines.dart';
import 'pcm_speech_to_text.dart';
import 'sherpa_worker.dart';

/// Plays synthesized audio. Completes when playback finished or was stopped.
abstract class PcmPlayer {
  Future<void> play(Float32List samples, int sampleRate);
  Future<void> stop();
}

/// [PcmPlayer] backed by the app's Android `AudioTrack` channel.
class ChannelPcmPlayer implements PcmPlayer {
  static const _channel = MethodChannel('hermes_voice/pcm_player');

  @override
  Future<void> play(Float32List samples, int sampleRate) =>
      _channel.invokeMethod<void>('play', {
        'pcm': samples.buffer.asUint8List(
          samples.offsetInBytes,
          samples.lengthInBytes,
        ),
        'sampleRate': sampleRate,
      });

  @override
  Future<void> stop() => _channel.invokeMethod<void>('stop');
}

/// What the neural voice needs from the synthesizer (the sherpa worker).
abstract class Synthesizer {
  Future<void> load();
  Future<SynthesizedAudio> synthesize(String text);
}

class SherpaSynthesizer implements Synthesizer {
  SherpaSynthesizer({required this.spec, required this.dir});
  final ModelSpec spec;
  final String dir;
  Future<void>? _loaded;

  @override
  Future<void> load() => _loaded ??= SherpaWorker.instance
      .loadTts(runtime: spec.runtime, dir: dir, params: spec.params)
      .catchError((Object e) {
        _loaded = null;
        throw e;
      });

  @override
  Future<SynthesizedAudio> synthesize(String text) =>
      SherpaWorker.instance.synthesize(text);
}

/// A downloaded neural voice: synthesize a sentence, then play it.
class NeuralTextToSpeech implements TextToSpeech, PrefetchingTextToSpeech {
  NeuralTextToSpeech({
    required this.id,
    required this.label,
    required Synthesizer synthesizer,
    required PcmPlayer player,
  }) : _synth = synthesizer,
       _player = player;

  final Synthesizer _synth;
  final PcmPlayer _player;

  /// Bumped by [stop]; a sentence synthesized for an older value is dropped.
  int _generation = 0;

  @override
  final String id;

  @override
  final String label;

  @override
  Future<bool> prepare() async {
    try {
      await _synth.load();
      return true;
    } catch (e) {
      throw SpeechEngineException('Could not load the voice: $e');
    }
  }

  @override
  Future<void> speak(String text, {String? locale}) async {
    if (text.trim().isEmpty) return;
    final mine = _generation;
    await prepare();
    final SynthesizedAudio audio;
    try {
      final ready = _prefetchedText == text ? _prefetched : null;
      _prefetchedText = null;
      _prefetched = null;
      audio = await (ready ?? _synth.synthesize(text));
    } catch (e) {
      throw SpeechEngineException('Speech output failed: $e');
    }
    if (mine != _generation || audio.samples.isEmpty) return;
    try {
      await _player.play(audio.samples, audio.sampleRate);
    } catch (e) {
      throw SpeechEngineException('Speech output failed: $e');
    }
  }

  String? _prefetchedText;
  Future<SynthesizedAudio>? _prefetched;

  /// Synthesizes the next sentence while the current one plays.
  @override
  void prefetch(String text) {
    if (text.trim().isEmpty || _prefetchedText == text) return;
    _prefetchedText = text;
    // Errors are surfaced when (and if) the sentence is actually spoken.
    _prefetched = _synth.synthesize(text)..ignore();
  }

  @override
  Future<void> stop() async {
    _generation++;
    _prefetchedText = null;
    _prefetched = null;
    try {
      await _player.stop();
    } catch (_) {
      // Nothing was playing.
    }
  }

  @override
  Future<void> dispose() => stop();
}

/// Moonshine (or another sherpa-onnx recogniser) as a [Transcriber].
class SherpaTranscriber implements Transcriber {
  SherpaTranscriber({required this.spec, required this.dir});
  final ModelSpec spec;
  final String dir;
  Future<void>? _loaded;

  @override
  String get id => spec.id;

  @override
  String get label => spec.name;

  @override
  Future<bool> load() async {
    try {
      await (_loaded ??= SherpaWorker.instance.loadStt(
        runtime: spec.runtime,
        dir: dir,
        params: spec.params,
      ));
      return true;
    } catch (e) {
      _loaded = null;
      throw SpeechEngineException('Could not load ${spec.name}: $e');
    }
  }

  @override
  Future<String> transcribe(
    Uint8List pcm16, {
    required int sampleRate,
    String? locale,
  }) => SherpaWorker.instance.transcribe(pcm16, sampleRate);

  @override
  Future<void> unload() async {
    _loaded = null;
    await SherpaWorker.instance.unloadStt();
  }
}

/// Gemma on LiteRT-LM through the Transcription SDK (Android).
class GemmaTranscriber implements Transcriber {
  GemmaTranscriber({required this.spec, required this.dir});
  final ModelSpec spec;
  final String dir;

  static const _channel = MethodChannel('hermes_voice/gemma');

  /// Languages the SDK's prompt understands.
  static const supported = {
    'bn', 'en', 'hi', 'ur', 'ar', 'es', 'fr', 'de', 'ja', 'ko', 'zh', //
  };

  String? _loadedFor;

  @override
  String get id => spec.id;

  @override
  String get label => spec.name;

  /// With no spoken language chosen: Bangla and English (the SDK's home turf).
  static List<String> languagesFor(String? locale) {
    final code = locale?.split(RegExp('[-_]')).first.toLowerCase();
    if (code == null || !supported.contains(code)) return const ['bn', 'en'];
    return code == 'en' ? const ['en'] : [code, 'en'];
  }

  Future<void> _ensure(String? locale) async {
    final languages = languagesFor(locale);
    final key = languages.join(',');
    if (_loadedFor == key) return;
    try {
      await _channel.invokeMethod<String>('load', {
        'modelPath': '$dir/${spec.params['model']}',
        'languages': languages,
      });
      _loadedFor = key;
    } on PlatformException catch (e) {
      throw SpeechEngineException(e.message ?? 'Could not load ${spec.name}.');
    } on MissingPluginException {
      throw SpeechEngineException('${spec.name} only runs on Android.');
    }
  }

  @override
  Future<bool> load() async {
    await _ensure(null);
    return true;
  }

  @override
  Future<String> transcribe(
    Uint8List pcm16, {
    required int sampleRate,
    String? locale,
  }) async {
    if (locale != null) await _ensure(locale);
    final samples = Int16List.sublistView(pcm16);
    try {
      final text = await _channel.invokeMethod<String>('transcribe', {
        'wav': wav(samples, sampleRate: sampleRate),
      });
      return text ?? '';
    } on PlatformException catch (e) {
      throw SpeechEngineException(e.message ?? 'Transcription failed.');
    }
  }

  @override
  Future<void> unload() async {
    _loadedFor = null;
    try {
      await _channel.invokeMethod<void>('unload');
    } catch (_) {
      // Not loaded.
    }
  }
}
