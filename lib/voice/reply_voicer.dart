/// Decides what is actually said for a Hermes reply.
///
/// Hermes writes for a screen: Markdown, code, links, long lists, and in
/// whatever language the conversation is in. A voice needs short plain
/// sentences in a language it can pronounce. This file closes that gap:
///
/// * [SpokenScriptBuilder] turns reply text into speakable sentences without
///   a model: code and tables become a one-line mention, markup is stripped,
///   and sentences the voice cannot pronounce are held back and reported.
/// * [ReplyVoicer] uses the on-device [CompanionModel], when there is one, to
///   write a proper spoken script once Hermes has finished (and to translate
///   it when the voice cannot read the reply's language), and to word the
///   short updates spoken while Hermes is still working.
///
/// Pure Dart, so it is unit-tested with a fake model.
library;

import 'dart:async';

import 'companion/companion_model.dart';
import 'sentence_splitter.dart';
import 'spoken_text.dart';

/// What the voice in use can do, read when it is needed.
class VoiceProfile {
  const VoiceProfile({this.languages = const {}, this.preferred});

  /// Two-letter codes the voice can pronounce. Empty means unknown, which is
  /// treated as "anything".
  final Set<String> languages;

  /// The user's spoken language (BCP-47), or null for auto.
  final String? preferred;
}

/// Replaces things that only make sense on a screen (fenced code, tables)
/// with a one-line mention, as text streams in.
class _ScreenOnlyFilter {
  static const codeNotice = 'There is a code sample on the screen.';
  static const tableNotice = 'There is a table on the screen.';

  bool _inFence = false;
  bool _lineStart = true;
  bool _inTableRow = false;
  int _ticks = 0;
  bool _saidCode = false;
  bool _saidTable = false;

  String process(String delta) {
    final out = StringBuffer();
    for (final rune in delta.runes) {
      final c = String.fromCharCode(rune);
      if (c == '`') {
        _ticks++;
        continue;
      }
      if (_ticks > 0) _resolveTicks(out);
      if (_inFence) continue;
      if (_inTableRow) {
        if (c == '\n') {
          _inTableRow = false;
          _lineStart = true;
          out.write('\n');
        }
        continue;
      }
      if (_lineStart && c == '|') {
        _inTableRow = true;
        if (!_saidTable) {
          _saidTable = true;
          out.write('$tableNotice\n');
        }
        continue;
      }
      if (c == '\n') {
        _lineStart = true;
      } else if (c != ' ' && c != '\t') {
        _lineStart = false;
      }
      out.write(c);
    }
    return out.toString();
  }

  /// The reply ended; backticks still held back are settled.
  String flush() {
    final out = StringBuffer();
    if (_ticks > 0) _resolveTicks(out);
    return out.toString();
  }

  void _resolveTicks(StringBuffer out) {
    final fence = _ticks >= 3;
    _ticks = 0;
    if (!fence) return; // Inline code: the marks go, the words stay.
    _inFence = !_inFence;
    if (_inFence && !_saidCode) {
      _saidCode = true;
      out.write('\n$codeNotice\n');
    } else if (!_inFence) {
      out.write('\n');
      _lineStart = true;
    }
  }
}

/// Builds the sentences to speak from reply text that arrives in pieces.
class SpokenScriptBuilder {
  SpokenScriptBuilder({
    Set<String> Function()? voiceLanguages,
    this.latinFallback = 'en',
  }) : _voiceLanguages = voiceLanguages ?? (() => const {});

  final Set<String> Function() _voiceLanguages;

  /// What Latin-script text is assumed to be (see [detectLanguage]).
  final String latinFallback;

  final _filter = _ScreenOnlyFilter();
  final _splitter = SentenceSplitter();

  /// The language of the first sentence that was held back because the
  /// voice cannot read it, or null when everything was speakable.
  SpokenLanguage? unread;

  /// How many sentences were let through.
  int spoken = 0;

  List<String> add(String delta) =>
      _check(_splitter.add(_filter.process(delta)));

  List<String> flush() =>
      _check([..._splitter.add(_filter.flush()), ..._splitter.flush()]);

  /// One sentence telling the user that something was not read out, or null
  /// when everything was. Null too when the voice could not read the notice.
  String? notice() {
    final language = unread;
    if (language == null) return null;
    if (!voiceCanRead(spokenLanguage('en'), _voiceLanguages())) return null;
    return spoken == 0
        ? 'The reply is in ${language.name}, which this voice cannot read. '
              'It is on the screen.'
        : 'Part of the reply is in ${language.name}, which this voice cannot '
              'read. It is on the screen.';
  }

