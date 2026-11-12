// Ported one-to-one from the Transcription SDK's AudioTest.kt, so the Dart
// segmenter is held to the same behaviour as the Kotlin original.
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/voice/audio/phrase_segmenter.dart';

Int16List _tone(int amplitude) => Int16List.fromList(
  List.generate(320, (i) => i.isEven ? amplitude : -amplitude),
);

void main() {
  final speech = _tone(4000);
  final silence = Int16List(320);

  test('silence produces no phrase', () {
    final s = PhraseSegmenter();
    for (var i = 0; i < 1000; i++) {
      expect(s.accept(silence), isNull);
    }
    expect(s.flush(), isNull);
  });

  test('ends after 700 ms of silence, keeping 200 ms of preroll', () {
    final s = PhraseSegmenter();
    for (var i = 0; i < 10; i++) {
      expect(s.accept(silence), isNull);
    }
    for (var i = 0; i < 20; i++) {
      expect(s.accept(speech), isNull);
    }
    for (var i = 0; i < 34; i++) {
      expect(s.accept(silence), isNull);
    }
    expect(s.accept(silence)!.length, (10 + 20 + 35) * 320);
    expect(s.flush(), isNull);
  });

  test('a short pause keeps one phrase', () {
    final s = PhraseSegmenter();
    for (var i = 0; i < 10; i++) {
      s.accept(speech);
    }
    for (var i = 0; i < 20; i++) {
      expect(s.accept(silence), isNull);
    }
    for (var i = 0; i < 10; i++) {
      expect(s.accept(speech), isNull);
    }
    expect(s.flush()!.length, 40 * 320);
  });

  test('continuous speech splits without losing samples', () {
    final s = PhraseSegmenter();
    final out = <int>[];
    for (var i = 0; i < 850; i++) {
      final p = s.accept(speech);
      if (p != null) out.add(p.length);
    }
    final last = s.flush();
    if (last != null) out.add(last.length);
    expect(out, [128000, 128000, 16000]);
  });

  test('flush emits the final speech only once', () {
    final s = PhraseSegmenter();
    for (var i = 0; i < 10; i++) {
      s.accept(speech);
    }
    expect(s.flush()!.length, 3200);
    expect(s.flush(), isNull);
  });

  test('speaking tracks the open phrase and resumes on the next voice', () {
    final s = PhraseSegmenter();
    for (var i = 0; i < 10; i++) {
      s.accept(silence);
    }
    expect(s.speaking, isFalse);
    for (var i = 0; i < 10; i++) {
      s.accept(speech);
    }
    expect(s.speaking, isTrue);
    var phrases = 0;
    for (var i = 0; i < 35; i++) {
      if (s.accept(silence) != null) phrases++;
    }
    expect(phrases, 1);
    expect(s.speaking, isFalse);
    for (var i = 0; i < 500; i++) {
      expect(s.accept(silence), isNull);
    }
    for (var i = 0; i < 10; i++) {
      s.accept(speech);
    }
    expect(s.speaking, isTrue);
    expect(s.flush(), isNotNull);
  });

  test('steady background noise stops counting as speech', () {
    final noise = _tone(600); // Above the fixed threshold.
    final s = PhraseSegmenter();
    for (var i = 0; i < 2500; i++) {
      s.accept(noise); // 50 s of hum adapts the noise floor.
    }
    s.flush();
    for (var i = 0; i < 500; i++) {
      expect(s.accept(noise), isNull);
    }
    expect(s.speaking, isFalse);
    for (var i = 0; i < 20; i++) {
      s.accept(speech);
    }
    expect(s.speaking, isTrue);
    Int16List? phrase;
    for (var i = 0; i < 35; i++) {
      phrase = s.accept(noise) ?? phrase;
    }
    expect(phrase, isNotNull);
  });

  test('a click shorter than the minimum speech is dropped', () {
    final s = PhraseSegmenter(minSpeechSamples: 16000 * 200 ~/ 1000);
    for (var i = 0; i < 5; i++) {
      s.accept(speech); // 100 ms blip.
    }
    Int16List? phrase;
    for (var i = 0; i < 40; i++) {
      phrase = s.accept(silence) ?? phrase;
    }
    expect(phrase, isNull);
    expect(s.speaking, isFalse);
  });

  test('wav contains little-endian PCM and correct lengths', () {
    final result = wav(Int16List.fromList([32767, -32768]));
    expect(result.length, 48);
    expect(String.fromCharCodes(result.sublist(0, 4)), 'RIFF');
    expect(String.fromCharCodes(result.sublist(8, 12)), 'WAVE');
    expect(result.sublist(40, 44), [4, 0, 0, 0]);
    expect(result.sublist(44, 48), [255, 127, 0, 128]);
  });

  test('framer re-chunks odd-sized byte chunks into 20 ms frames', () {
    final framer = PcmFramer();
    final bytes = Uint8List(320 * 2 * 3 + 6);
    final frames = <Int16List>[
      ...framer.add(Uint8List.sublistView(bytes, 0, 101)),
      ...framer.add(Uint8List.sublistView(bytes, 101, 1500)),
      ...framer.add(Uint8List.sublistView(bytes, 1500)),
    ];
    expect(frames.length, 3);
    expect(frames.every((f) => f.length == 320), isTrue);
  });
}
