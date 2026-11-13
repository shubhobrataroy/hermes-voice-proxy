import 'dart:async';
import 'dart:math';

import 'package:fake_async/fake_async.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/chat/agent_activity.dart';
import 'package:hermes_voice_proxy/voice/companion/companion_model.dart';
import 'package:hermes_voice_proxy/voice/engines/language_routing_tts.dart';
import 'package:hermes_voice_proxy/voice/reply_voicer.dart';
import 'package:hermes_voice_proxy/voice/speech_engines.dart';
import 'package:hermes_voice_proxy/voice/spoken_text.dart';
import 'package:hermes_voice_proxy/voice/thinking_narrator.dart';
import 'package:hermes_voice_proxy/voice/voice_session.dart';

import 'voice_session_test.dart' show FakeStt, FakeTts, settle;

/// A voice with no language list that takes prefetch hints, like LFM3's.
class PrefetchTts extends FakeTts implements PrefetchingTextToSpeech {
  final List<String> prefetched = [];
  int stops = 0;

  @override
  void prefetch(String text) => prefetched.add(text);

  @override
  Future<void> stop() async {
    stops++;
  }
}

/// An on-device model whose answers the test scripts.
class FakeCompanion implements CompanionModel {
  FakeCompanion([this.respond]);

  Stream<String> Function(CompanionRequest request)? respond;
  final List<CompanionRequest> requests = [];
  bool ready = true;
  int cancels = 0;

  @override
  String get id => 'fake-lm';
  @override
  String get label => 'Fake LM';
  @override
  Future<bool> prepare() async => ready;

  @override
  Stream<String> generate(CompanionRequest request) {
    requests.add(request);
    return respond?.call(request) ?? const Stream.empty();
  }

  @override
  Future<void> cancel() async => cancels++;
  @override
  Future<void> dispose() async {}
}

/// A voice that says which languages it reads, and records what it was given.
class LangTts extends FakeTts implements VoiceLanguages {
  LangTts(this.languages);
  @override
  final Set<String> languages;
  final List<String?> locales = [];

  @override
  Future<void> speak(String text, {String? locale}) {
    locales.add(locale);
    final done = super.speak(text, locale: locale);
    finishSentence();
    return done;
  }
}

const _bangla = 'আজ ঢাকায় বৃষ্টি হবে। তাপমাত্রা তিরিশ ডিগ্রি।';

ReplyVoicer _voicer({
  CompanionModel? model,
  Set<String> languages = const {'en'},
  String? preferred,
  Duration tokenGap = const Duration(seconds: 20),
}) => ReplyVoicer(
  companion: () => model,
  profile: () => VoiceProfile(languages: languages, preferred: preferred),
  tokenGap: tokenGap,
);