  List<String> _check(List<String> sentences) {
    if (sentences.isEmpty) return sentences;
    final voice = _voiceLanguages();
    final out = <String>[];
    for (final sentence in sentences) {
      final language = detectLanguage(sentence, latinFallback: latinFallback);
      if (language != null && !voiceCanRead(language, voice)) {
        unread ??= language;
        continue;
      }
      spoken++;
      out.add(sentence);
    }
    return out;
  }
}

/// What the agent has been doing, for wording a progress update.
class ProgressContext {
  const ProgressContext({
    required this.userText,
    this.steps = const [],
    this.reasoning = '',
    this.elapsed = Duration.zero,
    this.previousLine = '',
  });

  final String userText;

  /// Tool steps so far, oldest first.
  final List<String> steps;

  /// The tail of the agent's reasoning, when the server streams it.
  final String reasoning;
  final Duration elapsed;

  /// The last update spoken, so the next one says something new.
  final String previousLine;

  bool get hasDetail => steps.isNotEmpty || reasoning.trim().isNotEmpty;
}

class ReplyVoicer {
  ReplyVoicer({
    CompanionModel? Function()? companion,
    VoiceProfile Function()? profile,
    this.tokenGap = const Duration(seconds: 20),
    this.updateTimeout = const Duration(seconds: 6),
    this.maxReplyChars = 6000,
    void Function(String message)? log,
  }) : _log = log ?? ((_) {}),
       _companion = companion ?? (() => null),
       _profile = profile ?? (() => const VoiceProfile());

  final CompanionModel? Function() _companion;

  /// Diagnostics: what happened to each reply (rewritten, read as written
  /// and why). Wired to the debug log in the app.
  final void Function(String message) _log;
  final VoiceProfile Function() _profile;

  /// Longest wait for the model's next piece of script before giving up and
  /// reading the reply as written. Covers a cold model load too.
  final Duration tokenGap;

  /// Longest wait for a progress update; a late one is worthless.
  final Duration updateTimeout;

  /// Replies longer than this are shortened before the model sees them, to
  /// stay inside its context window.
  final int maxReplyChars;

  /// True when replies are held until Hermes has finished and then rewritten
  /// for the ear. False: they are spoken sentence by sentence as they arrive.
  bool get rewrites => _companion() != null;

  /// Loads the model ahead of the first use. Never throws.
  void warmUp() {
    final model = _companion();
    if (model != null) unawaited(model.prepare().then((_) {}, onError: (_) {}));
  }

  /// A builder for speaking a reply as it is written.
  SpokenScriptBuilder newScript() {
    final profile = _profile();
    return SpokenScriptBuilder(
      voiceLanguages: () => _profile().languages,
      latinFallback: _latinFallback(profile),
    );
  }

