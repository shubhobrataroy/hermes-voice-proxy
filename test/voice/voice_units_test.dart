import 'dart:async';
import 'dart:math' as math;
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/hermes/hermes_models.dart';
import 'package:hermes_voice_proxy/settings/app_settings.dart';
import 'package:hermes_voice_proxy/voice/audio/mic_source.dart';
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
  int calls = 0;
  Object? failure;

  /// Returned in order; [fallback] once exhausted.
  final List<String> results = [];
  String fallback = 'hello world';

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
    calls++;
    if (failure != null) throw failure!;
    return results.isEmpty ? fallback : results.removeAt(0);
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

  group('PcmSpeechToText', () {
    const quiet = 40.0;
    const loud = 6000.0;

    test('captures a turn, transcribes it and releases the mic', () async {
      final mic = FakeMic();
      final tr = FakeTranscriber();
      final engine = PcmSpeechToText(mic: mic, transcriber: tr);
      final events = <SttEvent>[];
      final done = engine.listen().forEach(events.add);
      await pumpEventQueue();
      mic.controller
        ..add(tone(400, quiet))
        ..add(tone(700, loud))
        ..add(tone(1600, quiet));
      await done;
      expect((events.last as SttFinal).text, 'hello world');
      expect(events.whereType<SttFinal>().length, 1);
      expect(events.whereType<SttLevel>(), isNotEmpty);
      expect(mic.cancelled, isTrue);
      // Speech plus pre-roll and the trailing silence, but not everything.
      expect(tr.received!.length, greaterThan(700 * 32));
    });

    test('a natural pause does not cut the speaker off', () async {
      final mic = FakeMic();
      final tr = FakeTranscriber()..results.addAll(['book a table', 'for two']);
      final engine = PcmSpeechToText(mic: mic, transcriber: tr);
      final events = <SttEvent>[];
      final done = engine.listen().forEach(events.add);
      await pumpEventQueue();
      mic.controller
        ..add(tone(300, quiet))
        ..add(tone(600, loud))
        // Long enough to close the phrase, too short to end the turn.
        ..add(tone(1000, quiet));
      await pumpEventQueue();
      expect(events.whereType<SttFinal>(), isEmpty);
      expect(events.whereType<SttPartial>().last.text, 'book a table');
      mic.controller
        ..add(tone(600, loud))
        ..add(tone(1600, quiet));
      await done;
      expect(tr.calls, 2);
      expect((events.last as SttFinal).text, 'book a table for two');
      expect(events.whereType<SttFinal>().length, 1);
    });

    test('a click or knock never becomes a turn', () async {
      final mic = FakeMic();
      final tr = FakeTranscriber();
      final engine = PcmSpeechToText(mic: mic, transcriber: tr);
      final events = <SttEvent>[];
      final done = engine.listen().forEach(events.add);
      await pumpEventQueue();
      mic.controller
        ..add(tone(500, quiet))
        ..add(tone(100, loud)) // blip
        ..add(tone(3000, quiet))
        ..add(tone(120, loud)) // another
        ..add(tone(3000, quiet));
      await pumpEventQueue();
      expect(tr.calls, 0);
      expect(events.whereType<SttFinal>(), isEmpty);
      expect(mic.cancelled, isFalse);
      // The microphone is still open, and real speech still works.
      mic.controller
        ..add(tone(700, loud))
        ..add(tone(1600, quiet));
      await done;
      expect((events.last as SttFinal).text, 'hello world');
    });

    test('a noise the model hears no words in is not a turn', () async {
      final mic = FakeMic();
      final tr = FakeTranscriber()
        ..results.addAll(['[BLANK_AUDIO]', '(coughing)', 'what time is it']);
      final engine = PcmSpeechToText(mic: mic, transcriber: tr);
      final events = <SttEvent>[];
      final done = engine.listen().forEach(events.add);
      await pumpEventQueue();
      mic.controller
        ..add(tone(400, loud)) // a cough: loud and long enough to transcribe
        ..add(tone(2500, quiet));
      await pumpEventQueue();
      mic.controller
        ..add(tone(400, loud))
        ..add(tone(2500, quiet));
      await pumpEventQueue();
      expect(tr.calls, 2);
      expect(events.whereType<SttFinal>(), isEmpty);
      expect(events.whereType<SttPartial>(), isEmpty);
      mic.controller
        ..add(tone(800, loud))
        ..add(tone(1600, quiet));
      await done;
      expect((events.last as SttFinal).text, 'what time is it');
    });

    test('steady background hum does not hold the turn open', () async {
      final mic = FakeMic();
      final tr = FakeTranscriber()..fallback = '[noise]';
      final engine = PcmSpeechToText(
        mic: mic,
        transcriber: tr,
        turn: const TurnConfig(noSpeechTimeout: Duration(minutes: 5)),
      );
      final events = <SttEvent>[];
      final done = engine.listen().forEach(events.add);
      await pumpEventQueue();
      const hum = 900.0; // Louder than the fixed threshold.
      for (var i = 0; i < 60; i++) {
        mic.controller.add(tone(1000, hum));
      }
      await pumpEventQueue();
      expect(events.whereType<SttFinal>(), isEmpty);
      tr.fallback = 'hello world';
      mic.controller
        ..add(tone(800, loud))
        ..add(tone(1600, hum));
      await done;
      expect((events.last as SttFinal).text, 'hello world');
    });

    test('nobody speaking yields an empty final after the timeout', () async {
      final mic = FakeMic();
      final tr = FakeTranscriber();
      final engine = PcmSpeechToText(
        mic: mic,
        transcriber: tr,
        turn: const TurnConfig(noSpeechTimeout: Duration(seconds: 1)),
      );
      final future = engine.listen().toList();
      await pumpEventQueue();
      mic.controller.add(tone(1200, quiet));
      final events = await future;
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
        ..add(tone(300, quiet))
        ..add(tone(600, loud));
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

    test('a transcriber failure is reported as a stream error', () async {
      final mic = FakeMic();
      final tr = FakeTranscriber()..failure = StateError('boom');
      final engine = PcmSpeechToText(mic: mic, transcriber: tr);
      final future = engine.listen().toList();
      await pumpEventQueue();
      mic.controller
        ..add(tone(700, loud))
        ..add(tone(900, quiet));
      await expectLater(future, throwsA(isA<SpeechEngineException>()));
      expect(mic.cancelled, isTrue);
    });

    test('cleanTranscript drops annotations and wordless output', () {
      expect(cleanTranscript(' [BLANK_AUDIO] '), '');
      expect(cleanTranscript('(door closes)'), '');
      expect(cleanTranscript('...'), '');
      expect(cleanTranscript('Hello [laughs]  there.'), 'Hello there.');
      expect(cleanTranscript('আজ আবহাওয়া কেমন'), 'আজ আবহাওয়া কেমন');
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
