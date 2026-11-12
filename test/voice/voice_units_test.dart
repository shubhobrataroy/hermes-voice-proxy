import 'dart:async';
import 'dart:math' as math;
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/hermes/hermes_models.dart';
import 'package:hermes_voice_proxy/settings/app_settings.dart';
import 'package:hermes_voice_proxy/voice/audio/mic_source.dart';
import 'package:hermes_voice_proxy/voice/audio/vad.dart';
import 'package:hermes_voice_proxy/voice/engines/pcm_speech_to_text.dart';
import 'package:hermes_voice_proxy/voice/sentence_splitter.dart';
import 'package:hermes_voice_proxy/voice/speech_engines.dart';
import 'package:hermes_voice_proxy/voice/voice_route.dart';

/// [ms] of a 220 Hz tone at [amplitude] (int16 units), 16 kHz PCM16.
Uint8List tone(int ms, double amplitude) {
  final n = 16 * ms;
  final data = ByteData(n * 2);
  for (var i = 0; i < n; i++) {
    final v = (amplitude * math.sin(2 * math.pi * 220 * i / 16000)).round();
    data.setInt16(i * 2, v, Endian.little);
  }
  return data.buffer.asUint8List();
}

class FakeMic implements MicSource {
  final controller = StreamController<Uint8List>();
  bool cancelled = false;

  @override
  int get sampleRate => 16000;

  @override
  Stream<Uint8List> open() {
    controller.onCancel = () => cancelled = true;
    return controller.stream;
  }
}

class FakeTranscriber implements Transcriber {
  Uint8List? received;
  String result = 'hello world';

  @override
  String get id => 'fake';
  @override
  String get label => 'Fake';
  @override
  Future<bool> load() async => true;
  @override
  Future<void> unload() async {}

  @override
  Future<String> transcribe(
    Uint8List pcm16, {
    required int sampleRate,
    String? locale,
  }) async {
    received = pcm16;
    return result;
  }
}