  /// The sentences to speak for a finished [reply], in order.
  ///
  /// Never fails: when the model is missing, slow or wrong, the reply is
  /// read as written, and what cannot be read is reported in one sentence.
  Stream<String> script({required String userText, required String reply}) {
    late final StreamController<String> out;
    StreamSubscription<String>? writing;
    var cancelled = false;

    void asWritten() {
      if (cancelled) return;
      final builder = newScript();
      [...builder.add(reply), ...builder.flush()].forEach(out.add);
      final notice = builder.notice();
      if (notice != null) out.add(notice);
      unawaited(out.close());
    }

    Future<void> run() async {
      final profile = _profile();
      final replyLanguage = detectLanguage(
        reply,
        latinFallback: _latinFallback(profile),
      );
      final readable =
          replyLanguage == null ||
          voiceCanRead(replyLanguage, profile.languages);
      final model = _companion();
      // With a model every reply goes through it, short plain ones too:
      // besides tidying for the ear it gives the reply a human tone.
      if (model == null) {
        _log('voicer: no companion model, reply read as written');
        return asWritten();
      }
      bool ready;
      try {
        ready = await model.prepare().timeout(tokenGap, onTimeout: () => false);
      } catch (_) {
        ready = false;
      }
      if (cancelled) return;
      if (!ready) {
        _log('voicer: ${model.id} did not load, reply read as written');
        return asWritten();
      }
      final written = StringBuffer();

      final builder = newScript();
      var any = false;
      void emit(List<String> sentences) {
        if (sentences.isEmpty) return;
        any = true;
        sentences.forEach(out.add);
      }

      // The reply is read as written when the model fails, unless part of
      // its script has been spoken already: saying it twice would be worse.
      void finish({required bool failed}) {
        // Cancelled by hand (not cancelOnError) so nothing here waits on the
        // model's stream to wind down.
        final sub = writing;
        writing = null;
        if (sub != null) unawaited(sub.cancel());
        if (cancelled) return;
        if (failed) {
          _log(
            'voicer: ${model.id} failed after "${written.toString().trim()}"'
            '${any ? '' : ', reply read as written'}',
          );
          unawaited(model.cancel().then((_) {}, onError: (_) {}));
        } else {
          _log('voicer: ${model.id} script: ${written.toString().trim()}');
          emit(builder.flush());
        }
        any ? unawaited(out.close()) : asWritten();
      }

      writing = model
          .generate(
            _scriptRequest(
              userText: userText,
              reply: reply,
              target: readable
                  ? (replyLanguage ?? spokenLanguage('en'))
                  : _targetLanguage(profile),
              translate: !readable,
            ),
          )
          .timeout(tokenGap)
          .listen(
            (delta) {
              written.write(delta);
              emit(builder.add(delta));
            },
            onError: (Object _) => finish(failed: true),
            onDone: () => finish(failed: false),
          );
    }

    out = StreamController<String>(
      onListen: () => unawaited(run()),
      onCancel: () {
        cancelled = true;
        final sub = writing;
        writing = null;
        return sub?.cancel();
      },
    );
    return out.stream;
  }

  /// One short sentence about what Hermes is doing right now, or null when
  /// there is no model, nothing specific to say, or it took too long.
  Future<String?> progressLine(ProgressContext context) {
    final model = _companion();
    if (model == null || !context.hasDetail) return Future.value();
    final profile = _profile();
    final preferred = languageCodeOf(profile.preferred);
    final target =
        preferred != null &&
            voiceCanRead(spokenLanguage(preferred), profile.languages)
        ? spokenLanguage(preferred)
        : _targetLanguage(profile);

    final done = Completer<String?>();
    final text = StringBuffer();
    StreamSubscription<String>? sub;
    Timer? timer;
    void finish(String? value) {
      timer?.cancel();
      final running = sub;
      sub = null;
      if (running != null) unawaited(running.cancel());
      if (!done.isCompleted) done.complete(value);
    }

    timer = Timer(updateTimeout, () {
      unawaited(model.cancel().then((_) {}, onError: (_) {}));
      finish(null);
    });
    unawaited(() async {
      try {
        if (!await model.prepare() || done.isCompleted) return finish(null);
        sub = model
            .generate(_progressRequest(context, target))
            .listen(
              text.write,
              onError: (Object _) => finish(null),
              onDone: () => finish(_tidyLine(text.toString(), profile)),
            );
      } catch (_) {
        finish(null);
      }
    }());
    return done.future;
  }

  /// Stops whatever the model is generating.
  Future<void> cancel() async {
    try {
      await _companion()?.cancel();
    } catch (_) {
      // Best effort.
    }
  }

  // ---------------------------------------------------------------- prompts

  CompanionRequest _scriptRequest({
    required String userText,
    required String reply,
    required SpokenLanguage target,
    required bool translate,
  }) {
    final system = StringBuffer()
      ..writeln(
        'You turn an assistant\'s written reply into a script that a '
        'text-to-speech voice will read aloud to the user.',
      )
      ..writeln('Rules:')
      ..writeln(
        translate
            ? '- Write the script in ${target.name} only. The reply is in '
                  'another language: translate it. The voice cannot '
                  'pronounce any other language.'
            : '- Write the script in ${target.name}.',
      )
      ..writeln(
        '- Speak like a warm, caring friend, not a report. Feel the moment '
        'and let it show: glad for good news ("Oh nice, ..."), gentle and '
        'sorry for bad news or a failure ("Ah, sorry, ..."), relieved when '
        'something got fixed, curious or encouraging when it fits. Open '
        'with a short natural reaction such as "Okay!", "Sure,", "Hmm,", '
        '"Good news," or "Oh no," when it suits, and use contractions.',
      )
      ..writeln(
        '- Lead with the answer. Keep every fact, number, name and decision '
        'the user needs. Drop greetings, repetition and filler.',
      )
      ..writeln(
        '- Plain spoken sentences only: no Markdown, lists, headings, emoji, '
        'code, commands, file paths or web addresses.',
      )
      ..writeln(
        '- Do not read code, tables or long lists aloud. Say in a few words '
        'what they are for and that they are on the screen.',
      )
      ..writeln(
        '- Write numbers, units, symbols and abbreviations the way a person '
        'would say them.',
      )
      ..writeln(
        '- Be brief: five sentences at most, unless the user asked for '
        'steps or detail.',
      )
      ..writeln(
        '- Add no facts that are not in the reply and change none. A short '
        'reaction or a kind word is welcome; inventing details is not.',
      )
      ..write('- Output the script and nothing else.');
    return CompanionRequest(
      system: system.toString(),
      prompt:
          'The user said:\n${_clip(userText, 600)}\n\n'
          'The assistant\'s written reply:\n${_clip(reply, maxReplyChars)}\n\n'
          'Spoken script:',
      maxTokens: 384,
      temperature: 0.6,
    );
  }

