/// Keeps the user company while Hermes works on a reply.
///
/// Pure logic: it is told when a turn starts, what the agent is doing and
/// when the answer begins, and it decides what short line (if any) should be
/// spoken, and what the screen should show. It never speaks itself.
///
/// Rules:
/// * Nothing is said for the first [NarrationConfig.firstLineAfter]; quick
///   answers stay quiet.
/// * Real events win: when the agent starts a tool, the next line names what
///   it is doing ("Searching the web."), but lines are at least
///   [NarrationConfig.minGap] apart, so a burst of tool calls is not read out
///   one by one.
/// * When nothing has been said for a while, a varied holding line is used,
///   with the gap growing so a long wait is not a stream of chatter.
/// * [stop] ends it at once (the answer started, or the user took over).
library;

import 'dart:async';
import 'dart:math';

import 'package:clock/clock.dart';

import '../chat/agent_activity.dart';

class NarrationConfig {
  const NarrationConfig({
    this.firstLineAfter = const Duration(milliseconds: 2500),
    this.minGap = const Duration(seconds: 7),
    this.holdingGap = const Duration(seconds: 12),
    this.holdingGapGrowth = const Duration(seconds: 4),
    this.maxHoldingGap = const Duration(seconds: 30),
    this.composeTimeout = const Duration(seconds: 6),
  });

  /// Quiet time before the first line.
  final Duration firstLineAfter;

  /// Minimum time between the end of one line and the start of the next.
  final Duration minGap;

  /// Quiet time before the first timed holding line after any line.
  final Duration holdingGap;

  /// Added to the holding gap after every holding line.
  final Duration holdingGapGrowth;
  final Duration maxHoldingGap;

  /// Longest wait for a composed update before the stock line is used.
  final Duration composeTimeout;
}

/// Words an update from what the agent is doing (the on-device model).
/// Returns null when it has nothing better than the stock line.
typedef LineComposer = Future<String?> Function(NarrationSnapshot snapshot);

/// What the narrator knows when it asks for a composed update.
class NarrationSnapshot {
  const NarrationSnapshot({
    required this.steps,
    required this.reasoning,
    required this.elapsed,
    required this.previousLine,
  });

  /// Every tool step of this turn, oldest first.
  final List<String> steps;
  final String reasoning;
  final Duration elapsed;
  final String previousLine;
}

/// One step shown on the Voice screen.
class ActivityStep {
  const ActivityStep({required this.text, this.done = false});
  final String text;
  final bool done;
}

/// What the screen shows while thinking.
class ThinkingView {
  const ThinkingView({
    this.headline = '',
    this.steps = const [],
    this.reasoning = '',
  });

  /// The current activity in a few words, e.g. "Running a command".
  final String headline;

  /// Recent tool steps, oldest first (at most a handful).
  final List<ActivityStep> steps;

  /// The tail of the model's reasoning, when the server streams it.
  final String reasoning;

  bool get isEmpty => headline.isEmpty && steps.isEmpty && reasoning.isEmpty;
}

class ThinkingNarrator {
  ThinkingNarrator({
    required this.onLine,
    required this.onView,
    this.config = const NarrationConfig(),
    this.compose,
    Random? random,
  }) : _random = random ?? Random();

  /// When set, updates after the first are worded by this from the agent's
  /// real activity. The stock line is used when it returns null, fails or is
  /// slow.
  final LineComposer? compose;

  /// Called with a line that should be spoken now.
  final void Function(String line) onLine;

  /// Called whenever the on-screen activity changes.
  final void Function(ThinkingView view) onView;
  final NarrationConfig config;
  final Random _random;

  static const _openers = [
    'One moment.',
    'Let me look into that.',
    'Give me a second.',
    'On it.',
    'Let me check.',
  ];

  static const _holding = [
    'Still working on it.',
    'This is taking a little while.',
    'Still here, still working.',
    'Bear with me.',
    'Almost there, I hope.',
    'Still on it.',
    'Hang tight.',
    'I am still working on that.',
  ];

