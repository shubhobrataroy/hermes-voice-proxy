import 'dart:async';
import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/models/model_catalog.dart';
import 'package:hermes_voice_proxy/models/model_types.dart';
import 'package:hermes_voice_proxy/voice/engines/lfm3_engines.dart';
import 'package:hermes_voice_proxy/voice/speech_engines.dart';
import 'package:hermes_voice_proxy/voice/voice_session_controller.dart';

import '../support/fakes_models.dart';

const _channel = MethodChannel('hermes_voice/lfm3');

typedef _Handler = Future<Object?> Function(MethodCall call);

/// Every call the mocked channel received, in order.
final List<MethodCall> _calls = [];

List<String> get _methods => _calls.map((c) => c.method).toList();

void _mock(_Handler handler) {
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_channel, (call) async {
        _calls.add(call);
        return handler(call);
      });
}

ModelSpec _byId(String id) =>
    defaultModelCatalog.singleWhere((m) => m.id == id);

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  final base = _byId(ModelIds.lfm3Omni);
  final voiceSpec = _byId(ModelIds.lfm3OmniVoice);

  setUp(() {
    _calls.clear();
    _mock((call) async => null);
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  group('lfm3AsrPrompt', () {
    test('no locale and English both ask for English', () {
      expect(lfm3AsrPrompt(null), 'Perform ASR in English.');
      expect(lfm3AsrPrompt('en-US'), 'Perform ASR in English.');
    });

    test('Bangla asks for Bengali', () {
      expect(lfm3AsrPrompt('bn-BD'), 'Perform ASR in Bengali.');
    });
  });

  group('Lfm3Paths', () {
    test('builds the bundle and work paths from the spec and folder', () {
      final paths = Lfm3Paths.of(base, '/m/base', voiceDir: '/m/voice');

      expect(paths.bundle, '/m/base/LFM3-Omni-2B_int8.litertlm');
      expect(paths.workDir, '/m/base/work');
      expect(paths.voiceDir, '/m/voice');
    });
  });

  group('Lfm3Transcriber', () {
    final paths = Lfm3Paths.of(base, '/m/base', voiceDir: '/m/voice');

    test('first transcribe loads once, then transcribes the audio', () async {
      _mock((call) async {
        if (call.method == 'transcribe') {
          return jsonEncode({'text': 'hello there'});
        }
        return null;
      });
      final transcriber = Lfm3Transcriber(spec: base, paths: paths);
      final pcm = Uint8List.fromList([1, 2, 3, 4]);

      final text = await transcriber.transcribe(
        pcm,
        sampleRate: 16000,
        locale: 'en-US',
      );

      expect(text, 'hello there');
      expect(_methods, ['load', 'transcribe']);
      expect(_calls.first.arguments, {
        'bundlePath': '/m/base/LFM3-Omni-2B_int8.litertlm',
        'workDir': '/m/base/work',
        'recognition': true,
      });
      final args = _calls[1].arguments as Map;
      expect(args['pcm'], pcm);
      expect(args['sampleRate'], 16000);
      expect(args['system'], 'Perform ASR in English.');
    });

    test('a second transcribe does not load again', () async {
      _mock((call) async {
        if (call.method == 'transcribe') {
          return jsonEncode({'text': 'again'});
        }
        return null;
      });
      final transcriber = Lfm3Transcriber(spec: base, paths: paths);

      await transcriber.transcribe(Uint8List(2), sampleRate: 16000);
      await transcriber.transcribe(Uint8List(2), sampleRate: 16000);

      expect(_methods.where((m) => m == 'load'), hasLength(1));
      expect(_methods.where((m) => m == 'transcribe'), hasLength(2));
    });

    test('a PlatformException becomes a SpeechEngineException with the same '
        'message', () async {
      _mock((call) async {
        if (call.method == 'transcribe') {
          throw PlatformException(code: 'decode', message: 'decoder broke');
        }
        return null;
      });
      final transcriber = Lfm3Transcriber(spec: base, paths: paths);

      await expectLater(
        transcriber.transcribe(Uint8List(2), sampleRate: 16000),
        throwsA(
          isA<SpeechEngineException>().having(
            (e) => e.message,
            'message',
            'decoder broke',
          ),
        ),
      );
    });
  });

  group('Lfm3TextToSpeech', () {
    final paths = Lfm3Paths.of(base, '/m/base', voiceDir: '/m/voice');

    test('speak loads with the speech folder, speaks the text and keeps the '
        'decoded stats', () async {
      _mock((call) async {
        switch (call.method) {
          case 'load':
            return jsonEncode({'load_ms': 12});
          case 'speak':
            return jsonEncode({'cancelled': false, 'ms': 900});
        }
        return null;
      });
      final tts = Lfm3TextToSpeech(spec: voiceSpec, paths: paths);

      await tts.speak('Hello.');

      expect(_methods, ['load', 'speak']);
      final load = _calls.first.arguments as Map;
      expect(load['speechDir'], '/m/voice');
      expect(load['recognition'], false);
      expect(_calls[1].arguments, {'text': 'Hello.'});
      expect(tts.lastStats, {'cancelled': false, 'ms': 900});
    });

    test('blank text makes no channel call', () async {
      final tts = Lfm3TextToSpeech(spec: voiceSpec, paths: paths);

      await tts.speak('   ');

      expect(_calls, isEmpty);
    });

    test('stop mid-utterance completes speak normally and keeps the old '
        'stats', () async {
      final stopped = Completer<String>();
      _mock((call) async {
        switch (call.method) {
          case 'speak':
            return stopped.future;
          case 'stop':
            stopped.complete('{"cancelled":true}');
            return null;
        }
        return null;
      });
      final tts = Lfm3TextToSpeech(spec: voiceSpec, paths: paths);

      var finished = false;
      final speaking = tts.speak('A long sentence.').then((_) {
        finished = true;
      });
      while (!_methods.contains('speak')) {
        await Future<void>.delayed(Duration.zero);
      }
      await Future<void>.delayed(Duration.zero);
      expect(finished, isFalse);

      await tts.stop();
      await expectLater(speaking, completes);

      expect(finished, isTrue);
      expect(tts.lastStats, isEmpty);
    });

    test('prefetch before prepare makes no call; after prepare it asks the '
        'engine to prefetch', () async {
      final tts = Lfm3TextToSpeech(spec: voiceSpec, paths: paths);

      tts.prefetch('Next.');
      await pumpEventQueue();
      expect(_calls, isEmpty);

      await tts.prepare();
      _calls.clear();
      tts.prefetch('Next.');
      await pumpEventQueue();

      expect(_methods, ['prefetch']);
      expect(_calls.single.arguments, {'text': 'Next.'});
    });

    test('a failing prefetch does not throw', () async {
      _mock((call) async {
        if (call.method == 'prefetch') {
          throw PlatformException(code: 'x', message: 'nope');
        }
        return null;
      });
      final tts = Lfm3TextToSpeech(spec: voiceSpec, paths: paths);
      await tts.prepare();

      expect(() => tts.prefetch('Next.'), returnsNormally);
      await pumpEventQueue();
      expect(_methods, contains('prefetch'));
    });

    test('benchmark returns the decoded map', () async {
      _mock((call) async {
        switch (call.method) {
          case 'benchmark':
            return jsonEncode({
              'gpu16': {'rtf': 1.4},
              'cpu': {'rtf': 1.8},
              'chosen': 'gpu16',
            });
        }
        return null;
      });
      final tts = Lfm3TextToSpeech(spec: voiceSpec, paths: paths);

      final result = await tts.benchmark();

      expect(result, {
        'gpu16': {'rtf': 1.4},
        'cpu': {'rtf': 1.8},
        'chosen': 'gpu16',
      });
    });
  });

  group('Lfm3Speed', () {
    test('null when nothing has been measured', () async {
      expect(await Lfm3Speed.read('/w'), isNull);
      expect(_calls.single.arguments, {'workDir': '/w'});
    });

    test('reads rtf and depth accelerator, and keeps up below 1.0', () async {
      _mock((call) async {
        return call.method == 'speed'
            ? '{"rtf":0.8,"depth_accel":"gpu16"}'
            : null;
      });

      final speed = await Lfm3Speed.read('/w');

      expect(speed, isNotNull);
      expect(speed!.rtf, 0.8);
      expect(speed.depthAccel, 'gpu16');
      expect(speed.keepsUp, isTrue);
    });

    test('does not keep up at rtf 1.6', () async {
      _mock((call) async {
        return call.method == 'speed'
            ? '{"rtf":1.6,"depth_accel":"cpu"}'
            : null;
      });

      final speed = await Lfm3Speed.read('/w');

      expect(speed!.keepsUp, isFalse);
    });
  });

  group('engine selection', () {
    test(
      'transcriberFor gives an Lfm3Transcriber for the recognition entry',
      () {
        final transcriber = transcriberFor(base, '/m/base');

        expect(transcriber, isA<Lfm3Transcriber>());
        expect(
          (transcriber as Lfm3Transcriber).paths.bundle,
          '/m/base/LFM3-Omni-2B_int8.litertlm',
        );
      },
    );

    test('transcriberFor gives null for the voice entry', () {
      expect(transcriberFor(voiceSpec, '/m/voice'), isNull);
    });

    test('lfm3VoicePaths needs both parts installed', () {
      final onlyBase = FakeModelManager(
        defaultModelCatalog,
        initial: {
          ModelIds.lfm3Omni: const ModelStatus(phase: ModelPhase.installed),
        },
      );
      final onlyVoice = FakeModelManager(
        defaultModelCatalog,
        initial: {
          ModelIds.lfm3OmniVoice: const ModelStatus(
            phase: ModelPhase.installed,
          ),
        },
      );
      final both = FakeModelManager(
        defaultModelCatalog,
        initial: {
          ModelIds.lfm3Omni: const ModelStatus(phase: ModelPhase.installed),
          ModelIds.lfm3OmniVoice: const ModelStatus(
            phase: ModelPhase.installed,
          ),
        },
      );

      expect(lfm3VoicePaths(onlyBase), isNull);
      expect(lfm3VoicePaths(onlyVoice), isNull);

      final paths = lfm3VoicePaths(both);
      expect(paths, isNotNull);
      expect(
        paths!.bundle,
        '/fake/${ModelIds.lfm3Omni}/LFM3-Omni-2B_int8.litertlm',
      );
      expect(paths.workDir, '/fake/${ModelIds.lfm3Omni}/work');
      expect(paths.voiceDir, '/fake/${ModelIds.lfm3OmniVoice}');
    });
  });
}
