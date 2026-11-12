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

  // Dart's `\b` only knows ASCII word characters, so the Bengali and Hindi
  // patterns match on whole phrases instead.
  static final _hearing = {
    _Lang.en: RegExp(
      r"\b(can|could|do|did) you (even )?hear (me|us)\b"
      r"|\bam i (audible|clear|loud enough|coming through|being heard)\b"
      r"|\bis (this|my|the) (mic|microphone|audio|sound) (on|working|ok|okay)\b"
      r"|\b(mic|microphone|audio|sound) check\b"
      r"|\bcan you hear\b"
      r"|^(testing|test)( (one|1))?( (two|2))?( (three|3))?$",
    ),
    // "আমার কথা শোনা যাচ্ছে?", "শুনতে পাচ্ছ?", "আওয়াজ আসছে?", "মাইক চলছে?"
    _Lang.bn: _re(
      r"শুনতে পা(চ্ছ|চ্ছো|চ্ছেন|চ্ছিস|চ্ছে)"
      r"|শোনা যা(চ্ছে|য়)"
      r"|(আওয়াজ|গলা|শব্দ) (কি )?(আসছে|যাচ্ছে|পৌঁছাচ্ছে)"
      r"|মাইক (কি )?(কাজ করছে|চলছে|ঠিক আছে)"
      r"|^(টেস্টিং|টেস্ট|হ্যালো)( (টেস্টিং|ওয়ান|টু|থ্রি|এক|দুই|তিন))*$",
    ),
    // "क्या आप मुझे सुन पा रहे हैं?", "मेरी आवाज़ आ रही है?"
    _Lang.hi: _re(
      r"सुन (पा )?(रहे|रही|रहा)"
      r"|सुनाई (दे|पड़) (रहा|रही|रहे)"
      r"|आवा(ज़|ज) (आ|जा|पहुँच|पहुंच) (रही|रहा)"
      r"|माइक (काम कर रहा|चल रहा|ठीक)"
      r"|^(टेस्टिंग|टेस्ट|हैलो)( (टेस्टिंग|वन|टू|थ्री|एक|दो|तीन))*$",
    ),
  };

  static final _hermesOnline = {
    _Lang.en: RegExp(
      r"\b(is|are) (hermes|the hermes server|the server|the agent|you) "
      r"(still )?(online|up|running|connected|reachable|available|alive|working)\b"
      r"|\b(hermes|server) (status|online|up|reachable)\b"
      r"|\b(are you|is hermes|is anyone) there\b"
      r"|\bcan you reach (hermes|the server)\b",
    ),
    // "হার্মিস অনলাইন আছে?", "সার্ভার চালু?", "হার্মিসের সাথে কানেক্টেড?"
    _Lang.bn: _re(
      r"(হার্মিস|হারমিস|হার্মেস|হারমেস|সার্ভার)\S* (কি )?"
      r"(অনলাইন|চালু|চলছে|কাজ করছে|আছে|কানেক্টেড|সংযুক্ত)"
      r"|(অনলাইন|কানেক্টেড|সংযুক্ত) (আছ|আছো|আছেন|আছে)"
      r"|(হার্মিস|হারমিস|হার্মেস|সার্ভার)\S* (সাথে|সঙ্গে) (কানেক্ট|যোগাযোগ|সংযোগ)",
    ),
    // "हर्मीस ऑनलाइन है?", "सर्वर चल रहा है?"
    _Lang.hi: _re(
      r"(हर्मीस|हर्मिस|हर्मेस|सर्वर) (क्या )?"
      r"(ऑनलाइन|चालू|चल रहा|काम कर रहा|कनेक्टेड|उपलब्ध)"
      r"|(ऑनलाइन|कनेक्टेड) (हो|हैं|है)"
      r"|(हर्मीस|हर्मिस|हर्मेस|सर्वर) से (कनेक्ट|जुड़)",
    ),
  };

  /// Recognisers write য় or ज़ either as one character or as a letter plus
  /// a nukta; patterns and text are both brought to the two-character form.
  static String _decompose(String text) => text
      .replaceAll('\u09DC', '\u09A1\u09BC')
      .replaceAll('\u09DD', '\u09A2\u09BC')
      .replaceAll('\u09DF', '\u09AF\u09BC')
      .replaceAll('\u0958', '\u0915\u093C')
      .replaceAll('\u0959', '\u0916\u093C')
      .replaceAll('\u095A', '\u0917\u093C')
      .replaceAll('\u095B', '\u091C\u093C')
      .replaceAll('\u095C', '\u0921\u093C')
      .replaceAll('\u095D', '\u0922\u093C')
      .replaceAll('\u095E', '\u092B\u093C');

  static RegExp _re(String pattern) => RegExp(_decompose(pattern));

  static _Lang _langOf(String text) {
    if (RegExp(r'[ঀ-৿]').hasMatch(text)) return _Lang.bn;
    if (RegExp(r'[ऀ-ॿ]').hasMatch(text)) return _Lang.hi;
    return _Lang.en;
  }

  // Keeps marks (\p{M}): Bengali and Hindi vowel signs are marks, and
  // dropping them breaks every word.
  static String _normalise(String text) =>
      _decompose(text)
          .toLowerCase()
          .replaceAll(RegExp(r"[^\p{L}\p{M}\p{N}' ]", unicode: true), ' ')
          .replaceAll(RegExp(r'\s+'), ' ')
          .trim();

  /// The local answer for [text], or null when it is not one of the quick
  /// questions. The answer is in the language of the question.
  LocalAnswer? match(String text) {
    final t = _normalise(text);
    if (t.isEmpty || t.split(' ').length > _maxWords) return null;
    final lang = _langOf(t);
    if (_hermesOnline[lang]!.hasMatch(t)) return () => _hermesStatus(lang);
    if (_hearing[lang]!.hasMatch(t)) return () => _hearYou(lang);
    return null;
  }

  String _pick(List<String> options) =>
      options[_random.nextInt(options.length)];

  /// The question was heard and transcribed, so the microphone works; and
  /// if the user hears this answer, the speaker works too.
  Future<String> _hearYou(_Lang lang) async => _pick(switch (lang) {
    _Lang.en => const [
      'Yes, I can hear you loud and clear.',
      'I hear you just fine. Go ahead.',
      'Loud and clear! What can I do for you?',
    ],
    _Lang.bn => const [
      'হ্যাঁ, আমি তোমার কথা একদম পরিষ্কার শুনতে পাচ্ছি।',
      'হ্যাঁ, সব ঠিকঠাক শোনা যাচ্ছে। বলো, কী করতে পারি?',
    ],
    _Lang.hi => const [
      'हाँ, मैं आपको बिल्कुल साफ़ सुन पा रहा हूँ।',
      'हाँ, आवाज़ एकदम ठीक आ रही है। बताइए, क्या करूँ?',
    ],
  });

  Future<String> _hermesStatus(_Lang lang) async {
    final api = _api();
    if (api == null) return _say(lang, _Status.notSetUp);
    try {
      await api.health().timeout(healthTimeout);
      return _say(lang, _Status.online);
    } on HermesUnauthorized {
      return _say(lang, _Status.badKey);
    } catch (_) {
      return _say(lang, _Status.unreachable);
    }
  }

  String _say(_Lang lang, _Status status) => switch ((lang, status)) {
    (_Lang.en, _Status.online) => _pick(const [
      'Yes, Hermes is online and ready.',
      'Good news, Hermes is up and responding.',
    ]),
    (_Lang.en, _Status.notSetUp) =>
      "Hmm, Hermes isn't set up yet. Add the server on the Connect screen "
          'and I can reach it.',
    (_Lang.en, _Status.badKey) =>
      'Hermes is there, but it rejected the key. Check it on the Connect '
          'screen.',
    (_Lang.en, _Status.unreachable) =>
      "I can't reach Hermes right now. Check that the server is running "
          'and that your network is up.',
    (_Lang.bn, _Status.online) => _pick(const [
      'হ্যাঁ, হার্মিস অনলাইনে আছে, সব ঠিকঠাক।',
      'ভালো খবর, হার্মিস চালু আছে আর সাড়া দিচ্ছে।',
    ]),
    (_Lang.bn, _Status.notSetUp) =>
      'হুম, হার্মিস এখনও সেট আপ করা হয়নি। কানেক্ট স্ক্রিনে সার্ভারটা যোগ করো।',
    (_Lang.bn, _Status.badKey) => 'হার্মিস চালু আছে, কিন্তু কী-টা মেনে নিচ্ছে না। কানেক্ট স্ক্রিনে একবার দেখে নাও।',
    (_Lang.bn, _Status.unreachable) => 'দুঃখিত, এই মুহূর্তে হার্মিসের সাথে যোগাযোগ করতে পারছি না। সার্ভার আর নেটওয়ার্কটা একবার দেখে নাও।',
    (_Lang.hi, _Status.online) => _pick(const [
      'हाँ, हर्मीस ऑनलाइन है और तैयार है।',
      'अच्छी ख़बर, हर्मीस चालू है और जवाब दे रहा है।',
    ]),
    (_Lang.hi, _Status.notSetUp) =>
      'हम्म, हर्मीस अभी सेट अप नहीं है। कनेक्ट स्क्रीन पर सर्वर जोड़िए।',
    (_Lang.hi, _Status.badKey) => 'हर्मीस चालू है, पर उसने की को स्वीकार नहीं किया। कनेक्ट स्क्रीन पर देख लीजिए।',
    (_Lang.hi, _Status.unreachable) => 'माफ़ कीजिए, अभी हर्मीस से संपर्क नहीं हो पा रहा। सर्वर और नेटवर्क एक बार देख लीजिए।',
  };
}

enum _Lang { en, bn, hi }

enum _Status { online, notSetUp, badKey, unreachable }
