import 'dart:async';

import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/voice/speech_engines.dart';
import 'package:hermes_voice_proxy/voice/voice_session.dart';

class FakeStt implements SpeechToText {
  StreamController<SttEvent>? current;
  int listenCount = 0;
  int stopCount = 0;
  int cancelCount = 0;
  bool available = true;
  String? lastLocale;

  @override
  String get id => 'fake';
  @override
  String get label => 'Fake STT';

  @override
  Future<bool> prepare() async => available;

  @override
  Stream<SttEvent> listen({String? locale}) {
    listenCount++;
    lastLocale = locale;
    final c = StreamController<SttEvent>();
    current = c;
    return c.stream;
  }

  /// Simulates the user saying [text] and pausing.
  void hear(String text) {
    final c = current!;
    current = null;
    c.add(SttFinal(text));
    c.close();
  }

  @override
  Future<void> stop() async {
    stopCount++;
    if (current != null) hear('stopped early');
  }

  @override
  Future<void> cancel() async {
    cancelCount++;
    final c = current;
    current = null;
    if (c != null && !c.isClosed) unawaited(c.close());
  }

  @override
  Future<void> dispose() async {}
}

class FakeTts implements TextToSpeech {
  final List<String> spoken = [];
  Completer<void>? _inFlight;
  int stopCount = 0;
  Object? failWith;

  @override
  String get id => 'fake';
  @override
  String get label => 'Fake TTS';
  @override
  Future<bool> prepare() async => true;

  bool get isSpeaking => _inFlight != null;

  @override
  Future<void> speak(String text, {String? locale}) {
    if (failWith != null) return Future.error(failWith!);
    spoken.add(text);
    final c = Completer<void>();
    _inFlight = c;
    return c.future;
  }

  /// Simulates the current sentence finishing playback.
  void finishSentence() {
    final c = _inFlight;
    _inFlight = null;
    c?.complete();
  }

  @override
  Future<void> stop() async {
    stopCount++;
    finishSentence();
  }

  @override
  Future<void> dispose() async {}
}

Future<void> settle() => pumpEventQueue();

