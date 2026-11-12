import 'dart:math';

import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/hermes/hermes_models.dart';
import 'package:hermes_voice_proxy/voice/local_answers.dart';
import 'package:hermes_voice_proxy/voice/voice_session.dart';

import '../support/fakes_connection.dart';
import 'voice_session_test.dart' show FakeStt, FakeTts, settle;

FakeHermesApi api({HermesException? error}) => FakeHermesApi(
  HermesEndpoint(baseUrl: Uri.parse('http://x')),
  healthError: error,
);

void main() {
  LocalAnswers answers(FakeHermesApi? a) =>
      LocalAnswers(api: () => a, random: Random(1));

  test('hearing checks are answered without Hermes', () async {
    final l = answers(api());
    for (final q in [
      'Can you hear me?',
      'am I audible',
      'Is the mic working',
      'testing one two three',
      'Do you hear me, Hermes?',
    ]) {
      final a = l.match(q);
      expect(a, isNotNull, reason: q);
      expect(await a!(), matches(RegExp('hear|Loud')), reason: q);
    }
  });

  test('server status questions check health', () async {
    expect(
      await answers(api()).match('Is Hermes online?')!(),
      anyOf(contains('online'), contains('up')),
    );
    expect(
      await answers(api(error: const HermesUnreachable()))
          .match('is the server up')!(),
      contains("can't reach"),
    );
    expect(
      await answers(null).match('are you connected')!(),
      contains("isn't set up"),
    );
    expect(
      await answers(api(error: const HermesUnauthorized()))
          .match('is hermes online')!(),
      contains('key'),
    );
  });

  test('real requests that mention the words go to Hermes', () {
    final l = answers(api());
    expect(
      l.match(
        'Can you hear the difference between these two '
        'songs and tell me which is louder',
      ),
      isNull,
    );
    expect(
      l.match('Write a script that checks whether the server is up'),
      isNull,
    );
    expect(l.match('what is the weather'), isNull);
    expect(l.match(''), isNull);
  });

  test('session speaks the local answer and never calls Hermes', () async {
    final stt = FakeStt();
    final tts = FakeTts();
    final sent = <String>[];
    final session = VoiceSession(
      stt: stt,
      tts: tts,
      send: (t) {
        sent.add(t);
        return const Stream.empty();
      },
      cancelSend: () async {},
      options: () => const VoiceSessionOptions(handsFree: false),
      localAnswer: answers(api()).match,
    );
    await session.talkPressed();
    stt.hear('can you hear me');
    await settle();
    expect(sent, isEmpty);
    expect(tts.spoken, hasLength(1));
    expect(session.state.lastReplyText, tts.spoken.single);
    tts.finishSentence();
    await settle();
    expect(session.state.phase, VoicePhase.idle);
    await session.dispose();
  });
}
