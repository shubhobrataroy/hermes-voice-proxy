// ignore_for_file: prefer_initializing_formals
/// Questions that test the waters ("can you hear me?", "is Hermes online?")
/// are answered on the phone, without a round trip to the agent.
///
/// [LocalAnswers.match] is synchronous and cheap, so an ordinary utterance
/// costs nothing; a match returns the work of producing the spoken answer.
library;

import 'dart:math';

import '../hermes/hermes_api.dart';
import '../hermes/hermes_models.dart';

/// Produces the sentence to speak.
typedef LocalAnswer = Future<String> Function();

/// Returns the local answer for an utterance, or null to send it to Hermes.
typedef LocalAnswerFor = LocalAnswer? Function(String text);

class LocalAnswers {
  LocalAnswers({
    required HermesApi? Function() api,
    this.healthTimeout = const Duration(seconds: 4),
    Random? random,
  }) : _api = api,
       _random = random ?? Random();

  final HermesApi? Function() _api;
  final Duration healthTimeout;
  final Random _random;

  /// Longer requests are real requests that merely mention these words.
  static const _maxWords = 9;

  static final _hearing = RegExp(
    r"\b(can|could|do|did) you (even )?hear (me|us)\b"
    r"|\bam i (audible|clear|loud enough|coming through|being heard)\b"
    r"|\bis (this|my|the) (mic|microphone|audio|sound) (on|working|ok|okay)\b"
    r"|\b(mic|microphone|audio|sound) check\b"
    r"|\bcan you hear\b"
    r"|^(testing|test)( (one|1))?( (two|2))?( (three|3))?$",
  );

  static final _hermesOnline = RegExp(
    r"\b(is|are) (hermes|the hermes server|the server|the agent|you) "
    r"(still )?(online|up|running|connected|reachable|available|alive|working)\b"
    r"|\b(hermes|server) (status|online|up|reachable)\b"
    r"|\b(are you|is hermes|is anyone) there\b"
    r"|\bcan you reach (hermes|the server)\b",
  );

  static String _normalise(String text) => text
      .toLowerCase()
      .replaceAll(RegExp(r"[^\p{L}\p{N}' ]", unicode: true), ' ')
      .replaceAll(RegExp(r'\s+'), ' ')
      .trim();

  /// The local answer for [text], or null when it is not one of the quick
  /// questions.
  LocalAnswer? match(String text) {
    final t = _normalise(text);
    if (t.isEmpty || t.split(' ').length > _maxWords) return null;
    if (_hermesOnline.hasMatch(t)) return _hermesStatus;
    if (_hearing.hasMatch(t)) return _hearYou;
    return null;
  }

  String _pick(List<String> options) =>
      options[_random.nextInt(options.length)];

  /// The question was heard and transcribed, so the microphone works.
  Future<String> _hearYou() async => _pick(const [
    "Yes, I can hear you loud and clear.",
    "I hear you just fine. Go ahead.",
    "Loud and clear! What can I do for you?",
  ]);

  Future<String> _hermesStatus() async {
    final api = _api();
    if (api == null) {
      return "Hmm, Hermes isn't set up yet. Add the server on the Connect "
          'screen and I can reach it.';
    }
    try {
      await api.health().timeout(healthTimeout);
      return _pick(const [
        "Yes, Hermes is online and ready.",
        "Good news, Hermes is up and responding.",
      ]);
    } on HermesUnauthorized {
      return 'Hermes is there, but it rejected the key. Check it on the '
          'Connect screen.';
    } catch (_) {
      return "I can't reach Hermes right now. Check that the server is "
          'running and that your network is up.';
    }
  }
}
