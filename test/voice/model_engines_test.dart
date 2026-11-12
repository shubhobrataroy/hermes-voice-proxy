import 'dart:async';
import 'dart:typed_data';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/app/providers.dart';
import 'package:hermes_voice_proxy/models/model_catalog.dart';
import 'package:hermes_voice_proxy/models/model_types.dart';
import 'package:hermes_voice_proxy/settings/app_settings.dart';
import 'package:hermes_voice_proxy/voice/audio/mic_source.dart';
import 'package:hermes_voice_proxy/voice/engines/model_engines.dart';
import 'package:hermes_voice_proxy/voice/engines/pcm_speech_to_text.dart';
import 'package:hermes_voice_proxy/voice/engines/sherpa_worker.dart';
import 'package:hermes_voice_proxy/voice/speech_engines.dart';
import 'package:hermes_voice_proxy/voice/voice_session_controller.dart';

import '../support/fakes_models.dart';
import 'voice_session_test.dart' show FakeStt, FakeTts;

/// Records synthesis requests. Can fail, or hold synthesis open until told.
class FakeSynth implements Synthesizer {
  int loadCount = 0;
  StateError? loadError;
  StateError? synthError;

  /// When set, [synthesize] waits for this before returning audio.
  Completer<void>? hold;
  final List<String> texts = [];

  @override
  Future<void> load() async {
    loadCount++;
    final e = loadError;
    if (e != null) throw e;
  }

  @override
  Future<SynthesizedAudio> synthesize(String text) async {
    texts.add(text);
    final e = synthError;
    if (e != null) throw e;
    final gate = hold;
    if (gate != null) await gate.future;
    return SynthesizedAudio(Float32List(100), 22050);
  }
}

/// Records playback. Each [play] lasts until the test calls [finish] or
/// [stop] is called.
class FakePlayer implements PcmPlayer {
  final List<({int length, int sampleRate})> plays = [];
  int stopCount = 0;
  StateError? playError;
  Completer<void>? _inFlight;

  @override
  Future<void> play(Float32List samples, int sampleRate) {
    final e = playError;
    if (e != null) return Future.error(e);
    plays.add((length: samples.length, sampleRate: sampleRate));
    final c = Completer<void>();
    _inFlight = c;
    return c.future;
  }

  /// Simulates the current clip reaching its end.
  void finish() {
    final c = _inFlight;
    _inFlight = null;
    c?.complete();
  }

  @override
  Future<void> stop() async {
    stopCount++;
    finish();
  }
}

class FakeMic implements MicSource {
  @override
  int get sampleRate => 16000;

  @override
  Stream<Uint8List> open() => const Stream.empty();
}

ProviderContainer _container({
  required AppSettings settings,
  required ModelManager models,
  required FakeStt stt,
  required FakeTts tts,
}) {
  final container = ProviderContainer(
    overrides: [
      initialSettingsProvider.overrideWithValue(settings),
      modelManagerProvider.overrideWithValue(models),
      systemSpeechToTextProvider.overrideWithValue(stt),
      systemTextToSpeechProvider.overrideWithValue(tts),
      micSourceProvider.overrideWithValue(FakeMic()),
      pcmPlayerProvider.overrideWithValue(FakePlayer()),
    ],
  );
  addTearDown(container.dispose);
  return container;
}

/// A catalogue where [ModelIds] given in [installed] report as installed.
FakeModelManager _models({Iterable<String> installed = const []}) {
  return FakeModelManager(
    defaultModelCatalog,
    initial: {
      for (final id in installed)
        id: const ModelStatus(phase: ModelPhase.installed),
    },
  );
}

