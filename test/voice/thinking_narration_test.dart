import 'dart:async';
import 'dart:math';

import 'package:fake_async/fake_async.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/chat/agent_activity.dart';
import 'package:hermes_voice_proxy/voice/speech_engines.dart';
import 'package:hermes_voice_proxy/voice/thinking_narrator.dart';
import 'package:hermes_voice_proxy/voice/voice_session.dart';

import 'voice_session_test.dart' show FakeStt, FakeTts;

void main() {
  group('ThinkingNarrator', () {
    late List<String> lines;
    late List<ThinkingView> views;
    late ThinkingNarrator n;

    ThinkingNarrator build() => ThinkingNarrator(
      onLine: lines.add,
      onView: views.add,
      random: Random(7),
    );

    setUp(() {
      lines = [];
      views = [];
      n = build();
    });

    test('a quick answer hears nothing', () {
      fakeAsync((async) {
        n.start();
        async.elapse(const Duration(seconds: 2));
        n.stop();
        async.elapse(const Duration(minutes: 2));
        expect(lines, isEmpty);
      });
    });

    test(
      'with no events: an opener, then varied holding lines, spaced out',
      () {
        fakeAsync((async) {
          n.start();
          final times = <int>[];
          var said = 0;
          for (var s = 0; s < 120; s++) {
            async.elapse(const Duration(seconds: 1));
            if (lines.length > said) {
              said = lines.length;
              times.add(s + 1);
              // Each line takes a second to say.
              async.elapse(const Duration(seconds: 1));
              s++;
              n.lineFinished();
            }
          }
          expect(times.first, 3); // after 2.5 s
          expect(lines.length, inInclusiveRange(4, 8));
          // No line twice in a row, and the gaps grow.
          for (var i = 1; i < lines.length; i++) {
            expect(lines[i], isNot(lines[i - 1]));
          }
          final gaps = [
            for (var i = 1; i < times.length; i++) times[i] - times[i - 1],
          ];
          expect(gaps.first, greaterThanOrEqualTo(12));
          expect(gaps.last, greaterThan(gaps.first));
        });
      },
    );

    test('no line is offered while one is still being spoken', () {
      fakeAsync((async) {
        n.start();
        async.elapse(const Duration(seconds: 3));
        expect(lines.length, 1);
        async.elapse(const Duration(minutes: 5)); // never finished
        expect(lines.length, 1);
      });
    });

    test('a tool start is named, from the real event', () {
      fakeAsync((async) {
        n.start();
        async.elapse(const Duration(seconds: 1));
        n.onActivity(const AgentToolStarted(tool: 'terminal', label: 'date'));
        expect(views.last.headline, 'Running a command');
        expect(views.last.steps.single.text, 'Running a command: date');
        async.elapse(const Duration(seconds: 2));
        expect(lines, ['Running a command.']);
      });
    });

    test('a burst of tools is not read out one by one', () {
      fakeAsync((async) {
        n.start();
        async.elapse(const Duration(seconds: 3));
        expect(lines.length, 1); // opener
        n.lineFinished();
        for (final t in ['web_search', 'read_file', 'terminal', 'web_search']) {
          n.onActivity(AgentToolStarted(tool: t));
          async.elapse(const Duration(milliseconds: 500));
          n.onActivity(AgentToolFinished(tool: t));
          async.elapse(const Duration(milliseconds: 500));
        }
        // 4 s in: the 7 s gap has not passed, so nothing more was said.
        expect(lines.length, 1);
        async.elapse(const Duration(seconds: 4));
        // Then only the most recent activity is mentioned.
        expect(lines.length, 2);
        expect(lines.last, 'Searching the web.');
        expect(views.last.steps.length, 4);
        expect(views.last.steps.every((s) => s.done), isTrue);
      });
    });

    test('the same tool again does not repeat its line', () {
      fakeAsync((async) {
        n.start();
        n.onActivity(const AgentToolStarted(tool: 'terminal'));
        async.elapse(const Duration(seconds: 3));
        expect(lines, ['Running a command.']);
        n.lineFinished();
        n.onActivity(const AgentToolStarted(tool: 'terminal'));
        async.elapse(const Duration(seconds: 8));
        expect(lines.length, 2);
        expect(lines.last, isNot('Running a command.'));
      });
    });

    test('stop is immediate and clears the screen', () {
      fakeAsync((async) {
        n.start();
        n.onActivity(const AgentToolStarted(tool: 'terminal'));
        n.stop();
        expect(views.last.isEmpty, isTrue);
        async.elapse(const Duration(minutes: 1));
        expect(lines, isEmpty);
        n.onActivity(const AgentToolStarted(tool: 'x'));
        expect(views.last.isEmpty, isTrue);
      });
    });

    test('speak:false updates the screen but says nothing', () {
      fakeAsync((async) {
        n.start(speak: false);
        n.onActivity(const AgentToolStarted(tool: 'web_search', label: 'x'));
        async.elapse(const Duration(minutes: 1));
        expect(lines, isEmpty);
        expect(views.last.headline, 'Searching the web');
      });
    });

    test('reasoning and status notes reach the screen only', () {
      fakeAsync((async) {
        n.start();
        n.onActivity(const AgentReasoning('The user wants the date. '));
        n.onActivity(const AgentReasoning('I should run a command.'));
        expect(views.last.reasoning, contains('I should run a command.'));
        n.onActivity(const AgentStatusNote('Waiting for the provider'));
        expect(views.last.headline, 'Waiting for the provider');
      });
    });

    test('describeTool gives speakable names', () {
      expect(describeTool('terminal'), 'Running a command');
      expect(describeTool('web_search'), 'Searching the web');
      expect(describeTool('browser_navigate'), 'Reading a web page');
      expect(describeTool('read_file'), 'Reading a file');
      expect(describeTool('delegate_task'), 'Handing part of it to a helper');
      expect(describeTool('home_assistant'), 'Using home assistant');
    });
  });

  group('VoiceSession narration', () {
    late FakeStt stt;
    late FakeTts tts;
    late StreamController<String> reply;
    late StreamController<AgentActivity> activity;
    late VoiceSession session;
    var narrate = true;

    void build() {
      stt = FakeStt();
      tts = FakeTts();
      activity = StreamController<AgentActivity>.broadcast(sync: true);
      session = VoiceSession(
        stt: stt,
        tts: tts,
        send: (_) {
          reply = StreamController<String>();
          return reply.stream;
        },
        cancelSend: () async {},
        options: () => VoiceSessionOptions(handsFree: true, narrate: narrate),
        activity: activity.stream,
      );
    }

    void ask(FakeAsync async) {
      session.start();
      async.flushMicrotasks();
      stt.hear('what is the date');
      async.flushMicrotasks();
      expect(session.state.phase, VoicePhase.thinking);
    }

    setUp(() => narrate = true);

    test('speaks a holding line while thinking, then the reply', () {
      fakeAsync((async) {
        build();
        ask(async);
        async.elapse(const Duration(seconds: 3));
        expect(tts.spoken.length, 1);
        expect(session.state.holdingLine, tts.spoken.single);
        expect(session.state.phase, VoicePhase.thinking);
        // The microphone is closed while holding lines play, so they cannot
        // be heard as the user's words.
        expect(stt.current, isNull);
        tts.finishSentence();
        async.flushMicrotasks();
        expect(session.state.holdingLine, '');

        reply.add('It is Thursday. ');
        reply.add('Anything else?');
        async.flushMicrotasks();
        expect(session.state.phase, VoicePhase.speaking);
        expect(tts.spoken.last, 'It is Thursday.');
        expect(session.state.thinking.isEmpty, isTrue);
        // No more holding lines once the answer has started.
        final count = tts.spoken.length;
        async.elapse(const Duration(seconds: 40));
        expect(tts.spoken.length, count);
      });
    });

    test('a holding line is cut off the moment the reply starts', () {
      fakeAsync((async) {
        build();
        ask(async);
        async.elapse(const Duration(seconds: 3));
        expect(tts.isSpeaking, isTrue); // mid holding line
        final stops = tts.stopCount;
        reply.add('Here you go. ');
        reply.add('Done.');
        async.flushMicrotasks();
        expect(tts.stopCount, stops + 1);
        expect(session.state.holdingLine, '');
        expect(tts.spoken.last, 'Here you go.');
        expect(session.state.phase, VoicePhase.speaking);
      });
    });

    test('tapping to interrupt silences the holding line at once', () {
      fakeAsync((async) {
        build();
        ask(async);
        async.elapse(const Duration(seconds: 3));
        expect(tts.isSpeaking, isTrue);
        session.talkPressed();
        async.flushMicrotasks();
        // (That the session then listens is covered in voice_session_test.)
        expect(tts.isSpeaking, isFalse);
        expect(session.state.holdingLine, '');
        final count = tts.spoken.length;
        async.elapse(const Duration(minutes: 1));
        expect(tts.spoken.length, count);
      });
    });

    test('real tool events show on screen and are spoken', () {
      fakeAsync((async) {
        build();
        ask(async);
        activity.add(const AgentToolStarted(tool: 'terminal', label: 'date'));
        expect(session.state.thinking.headline, 'Running a command');
        async.elapse(const Duration(seconds: 3));
        expect(tts.spoken, ['Running a command.']);
      });
    });

    test('switched off: silent, but the screen still shows activity', () {
      fakeAsync((async) {
        narrate = false;
        build();
        ask(async);
        activity.add(const AgentToolStarted(tool: 'web_search'));
        async.elapse(const Duration(minutes: 1));
        expect(tts.spoken, isEmpty);
        expect(session.state.thinking.headline, 'Searching the web');
      });
    });

    test('a failed turn stops the narration', () {
      fakeAsync((async) {
        build();
        ask(async);
        async.elapse(const Duration(seconds: 3));
        reply.addError(const SpeechEngineException('boom'));
        async.flushMicrotasks();
        expect(session.state.phase, VoicePhase.idle);
        expect(tts.isSpeaking, isFalse);
        final count = tts.spoken.length;
        async.elapse(const Duration(minutes: 1));
        expect(tts.spoken.length, count);
      });
    });
  });
}