  bool _active = false;
  bool _speakLines = true;
  bool _speaking = false;
  Timer? _timer;
  Duration _holdingGap = Duration.zero;
  String? _pendingToolLine;
  String _lastLine = '';
  String _lastSpokenToolLine = '';
  bool _saidAnything = false;
  final List<ActivityStep> _steps = [];
  final List<String> _allSteps = [];
  DateTime _startedAt = DateTime.fromMillisecondsSinceEpoch(0);

  /// Bumped by [start], [finishing] and [stop]; a composed line for an older
  /// turn is dropped.
  int _turn = 0;
  bool _finishing = false;
  String _headline = '';
  String _reasoning = '';

  bool get active => _active;

  /// A turn was sent. [speak] false keeps the screen updated but says nothing.
  void start({bool speak = true}) {
    stop();
    _active = true;
    _speakLines = speak;
    _speaking = false;
    _saidAnything = false;
    _pendingToolLine = null;
    _lastSpokenToolLine = '';
    _holdingGap = config.holdingGap;
    _steps.clear();
    _allSteps.clear();
    _startedAt = clock.now();
    _turn++;
    _finishing = false;
    _headline = 'Thinking';
    _reasoning = '';
    _emitView();
    _schedule(config.firstLineAfter);
  }

  /// The agent reported something.
  void onActivity(AgentActivity activity) {
    if (!_active) return;
    switch (activity) {
      case AgentToolStarted(:final tool, :final label):
        final phrase = describeTool(tool);
        _headline = phrase;
        final detail = (label ?? '').trim();
        final step = detail.isEmpty || detail == tool
            ? phrase
            : '$phrase: ${_shorten(detail, 60)}';
        _steps.add(ActivityStep(text: step));
        _allSteps.add(step);
        while (_allSteps.length > 12) {
          _allSteps.removeAt(0);
        }
        while (_steps.length > 4) {
          _steps.removeAt(0);
        }
        _pendingToolLine = '$phrase.';
        _emitView();
        // Speak about it as soon as the gap rule allows.
        if (_saidAnything && !_speaking) _schedule(_untilGapOver());
      case AgentToolFinished():
        for (var i = _steps.length - 1; i >= 0; i--) {
          if (!_steps[i].done) {
            _steps[i] = ActivityStep(text: _steps[i].text, done: true);
            break;
          }
        }
        _headline = 'Thinking';
        _emitView();
      case AgentReasoning(:final text):
        _reasoning = _tail(_reasoning + text, 160);
        _emitView();
      case AgentStatusNote(:final text):
        _headline = _shorten(text, 60);
        _emitView();
    }
  }

  /// The caller finished speaking the last line (or dropped it).
  void lineFinished() {
    if (!_active) return;
    _speaking = false;
    if (_finishing) return;
    _lastLineEnded = clock.now();
    _schedule(_pendingToolLine != null ? config.minGap : _holdingGap);
  }

  /// Hermes has answered and the spoken reply is being prepared: no new
  /// lines, but the screen keeps showing that something is happening.
  void finishing(String headline) {
    if (!_active) return;
    _timer?.cancel();
    _timer = null;
    _turn++;
    _finishing = true;
    _pendingToolLine = null;
    _headline = headline;
    _emitView();
  }

  /// The answer started, the turn failed, or the user took over.
  void stop() {
    _timer?.cancel();
    _timer = null;
    _turn++;
    if (!_active) return;
    _active = false;
    _speaking = false;
    _steps.clear();
    _headline = '';
    _reasoning = '';
    onView(const ThinkingView());
  }

  DateTime _lastLineEnded = DateTime.fromMillisecondsSinceEpoch(0);

  Duration _untilGapOver() {
    final since = clock.now().difference(_lastLineEnded);
    final left = config.minGap - since;
    return left.isNegative ? Duration.zero : left;
  }

  void _schedule(Duration after) {
    _timer?.cancel();
    _timer = Timer(after, _tick);
  }