void main() {
  group('detectLanguage', () {
    test('tells scripts apart', () {
      expect(detectLanguage(_bangla)?.code, 'bn');
      expect(detectLanguage('It will rain today.')?.code, 'en');
      expect(detectLanguage('今日は雨が降ります。')?.code, 'ja');
      expect(detectLanguage('今天会下雨。')?.code, 'zh');
      expect(detectLanguage('Сегодня будет дождь.')?.code, 'ru');
    });

    test('a quoted foreign word does not change the language', () {
      expect(detectLanguage('The Bangla word for water is পানি.')?.code, 'en');
    });

    test('a few Latin words inside Bangla stay Bangla', () {
      expect(detectLanguage('আমার Wi-Fi রাউটার কাজ করছে না।')?.code, 'bn');
    });

    test('Latin text takes the fallback language', () {
      expect(detectLanguage('Il pleut.', latinFallback: 'fr')?.code, 'fr');
    });

    test('numbers and punctuation have no language', () {
      expect(detectLanguage('42, 17.5!'), isNull);
    });
  });

  group('voiceCanRead', () {
    test('an English voice reads Latin scripts and nothing else', () {
      expect(voiceCanRead(spokenLanguage('en'), {'en'}), isTrue);
      expect(voiceCanRead(spokenLanguage('fr'), {'en'}), isTrue);
      expect(voiceCanRead(spokenLanguage('bn'), {'en'}), isFalse);
      expect(voiceCanRead(spokenLanguage('ja'), {'en'}), isFalse);
    });

    test('an unknown voice is assumed to read anything', () {
      expect(voiceCanRead(spokenLanguage('bn'), const {}), isTrue);
    });

    test('languages sharing a script cover each other', () {
      expect(voiceCanRead(spokenLanguage('ur'), {'ar'}), isTrue);
      expect(voiceCanRead(spokenLanguage('en'), {'bn'}), isFalse);
    });
  });

  group('SpokenScriptBuilder', () {
    test('a code block split across deltas becomes one mention', () {
      final b = SpokenScriptBuilder();
      final out = [
        ...b.add('Run this:\n``'),
        ...b.add('`bash\nrm -rf build && make all.\necho done.\n`'),
        ...b.add('``\nThen restart. And again:\n```\nmake\n```\nDone.'),
        ...b.flush(),
      ];
      expect(out, [
        'Run this:',
        'There is a code sample on the screen.',
        'Then restart.',
        'And again:',
        'Done.',
      ]);
    });

    test('a table becomes one mention', () {
      final b = SpokenScriptBuilder();
      final out = [
        ...b.add('Here are the totals.\n| a | b |\n|---|---|\n| 1 | 2 |\n'),
        ...b.add('That is all.'),
        ...b.flush(),
      ];
      expect(out, [
        'Here are the totals.',
        'There is a table on the screen.',
        'That is all.',
      ]);
    });

    test('inline code keeps its words', () {
      final b = SpokenScriptBuilder();
      expect(
        [...b.add('Use `flutter test` here.'), ...b.flush()],
        ['Use flutter test here.'],
      );
    });

    test('sentences the voice cannot read are held back and reported', () {
      final b = SpokenScriptBuilder(voiceLanguages: () => {'en'});
      final out = [...b.add('Here is the forecast. $_bangla'), ...b.flush()];
      expect(out, ['Here is the forecast.']);
      expect(b.unread?.code, 'bn');
      expect(b.notice(), contains('Part of the reply is in Bangla'));
    });

    test('nothing is reported when everything was read', () {
      final b = SpokenScriptBuilder(voiceLanguages: () => {'en'});
      b
        ..add('All good.')
        ..flush();
      expect(b.notice(), isNull);
    });
  });

  group('ReplyVoicer.script', () {
    test('without a model the reply is read as written', () async {
      final v = _voicer();
      expect(v.rewrites, isFalse);
      expect(
        await v.script(userText: 'hi', reply: 'Hello. **All** set.').toList(),
        ['Hello.', 'All set.'],
      );
    });

    test('without a model an unreadable reply is reported, not read', () async {
      final out = await _voicer()
          .script(userText: 'weather', reply: _bangla)
          .toList();
      expect(out, hasLength(1));
      expect(out.single, contains('The reply is in Bangla'));
      expect(out.single, contains('on the screen'));
    });

    test('a short plain reply also goes through the model, for tone', () async {
      final model = FakeCompanion(
        (_) => Stream.fromIterable(['Sure, ', "it's ten past four."]),
      );
      final logs = <String>[];
      final out = await ReplyVoicer(
        companion: () => model,
        log: logs.add,
      ).script(userText: 'time?', reply: 'It is ten past four.').toList();
      expect(out, ["Sure, it's ten past four."]);
      expect(model.requests, hasLength(1));
      expect(model.requests.single.system, contains('warm, caring friend'));
      expect(logs.single, contains("script: Sure, it's ten past four."));
    });

    test('a reply written for the screen is rewritten by the model', () async {
      final model = FakeCompanion(
        (_) => Stream.fromIterable([
          'The build ',
          'failed in the login test. ',
          'The fix is on the screen.',
        ]),
      );
      final out = await _voicer(model: model)
          .script(
            userText: 'why did the build fail?',
            reply:
                '## Result\n- `login_test.dart` failed\n\n```dart\nfix();\n```',
          )
          .toList();
      expect(out, [
        'The build failed in the login test.',
        'The fix is on the screen.',
      ]);
      final request = model.requests.single;
      expect(request.system, contains('Write the script in English.'));
      expect(request.system, contains('warm, caring friend'));
      expect(request.prompt, contains('why did the build fail?'));
      expect(request.prompt, contains('login_test.dart'));
    });

    test('an unreadable reply is translated into a language the voice '
        'speaks', () async {
      final model = FakeCompanion(
        (_) => Stream.value('It will rain in Dhaka today, around thirty.'),
      );
      final out = await _voicer(model: model)
          .script(userText: 'আজ আবহাওয়া কেমন?', reply: _bangla)
          .toList();
      expect(out, ['It will rain in Dhaka today, around thirty.']);
      final system = model.requests.single.system!;
      expect(system, contains('in English only'));
      expect(system, contains('translate'));
    });

    test('the spoken language is the target when the voice reads it', () async {
      final model = FakeCompanion((_) => Stream.value('Il pleut à Dhaka.'));
      await _voicer(
        model: model,
        languages: {'fr', 'en'},
        preferred: 'fr-FR',
      ).script(userText: 'météo', reply: _bangla).toList();
      expect(model.requests.single.system, contains('in French only'));
    });

    test('a script the voice cannot read is dropped for the notice', () async {
      // The model ignored the instruction and answered in Bangla again.
      final model = FakeCompanion((_) => Stream.value(_bangla));
      final out = await _voicer(model: model)
          .script(userText: 'weather', reply: _bangla)
          .toList();
      expect(out.single, contains('The reply is in Bangla'));
    });

    test('a failing model falls back to the reply as written', () async {
      final model = FakeCompanion(
        (_) => Stream.error(const CompanionException('out of memory')),
      );
      final out = await _voicer(model: model)
          .script(userText: 'list', reply: '- One.\n- Two.')
          .toList();
      expect(out, ['One.', 'Two.']);
    });

    test('a model that cannot load falls back too', () async {
      final model = FakeCompanion()..ready = false;
      final out = await _voicer(model: model)
          .script(userText: 'list', reply: '- One.\n- Two.')
          .toList();
      expect(out, ['One.', 'Two.']);
      expect(model.requests, isEmpty);
    });

    test('a model that goes quiet is abandoned', () {
      fakeAsync((async) {
        final model = FakeCompanion((_) => StreamController<String>().stream);
        final out = <String>[];
        var done = false;
        _voicer(model: model, tokenGap: const Duration(seconds: 5))
            .script(userText: 'list', reply: '- One.\n- Two.')
            .listen(out.add, onDone: () => done = true);
        async.flushMicrotasks();
        async.elapse(const Duration(seconds: 4));
        expect(out, isEmpty);
        async.elapse(const Duration(seconds: 2));
        async.flushMicrotasks();
        expect(out, ['One.', 'Two.']);
        expect(done, isTrue);
        expect(model.cancels, 1);
      });
    });

    test('a very long reply is shortened before the model sees it', () async {
      final model = FakeCompanion((_) => Stream.value('Short version.'));
      final long = List.filled(4000, 'word').join(' ');
      await ReplyVoicer(
        companion: () => model,
        maxReplyChars: 1000,
      ).script(userText: 'q', reply: 'START $long END').toList();
      final prompt = model.requests.single.prompt;
      expect(prompt.length, lessThan(2000));
      expect(prompt, contains('START'));
      expect(prompt, contains('END'));
    });
  });

  group('ReplyVoicer.progressLine', () {
    const context = ProgressContext(
      userText: 'Is the site up?',
      steps: ['Running a command: curl example.com'],
      elapsed: Duration(seconds: 9),
      previousLine: 'One moment.',
    );

    test('returns one tidy sentence from the model', () async {
      final model = FakeCompanion(
        (_) => Stream.fromIterable(['"I am checking ', 'the site now"\nextra']),
      );
      expect(
        await _voicer(model: model).progressLine(context),
        'I am checking the site now.',
      );
      final request = model.requests.single;
      expect(request.prompt, contains('Is the site up?'));
      expect(request.prompt, contains('curl example.com'));
      expect(request.prompt, contains('One moment.'));
    });

    test('is null without a model or without anything to report', () async {
      expect(await _voicer().progressLine(context), isNull);
      final model = FakeCompanion((_) => Stream.value('Working.'));
      expect(
        await _voicer(model: model)
            .progressLine(const ProgressContext(userText: 'hi')),
        isNull,
      );
      expect(model.requests, isEmpty);
    });

    test('a line the voice cannot read is dropped', () async {
      final model = FakeCompanion((_) => Stream.value('আমি দেখছি।'));
      expect(await _voicer(model: model).progressLine(context), isNull);
    });

    test('a slow model is cancelled', () {
      fakeAsync((async) {
        final model = FakeCompanion((_) => StreamController<String>().stream);
        String? line = 'unset';
        _voicer(model: model).progressLine(context).then((l) => line = l);
        async.elapse(const Duration(seconds: 7));
        expect(line, isNull);
        expect(model.cancels, 1);
      });
    });
  });

  group('ThinkingNarrator with a composer', () {
    test('the first line is stock, later ones are composed', () {
      fakeAsync((async) {
        final lines = <String>[];
        final asked = <NarrationSnapshot>[];
        final n = ThinkingNarrator(
          onLine: lines.add,
          onView: (_) {},
          random: Random(3),
          compose: (s) async {
            asked.add(s);
            return 'I am reading the server logs.';
          },
        );
        n.start();
        async.elapse(const Duration(seconds: 3));
        expect(lines, hasLength(1));
        expect(asked, isEmpty);
        n.lineFinished();

        n.onActivity(const AgentToolStarted(tool: 'terminal', label: 'tail'));
        async.elapse(const Duration(seconds: 8));
        expect(lines.last, 'I am reading the server logs.');
        expect(asked.single.steps, ['Running a command: tail']);
        expect(asked.single.previousLine, lines.first);
        n.stop();
      });
    });

    test('a slow composer gives way to the stock line', () {
      fakeAsync((async) {
        final lines = <String>[];
        final n = ThinkingNarrator(
          onLine: lines.add,
          onView: (_) {},
          random: Random(3),
          compose: (_) => Completer<String?>().future,
        );
        n.start();
        async.elapse(const Duration(seconds: 3));
        n.lineFinished();
        n.onActivity(const AgentToolStarted(tool: 'web_search'));
        async.elapse(const Duration(seconds: 8));
        expect(lines, hasLength(1));
        async.elapse(const Duration(seconds: 6));
        expect(lines.last, 'Searching the web.');
        n.stop();
      });
    });

    test('a composed line for a turn that ended is dropped', () {
      fakeAsync((async) {
        final lines = <String>[];
        final pending = Completer<String?>();
        final n = ThinkingNarrator(
          onLine: lines.add,
          onView: (_) {},
          random: Random(3),
          compose: (_) => pending.future,
        );
        n.start();
        async.elapse(const Duration(seconds: 3));
        n.lineFinished();
        n.onActivity(const AgentToolStarted(tool: 'web_search'));
        async.elapse(const Duration(seconds: 8));
        n.stop();
        pending.complete('Too late.');
        async.flushMicrotasks();
        expect(lines, hasLength(1));
      });
    });
  });

  group('VoiceSession with an on-device model', () {
    late FakeStt stt;
    late FakeTts tts;
    late FakeCompanion model;
    late StreamController<String> reply;
    late StreamController<String> script;
    late VoiceSession session;

    setUp(() {
      stt = FakeStt();
      tts = FakeTts();
      script = StreamController<String>();
      model = FakeCompanion((_) => script.stream);
      session = VoiceSession(
        stt: stt,
        tts: tts,
        send: (_) => (reply = StreamController<String>()).stream,
        cancelSend: () async {},
        options: () => const VoiceSessionOptions(handsFree: false),
        voicer: _voicer(model: model),
      );
    });

    tearDown(() => session.dispose());

    test(
      'nothing is said until Hermes has finished; then the script',
      () async {
        await session.talkPressed();
        stt.hear('Why did it fail?');
        await settle();

        reply.add('## Result\n- The login test failed. ');
        reply.add('See `auth.dart`.\n');
        await settle();
        expect(tts.spoken, isEmpty);
        expect(session.state.phase, VoicePhase.thinking);
        expect(model.requests, isEmpty);

        await reply.close();
        await settle();
        expect(model.requests, hasLength(1));
        expect(session.state.phase, VoicePhase.thinking);
        expect(session.state.thinking.headline, 'Putting it into words');

        script.add('The login test failed. ');
        await settle();
        expect(tts.spoken, ['The login test failed.']);
        expect(session.state.phase, VoicePhase.speaking);

        script.add('The details are on the screen.');
        await script.close();
        await settle();
        tts.finishSentence();
        await settle();
        expect(tts.spoken.last, 'The details are on the screen.');
        tts.finishSentence();
        await settle();
        expect(session.state.phase, VoicePhase.idle);
        // The screen still shows what Hermes wrote.
        expect(session.state.lastReplyText, contains('## Result'));
      },
    );

    test('interrupting while the script is written stops the model', () async {
      await session.talkPressed();
      stt.hear('Why did it fail?');
      await settle();
      reply.add('- One.\n- Two.');
      await reply.close();
      await settle();
      expect(model.requests, hasLength(1));

      await session.interrupt();
      await settle();
      expect(session.state.phase, VoicePhase.listening);
      expect(script.hasListener, isFalse);
      expect(model.cancels, greaterThan(0));

      script.add('Late sentence.');
      await settle();
      expect(tts.spoken, isEmpty);
    });
  });

  group('LanguageRoutingTextToSpeech', () {
    test('a sentence the chosen voice cannot read goes to the phone voice, '
        'in its own language', () async {
      final neural = LangTts({'en'});
      final phone = LangTts({'en', 'bn', 'hi'});
      final tts = LanguageRoutingTextToSpeech(primary: neural, fallback: phone);
      expect(tts.languages, {'en', 'bn', 'hi'});

      await tts.speak('It will rain.', locale: 'en-US');
      await tts.speak('আজ বৃষ্টি হবে।', locale: 'en-US');
      expect(neural.spoken, ['It will rain.']);
      expect(neural.locales, ['en-US']);
      expect(phone.spoken, ['আজ বৃষ্টি হবে।']);
      expect(phone.locales, ['bn']);
    });

    test('with one voice the sentence language still wins', () async {
      final phone = LangTts({'en', 'bn'});
      final tts = LanguageRoutingTextToSpeech(primary: phone, fallback: phone);
      await tts.speak('আজ বৃষ্টি হবে।', locale: 'en-US');
      await tts.speak('Bonjour.', locale: null);
      expect(phone.locales, ['bn', null]);
    });

    test('a voice that does not say what it reads gets everything', () async {
      final plain = FakeTts();
      final tts = LanguageRoutingTextToSpeech(
        primary: plain,
        fallback: LangTts({'bn'}),
      );
      expect(tts.languages, isEmpty);
      unawaited(tts.speak('আজ বৃষ্টি হবে।'));
      expect(plain.spoken, ['আজ বৃষ্টি হবে।']);
    });

    test(
      'prefetch and stop reach a voice that prefetches and stops mid-sentence '
      '(the shape of the LFM3 voice)',
      () async {
        final voice = PrefetchTts();
        final tts = LanguageRoutingTextToSpeech(
          primary: voice,
          fallback: LangTts({'en', 'bn'}),
        );
        tts.prefetch('Next sentence.');
        await tts.stop();
        expect(voice.prefetched, ['Next sentence.']);
        expect(voice.stops, 1);
      },
    );
  });
}