void main() {
  group('SentenceSplitter', () {
    test('emits only complete sentences and flushes the rest', () {
      final s = SentenceSplitter();
      expect(s.add('Hello wor'), isEmpty);
      expect(s.add('ld. How are'), ['Hello world.']);
      expect(s.add(' you? I am'), ['How are you?']);
      expect(s.flush(), ['I am']);
      expect(s.flush(), isEmpty);
    });

    test('a terminator at the very end waits for what follows', () {
      final s = SentenceSplitter();
      expect(s.add('Version 3.'), isEmpty);
      expect(s.add('5 is out. '), ['Version 3.5 is out.']);
    });

    test('does not split on abbreviations or list numbers', () {
      final s = SentenceSplitter();
      expect(s.add('Use e.g. apples. '), ['Use e.g. apples.']);
      expect(s.add('1. First item\n2. Second item\n'), [
        '1. First item',
        '2. Second item',
      ]);
    });

    test('newlines split; markdown is stripped; empty chunks dropped', () {
      final s = SentenceSplitter();
      final out = s.add('# Title\n\n- **bold** item\n---\n`code` here\n');
      expect(out, ['Title', 'bold item', 'code here']);
    });

    test('long text without punctuation is force-split', () {
      final s = SentenceSplitter(maxChunkLength: 40);
      final out = s.add(List.filled(30, 'word').join(' '));
      expect(out, isNotEmpty);
      expect(out.every((c) => c.length <= 40), isTrue);
    });

    test('speakable handles links and code blocks', () {
      expect(
        speakable('See [the docs](https://x.y/z) now'),
        'See the docs now',
      );
      expect(
        speakable('Go to https://example.com/a?b=1 please'),
        'Go to link please',
      );
      expect(speakable('```dart\nvoid main() {}\n```'), 'code block.');
      expect(speakable('***'), '');
    });
  });

  group('EnergyVad', () {
    test('silence produces no events', () {
      final vad = EnergyVad();
      expect(vad.addPcm(tone(2000, 20)), isEmpty);
      expect(vad.inSpeech, isFalse);
    });

    test('detects speech start and end after trailing silence', () {
      final vad = EnergyVad();
      final events = <VadEventType>[];
      void feed(Uint8List pcm) =>
          events.addAll(vad.addPcm(pcm).map((e) => e.type));
      feed(tone(500, 40));
      feed(tone(600, 6000));
      expect(events, [VadEventType.speechStart]);
      expect(vad.level, greaterThan(0.5));
      feed(tone(500, 40));
      expect(events, [VadEventType.speechStart]); // pause too short
      feed(tone(600, 40));
      expect(events, [VadEventType.speechStart, VadEventType.speechEnd]);
    });

    test('a short click is not speech', () {
      final vad = EnergyVad();
      final events = [
        ...vad.addPcm(tone(500, 40)),
        ...vad.addPcm(tone(60, 8000)),
        ...vad.addPcm(tone(500, 40)),
      ];
      expect(events, isEmpty);
    });

    test('a brief pause inside speech does not end it', () {
      final vad = EnergyVad();
      final events = [
        ...vad.addPcm(tone(300, 40)),
        ...vad.addPcm(tone(500, 6000)),
        ...vad.addPcm(tone(400, 40)),
        ...vad.addPcm(tone(500, 6000)),
      ];
      expect(events.map((e) => e.type), [VadEventType.speechStart]);
    });

    test('handles odd chunk sizes', () {
      final vad = EnergyVad();
      final all = Uint8List.fromList([
        ...tone(300, 40),
        ...tone(600, 6000),
        ...tone(1200, 40),
      ]);
      final events = <VadEventType>[];
      for (var i = 0; i < all.length; i += 1002) {
        final end = math.min(i + 1002, all.length);
        events.addAll(
          vad.addPcm(Uint8List.sublistView(all, i, end)).map((e) => e.type),
        );
      }
      expect(events, [VadEventType.speechStart, VadEventType.speechEnd]);
    });
  });

  group('PcmSpeechToText', () {
    test(
      'captures an utterance, transcribes it and releases the mic',
      () async {
        final mic = FakeMic();
        final tr = FakeTranscriber();
        final engine = PcmSpeechToText(mic: mic, transcriber: tr);
        final events = <SttEvent>[];
        final done = engine.listen().forEach(events.add);
        await pumpEventQueue();
        mic.controller
          ..add(tone(400, 40))
          ..add(tone(700, 6000))
          ..add(tone(1100, 40));
        await done;
        expect(events.last, isA<SttFinal>());
        expect((events.last as SttFinal).text, 'hello world');
        expect(events.whereType<SttLevel>(), isNotEmpty);
        expect(mic.cancelled, isTrue);
        // Speech plus pre-roll and the trailing silence, but not everything.
        expect(tr.received!.length, greaterThan(700 * 32));
      },
    );

    test('nobody speaking yields an empty final after the timeout', () async {
      final mic = FakeMic();
      final tr = FakeTranscriber();
      final engine = PcmSpeechToText(
        mic: mic,
        transcriber: tr,
        noSpeechTimeout: const Duration(milliseconds: 40),
      );
      final events = await engine.listen().toList();
      expect((events.last as SttFinal).text, '');
      expect(tr.received, isNull);
      expect(mic.cancelled, isTrue);
    });

    test('stop() finalises early with what was heard', () async {
      final mic = FakeMic();
      final tr = FakeTranscriber();
      final engine = PcmSpeechToText(mic: mic, transcriber: tr);
      final future = engine.listen().toList();
      await pumpEventQueue();
      mic.controller
        ..add(tone(300, 40))
        ..add(tone(600, 6000));
      await pumpEventQueue();
      await engine.stop();
      final events = await future;
      expect((events.last as SttFinal).text, 'hello world');
    });

    test('cancel() closes the stream without a final', () async {
      final mic = FakeMic();
      final engine = PcmSpeechToText(mic: mic, transcriber: FakeTranscriber());
      final future = engine.listen().toList();
      await pumpEventQueue();
      await engine.cancel();
      final events = await future;
      expect(events.whereType<SttFinal>(), isEmpty);
      expect(mic.cancelled, isTrue);
    });
  });

  group('resolveVoiceRoute', () {
    const none = HermesCapabilities(
      audioApi: false,
      realtimeVoice: false,
      chatStreaming: true,
      runStop: true,
      runSteer: true,
    );
    const voice = HermesCapabilities(
      audioApi: false,
      realtimeVoice: true,
      chatStreaming: true,
      runStop: true,
      runSteer: true,
    );

    test('automatic follows the capability flags', () {
      expect(
        resolveVoiceRoute(VoiceRoutePreference.automatic, none),
        ActiveVoiceRoute.onDevice,
      );
      expect(
        resolveVoiceRoute(VoiceRoutePreference.automatic, voice),
        ActiveVoiceRoute.hermesNative,
      );
      expect(
        resolveVoiceRoute(VoiceRoutePreference.automatic, null),
        ActiveVoiceRoute.onDevice,
      );
    });

    test('always on-device ignores the server', () {
      expect(
        resolveVoiceRoute(VoiceRoutePreference.onDevice, voice),
        ActiveVoiceRoute.onDevice,
      );
    });

    test('always Hermes falls back to text only', () {
      expect(
        resolveVoiceRoute(VoiceRoutePreference.hermes, none),
        ActiveVoiceRoute.textOnly,
      );
      expect(
        resolveVoiceRoute(VoiceRoutePreference.hermes, voice),
        ActiveVoiceRoute.hermesNative,
      );
    });

    test('capabilities parse from the server document', () {
      final caps = HermesCapabilities.fromJson({
        'features': {
          'audio_api': true,
          'realtime_voice': false,
          'session_chat_streaming': true,
          'run_stop': true,
        },
      });
      expect(caps.audioApi, isTrue);
      expect(caps.hasNativeVoice, isTrue);
      expect(caps.chatStreaming, isTrue);
      expect(caps.runSteer, isFalse);
    });
  });
}