  void _tick() {
    if (!_active || _speaking) return;
    String line;
    final tool = _pendingToolLine;
    if (!_saidAnything) {
      // First line: say what is happening if we know, otherwise an opener.
      line = tool ?? _pick(_openers);
    } else if (tool != null && tool != _lastSpokenToolLine) {
      line = tool;
    } else {
      line = _pick(_holding);
      final grown = _holdingGap + config.holdingGapGrowth;
      _holdingGap = grown > config.maxHoldingGap ? config.maxHoldingGap : grown;
    }
    if (_finishing) return;
    if (tool != null && line == tool) _lastSpokenToolLine = tool;
    _pendingToolLine = null;
    final first = !_saidAnything;
    _saidAnything = true;
    final composer = compose;
    // The first line must be instant, and an update nobody hears is not
    // worth the model's time.
    if (composer == null || first || !_speakLines || _allSteps.isEmpty) {
      _say(line);
      return;
    }
    _speaking = true;
    final turn = _turn;
    final stock = line;
    _composed(
      composer,
      NarrationSnapshot(
        steps: List.unmodifiable(_allSteps),
        reasoning: _reasoning,
        elapsed: clock.now().difference(_startedAt),
        previousLine: _lastLine,
      ),
    ).then((written) {
      if (!_active || turn != _turn) return;
      final text = written?.trim() ?? '';
      _say(text.isEmpty || text == _lastLine ? stock : text);
    });
  }

  /// The composer's line, or null when it failed or took too long.
  Future<String?> _composed(
    LineComposer composer,
    NarrationSnapshot snapshot,
  ) async {
    try {
      return await composer(snapshot).timeout(config.composeTimeout);
    } catch (_) {
      return null;
    }
  }

  void _say(String line) {
    _lastLine = line;
    if (_speakLines) {
      _speaking = true;
      onLine(line);
    } else {
      lineFinished();
    }
  }

  String _pick(List<String> pool) {
    String line;
    do {
      line = pool[_random.nextInt(pool.length)];
    } while (line == _lastLine && pool.length > 1);
    return line;
  }

  void _emitView() => onView(
    ThinkingView(
      headline: _headline,
      steps: List.unmodifiable(_steps),
      reasoning: _reasoning,
    ),
  );

  static String _shorten(String s, int max) {
    final one = s.replaceAll(RegExp(r'\s+'), ' ').trim();
    return one.length <= max
        ? one
        : '${one.substring(0, max - 1).trimRight()}…';
  }

  static String _tail(String s, int max) {
    final one = s.replaceAll(RegExp(r'\s+'), ' ');
    return one.length <= max ? one : '…${one.substring(one.length - max)}';
  }
}

/// A short, speakable description of a Hermes tool, from its name.
String describeTool(String tool) {
  final t = tool.toLowerCase();
  bool has(String s) => t.contains(s);
  if (has('terminal') || has('shell') || has('bash') || has('exec')) {
    return 'Running a command';
  }
  if (has('search') && (has('web') || has('google') || t == 'search')) {
    return 'Searching the web';
  }
  if (has('browser') || has('navigate') || has('web_extract') || has('fetch')) {
    return 'Reading a web page';
  }
  if (has('search') || has('grep') || has('find')) return 'Searching';
  if (has('read_file') || has('read')) return 'Reading a file';
  if (has('write') || has('patch') || has('edit')) return 'Editing a file';
  if (has('memory') || has('recall')) return 'Checking my memory';
  if (has('delegate') || has('subagent')) {
    return 'Handing part of it to a helper';
  }
  if (has('image') || has('vision')) return 'Looking at an image';
  if (has('code') || has('python')) return 'Running some code';
  if (has('todo') || has('plan')) return 'Planning the steps';
  if (has('skill')) return 'Looking up how to do that';
  if (has('cron') || has('schedule')) return 'Checking the schedule';
  if (has('send') || has('message')) return 'Sending a message';
  if (has('tts') || has('speech') || has('transcri')) {
    return 'Working with audio';
  }
  final words = tool.replaceAll(RegExp(r'[_\-.]+'), ' ').trim();
  return words.isEmpty ? 'Using a tool' : 'Using ${words.toLowerCase()}';
}