  CompanionRequest _progressRequest(
    ProgressContext context,
    SpokenLanguage target,
  ) {
    final prompt = StringBuffer()
      ..writeln('The user asked:\n${_clip(context.userText, 400)}')
      ..writeln();
    if (context.steps.isNotEmpty) {
      prompt.writeln('What the assistant has done so far, oldest first:');
      for (final step in context.steps) {
        prompt.writeln('- ${_clip(step, 120)}');
      }
      prompt.writeln();
    }
    if (context.reasoning.trim().isNotEmpty) {
      prompt
        ..writeln('The assistant\'s latest notes to itself:')
        ..writeln(_clip(context.reasoning.trim(), 300))
        ..writeln();
    }
    prompt.writeln('Working for ${context.elapsed.inSeconds} seconds.');
    if (context.previousLine.isNotEmpty) {
      prompt.writeln(
        'The last update said: ${context.previousLine} '
        'Say something different.',
      );
    }
    prompt.write('Update:');
    return CompanionRequest(
      system:
          'You are the voice of an assistant that is still working on the '
          'user\'s request. Tell the user what it is doing right now, in one '
          'short spoken sentence of at most fourteen words, in '
          '${target.name}. First person, present tense, everyday words. '
          'Relate it to what the user asked for. No file paths, commands, '
          'code or quotation marks. Do not answer the request, do not guess '
          'the result, and do not promise a time. Output the sentence and '
          'nothing else.',
      prompt: prompt.toString(),
      maxTokens: 40,
      temperature: 0.6,
    );
  }

  // ---------------------------------------------------------------- helpers

  /// The model's update, reduced to one clean sentence, or null when it is
  /// unusable.
  String? _tidyLine(String raw, VoiceProfile profile) {
    final firstLine = raw
        .trim()
        .split('\n')
        .firstWhere((l) => l.trim().isNotEmpty, orElse: () => '');
    var line = speakable(firstLine.replaceAll(RegExp('["“”«»]'), ''));
    line = line.replaceFirst(
      RegExp(r'^(update|status)\s*:\s*', caseSensitive: false),
      '',
    );
    if (line.isEmpty || line.length > 160) return null;
    final language = detectLanguage(
      line,
      latinFallback: _latinFallback(profile),
    );
    if (language != null && !voiceCanRead(language, profile.languages)) {
      return null;
    }
    return RegExp(r'[.!?…।。！？]$').hasMatch(line) ? line : '$line.';
  }

  static String _latinFallback(VoiceProfile profile) {
    final code = languageCodeOf(profile.preferred);
    return code != null && isLatinLanguage(code) ? code : 'en';
  }

  /// The language to speak in when the voice cannot read the reply's own.
  static SpokenLanguage _targetLanguage(VoiceProfile profile) {
    final preferred = languageCodeOf(profile.preferred);
    if (preferred != null &&
        voiceCanRead(spokenLanguage(preferred), profile.languages)) {
      return spokenLanguage(preferred);
    }
    if (profile.languages.isEmpty || profile.languages.contains('en')) {
      return spokenLanguage('en');
    }
    return spokenLanguage(profile.languages.first);
  }

  /// Keeps the start and the end of a long text; conclusions are usually at
  /// one of the two.
  static String _clip(String text, int max) {
    final t = text.trim();
    if (t.length <= max) return t;
    final head = (max * 3) ~/ 4;
    final tail = max - head;
    return '${t.substring(0, head)}\n[…]\n${t.substring(t.length - tail)}';
  }
}