void main() {
  late FakeStt stt;
  late FakeTts tts;
  late StreamController<String> reply;
  late List<String> sent;
  late int cancelSendCount;
  late bool handsFree;
  late VoiceSession session;
  late List<VoicePhase> phases;

  setUp(() {
    stt = FakeStt();
    tts = FakeTts();
    sent = [];
    cancelSendCount = 0;
    handsFree = true;
    session = VoiceSession(
      stt: stt,
      tts: tts,
      send: (text) {
        sent.add(text);
        reply = StreamController<String>();
        return reply.stream;
      },
      cancelSend: () async => cancelSendCount++,
      options: () => VoiceSessionOptions(handsFree: handsFree, locale: 'en-US'),
      describeError: (e) => 'ERR: $e',
    );
    phases = [];
    session.states.listen((s) {
      if (phases.isEmpty || phases.last != s.phase) phases.add(s.phase);
    });
  });

  tearDown(() => session.dispose());

  test('starts idle', () {
    expect(session.state.phase, VoicePhase.idle);
    expect(session.state.active, isFalse);
  });

  test(
    'full turn: listening -> thinking -> speaking -> listening (hands-free)',
    () async {
      await session.talkPressed();
      expect(session.state.phase, VoicePhase.listening);
      expect(stt.lastLocale, 'en-US');

      stt.current!.add(const SttLevel(0.5));
      stt.current!.add(const SttPartial('what is'));
      await settle();
      expect(session.state.level, 0.5);
      expect(session.state.partialTranscript, 'what is');

      stt.hear('What is open?');
      await settle();
      expect(session.state.phase, VoicePhase.thinking);
      expect(sent, ['What is open?']);
      expect(session.state.lastUserText, 'What is open?');
      expect(session.state.partialTranscript, '');

      // A partial sentence does not start speech yet.
      reply.add('Two items are');
      await settle();
      expect(session.state.phase, VoicePhase.thinking);
      expect(tts.spoken, isEmpty);

      reply.add(' open. The first is the');
      await settle();
      expect(session.state.phase, VoicePhase.speaking);
      expect(tts.spoken, ['Two items are open.']);

      reply.add(' changelog.');
      await reply.close();
      await settle();
      // Still on the first sentence; second is queued.
      expect(tts.spoken, ['Two items are open.']);

      tts.finishSentence();
      await settle();
      expect(tts.spoken, [
        'Two items are open.',
        'The first is the changelog.',
      ]);
      expect(session.state.phase, VoicePhase.speaking);

      tts.finishSentence();
      await settle();
      expect(session.state.phase, VoicePhase.listening);
      expect(stt.listenCount, 2);
      expect(
        session.state.lastReplyText,
        'Two items are open. The first is the changelog.',
      );
      expect(phases, [
        VoicePhase.listening,
        VoicePhase.thinking,
        VoicePhase.speaking,
        VoicePhase.listening,
      ]);
    },
  );

  test(
    'reply delivered as one big chunk is spoken sentence by sentence',
    () async {
      await session.talkPressed();
      stt.hear('hi');
      await settle();
      reply.add('First sentence. Second sentence! Third one?');
      await reply.close();
      await settle();
      expect(tts.spoken, ['First sentence.']);
      tts.finishSentence();
      await settle();
      tts.finishSentence();
      await settle();
      expect(tts.spoken, ['First sentence.', 'Second sentence!', 'Third one?']);
      expect(session.state.phase, VoicePhase.speaking);
      tts.finishSentence();
      await settle();
      expect(session.state.phase, VoicePhase.listening);
    },
  );

  test('speech pauses while the stream is slow, then resumes', () async {
    await session.talkPressed();
    stt.hear('hi');
    await settle();
    reply.add('One. ');
    await settle();
    tts.finishSentence();
    await settle();
    // Queue drained but the reply is not finished: stay in speaking.
    expect(session.state.phase, VoicePhase.speaking);
    expect(tts.isSpeaking, isFalse);
    reply.add('Two.');
    await reply.close();
    await settle();
    expect(tts.spoken, ['One.', 'Two.']);
    tts.finishSentence();
    await settle();
    expect(session.state.phase, VoicePhase.listening);
  });

  test('without hands-free the turn ends idle', () async {
    handsFree = false;
    await session.talkPressed();
    stt.hear('hi');
    await settle();
    reply.add('Done.');
    await reply.close();
    await settle();
    tts.finishSentence();
    await settle();
    expect(session.state.phase, VoicePhase.idle);
    expect(stt.listenCount, 1);
  });

  test('talk button while listening finishes the utterance', () async {
    await session.talkPressed();
    await session.talkPressed();
    await settle();
    expect(stt.stopCount, 1);
    expect(session.state.phase, VoicePhase.thinking);
    expect(sent, ['stopped early']);
  });

  test('interrupt while thinking cancels the request and listens', () async {
    await session.talkPressed();
    stt.hear('long question');
    await settle();
    expect(session.state.phase, VoicePhase.thinking);

    await session.talkPressed();
    await settle();
    expect(cancelSendCount, 1);
    expect(reply.hasListener, isFalse);
    expect(session.state.phase, VoicePhase.listening);
    expect(stt.listenCount, 2);
  });

  test(
    'interrupt while speaking stops speech, drops the queue and listens',
    () async {
      await session.talkPressed();
      stt.hear('hi');
      await settle();
      reply.add('One. Two. Three. ');
      await settle();
      expect(session.state.phase, VoicePhase.speaking);
      expect(tts.spoken, ['One.']);

      await session.talkPressed();
      await settle();
      expect(tts.stopCount, greaterThanOrEqualTo(1));
      expect(cancelSendCount, 1);
      expect(session.state.phase, VoicePhase.listening);
      // Nothing else from the interrupted reply is spoken.
      expect(tts.spoken, ['One.']);

      // The old reply stream is dead: late deltas are ignored.
      expect(reply.hasListener, isFalse);
    },
  );

  test('a new turn after an interrupt works normally', () async {
    await session.talkPressed();
    stt.hear('first');
    await settle();
    await session.interrupt();
    stt.hear('second');
    await settle();
    expect(sent, ['first', 'second']);
    reply.add('Answer.');
    await reply.close();
    await settle();
    expect(tts.spoken, ['Answer.']);
  });

  test(
    'silence re-opens the mic a bounded number of times, then idles',
    () async {
      await session.talkPressed();
      stt.hear('');
      await settle();
      expect(session.state.phase, VoicePhase.listening);
      stt.hear('  ');
      await settle();
      expect(session.state.phase, VoicePhase.listening);
      stt.hear('');
      await settle();
      expect(session.state.phase, VoicePhase.idle);
      expect(stt.listenCount, 3);
      expect(sent, isEmpty);
    },
  );

  test('silence without hands-free goes idle immediately', () async {
    handsFree = false;
    await session.talkPressed();
    stt.hear('');
    await settle();
    expect(session.state.phase, VoicePhase.idle);
  });

  test('Hermes error ends idle with a message and stops speech', () async {
    await session.talkPressed();
    stt.hear('hi');
    await settle();
    reply.add('Partial sentence. ');
    await settle();
    reply.addError(StateError('boom'));
    await settle();
    expect(session.state.phase, VoicePhase.idle);
    expect(session.state.error, contains('boom'));
    expect(tts.stopCount, greaterThanOrEqualTo(1));
    // Error is cleared by the next turn.
    await session.talkPressed();
    expect(session.state.error, isNull);
  });

  test('speech recognition error ends idle with a message', () async {
    await session.talkPressed();
    stt.current!.addError(const SpeechEngineException('mic denied'));
    await settle();
    expect(session.state.phase, VoicePhase.idle);
    expect(session.state.error, contains('mic denied'));
  });

  test('unavailable recogniser reports an error', () async {
    stt.available = false;
    await session.talkPressed();
    await settle();
    expect(session.state.phase, VoicePhase.idle);
    expect(session.state.error, isNotNull);
    expect(stt.listenCount, 0);
  });

  test('text-to-speech failure cancels the turn', () async {
    tts.failWith = const SpeechEngineException('no voice');
    await session.talkPressed();
    stt.hear('hi');
    await settle();
    reply.add('Hello there. ');
    await settle();
    expect(session.state.phase, VoicePhase.idle);
    expect(session.state.error, contains('no voice'));
    expect(cancelSendCount, 1);
  });

  test('empty reply goes back to listening', () async {
    await session.talkPressed();
    stt.hear('hi');
    await settle();
    await reply.close();
    await settle();
    expect(tts.spoken, isEmpty);
    expect(session.state.phase, VoicePhase.listening);
  });

  test('markdown is not read aloud', () async {
    await session.talkPressed();
    stt.hear('hi');
    await settle();
    reply.add('**Done.** See `main.dart`.');
    await reply.close();
    await settle();
    expect(tts.spoken.first, 'Done.');
  });

  test(
    'mute while listening stops the mic; reply does not reopen it',
    () async {
      await session.talkPressed();
      await session.setMuted(true);
      expect(session.state.phase, VoicePhase.idle);
      expect(session.state.muted, isTrue);
      expect(stt.cancelCount, greaterThanOrEqualTo(1));

      // Talk button un-mutes and listens.
      await session.talkPressed();
      expect(session.state.muted, isFalse);
      expect(session.state.phase, VoicePhase.listening);

      stt.hear('hi');
      await settle();
      await session.setMuted(true);
      expect(session.state.phase, VoicePhase.thinking);
      reply.add('Ok.');
      await reply.close();
      await settle();
      tts.finishSentence();
      await settle();
      expect(session.state.phase, VoicePhase.idle);
    },
  );

  test('end() stops everything from any phase', () async {
    await session.talkPressed();
    stt.hear('hi');
    await settle();
    reply.add('Talking now. More. ');
    await settle();
    await session.end();
    expect(session.state.phase, VoicePhase.idle);
    expect(cancelSendCount, 1);
    expect(tts.isSpeaking, isFalse);
    await settle();
    expect(session.state.phase, VoicePhase.idle);
    expect(tts.spoken, ['Talking now.']);
  });

  test('speakOnce speaks and returns to idle', () async {
    final done = session.speakOnce('Hello. World.');
    await settle();
    expect(session.state.phase, VoicePhase.speaking);
    tts.finishSentence();
    await settle();
    tts.finishSentence();
    await done;
    expect(tts.spoken, ['Hello.', 'World.']);
    expect(session.state.phase, VoicePhase.idle);
  });

  test('stale recogniser results after end() are ignored', () async {
    await session.talkPressed();
    final old = stt.current!;
    await session.end();
    if (!old.isClosed) {
      old.add(const SttFinal('ghost'));
    }
    await settle();
    expect(sent, isEmpty);
    expect(session.state.phase, VoicePhase.idle);
  });
}