void main() {
  group('NeuralTextToSpeech', () {
    late FakeSynth synth;
    late FakePlayer player;
    late NeuralTextToSpeech tts;

    setUp(() {
      synth = FakeSynth();
      player = FakePlayer();
      tts = NeuralTextToSpeech(
        id: 'piper',
        label: 'Piper',
        synthesizer: synth,
        player: player,
      );
    });

    test('speak loads, synthesizes and plays, and completes when the '
        'player finishes', () async {
      var completed = false;
      final done = tts.speak('Hello there.').then((_) => completed = true);
      await pumpEventQueue();

      expect(synth.loadCount, 1);
      expect(synth.texts, ['Hello there.']);
      expect(player.plays, hasLength(1));
      expect(player.plays.single.length, 100);
      expect(player.plays.single.sampleRate, 22050);
      expect(completed, isFalse);

      player.finish();
      await done;
      expect(completed, isTrue);
    });

    test('blank text does nothing', () async {
      await tts.speak('   ');
      expect(synth.loadCount, 0);
      expect(synth.texts, isEmpty);
      expect(player.plays, isEmpty);
    });

    test('stop during playback completes the pending speak and stops the '
        'player', () async {
      final done = tts.speak('Long sentence.');
      await pumpEventQueue();
      expect(player.plays, hasLength(1));

      await tts.stop();
      await expectLater(done, completes);
      expect(player.stopCount, 1);
    });

    test('stop while synthesis is running: nothing is played and speak '
        'completes', () async {
      synth.hold = Completer<void>();
      final done = tts.speak('Still synthesizing.');
      await pumpEventQueue();
      expect(synth.texts, ['Still synthesizing.']);

      await tts.stop();
      synth.hold!.complete();
      await expectLater(done, completes);
      expect(player.plays, isEmpty);
    });

    test('a synthesizer failure surfaces as SpeechEngineException', () async {
      synth.synthError = StateError('bad phonemes');
      await expectLater(
        tts.speak('Hi.'),
        throwsA(isA<SpeechEngineException>()),
      );
      expect(player.plays, isEmpty);
    });

    test('a load failure from prepare() surfaces as SpeechEngineException', () {
      synth.loadError = StateError('missing model file');
      expect(tts.prepare(), throwsA(isA<SpeechEngineException>()));
    });

    test('a player failure surfaces as SpeechEngineException', () async {
      player.playError = StateError('audio track closed');
      await expectLater(
        tts.speak('Hi.'),
        throwsA(isA<SpeechEngineException>()),
      );
    });
  });

  group('GemmaTranscriber.languagesFor', () {
    test('no locale means Bangla and English', () {
      expect(GemmaTranscriber.languagesFor(null), ['bn', 'en']);
    });

    test('English alone is English only', () {
      expect(GemmaTranscriber.languagesFor('en-US'), ['en']);
    });

    test('Bangla pairs with English', () {
      expect(GemmaTranscriber.languagesFor('bn-BD'), ['bn', 'en']);
    });

    test('a supported language pairs with English', () {
      expect(GemmaTranscriber.languagesFor('hi'), ['hi', 'en']);
    });

    test('an unsupported language falls back to Bangla and English', () {
      expect(GemmaTranscriber.languagesFor('sw-KE'), ['bn', 'en']);
    });
  });

  group('engine selection', () {
    group('textToSpeechProvider', () {
      test('no ttsModelId uses the system voice', () {
        final stt = FakeStt();
        final tts = FakeTts();
        final container = _container(
          settings: const AppSettings(),
          models: _models(installed: [ModelIds.piperLessac]),
          stt: stt,
          tts: tts,
        );
        expect(identical(container.read(textToSpeechProvider), tts), isTrue);
      });

      test('a chosen but uninstalled voice uses the system voice', () {
        final tts = FakeTts();
        final container = _container(
          settings: const AppSettings(ttsModelId: ModelIds.piperLessac),
          models: _models(),
          stt: FakeStt(),
          tts: tts,
        );
        expect(identical(container.read(textToSpeechProvider), tts), isTrue);
      });

      test('a chosen and installed voice is a NeuralTextToSpeech', () {
        final tts = FakeTts();
        final container = _container(
          settings: const AppSettings(ttsModelId: ModelIds.piperLessac),
          models: _models(installed: [ModelIds.piperLessac]),
          stt: FakeStt(),
          tts: tts,
        );
        final engine = container.read(textToSpeechProvider);
        expect(engine, isA<NeuralTextToSpeech>());
        expect(engine.id, ModelIds.piperLessac);
      });
    });

    group('speechToTextProvider', () {
      test('no sttModelId uses the system recogniser', () {
        final stt = FakeStt();
        final container = _container(
          settings: const AppSettings(),
          models: _models(installed: [ModelIds.moonshineTiny]),
          stt: stt,
          tts: FakeTts(),
        );
        expect(identical(container.read(speechToTextProvider), stt), isTrue);
      });

      test(
        'a chosen but uninstalled recogniser uses the system recogniser',
        () {
          final stt = FakeStt();
          final container = _container(
            settings: const AppSettings(sttModelId: ModelIds.moonshineTiny),
            models: _models(),
            stt: stt,
            tts: FakeTts(),
          );
          expect(identical(container.read(speechToTextProvider), stt), isTrue);
        },
      );

      test('a chosen and installed recogniser is a PcmSpeechToText', () {
        final container = _container(
          settings: const AppSettings(sttModelId: ModelIds.moonshineTiny),
          models: _models(installed: [ModelIds.moonshineTiny]),
          stt: FakeStt(),
          tts: FakeTts(),
        );
        final engine = container.read(speechToTextProvider);
        expect(engine, isA<PcmSpeechToText>());
        expect(engine.id, ModelIds.moonshineTiny);
      });
    });
  });
}
