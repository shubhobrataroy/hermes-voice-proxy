// ignore_for_file: prefer_initializing_formals
/// The voice session state machine:
///
///     idle -> listening -> thinking -> speaking -> (listening | idle)
///
/// with interrupt from thinking/speaking back to listening. Pure Dart (no
/// Flutter, no Riverpod) so it can be unit-tested with fake engines.
library;

import 'dart:async';
import 'dart:collection';

import 'sentence_splitter.dart';
import 'speech_engines.dart';

enum VoicePhase { idle, listening, thinking, speaking }

class VoiceSessionState {
  const VoiceSessionState({
    this.phase = VoicePhase.idle,
    this.muted = false,
    this.level = 0,
    this.partialTranscript = '',
    this.lastUserText = '',
    this.lastReplyText = '',
    this.error,
  });

  final VoicePhase phase;

  /// Microphone muted: the session never enters [VoicePhase.listening].
  final bool muted;

  /// Mic loudness 0..1 while listening.
  final double level;

  /// What the recogniser has heard so far in the current utterance.
  final String partialTranscript;

  /// The last utterance sent to Hermes.
  final String lastUserText;

  /// Hermes's reply to it, as received so far.
  final String lastReplyText;

  /// Human-readable problem with the last turn; cleared on the next one.
  final String? error;

  bool get active => phase != VoicePhase.idle;

  VoiceSessionState copyWith({
    VoicePhase? phase,
    bool? muted,
    double? level,
    String? partialTranscript,
    String? lastUserText,
    String? lastReplyText,
    String? error,
    bool clearError = false,
  }) {
    return VoiceSessionState(
      phase: phase ?? this.phase,
      muted: muted ?? this.muted,
      level: level ?? this.level,
      partialTranscript: partialTranscript ?? this.partialTranscript,
      lastUserText: lastUserText ?? this.lastUserText,
      lastReplyText: lastReplyText ?? this.lastReplyText,
      error: clearError ? null : (error ?? this.error),
    );
  }
}

/// Read at the moment they are needed, so settings changes apply to the
/// running session.
class VoiceSessionOptions {
  const VoiceSessionOptions({
    this.handsFree = true,
    this.locale,
    this.maxSilentRetries = 2,
  });

  /// Listen again automatically after Hermes finishes speaking.
  final bool handsFree;

  /// BCP-47 tag or null for engine default.
  final String? locale;

  /// In hands-free mode, how many times in a row to re-open the microphone
  /// after hearing nothing before giving up and going idle.
  final int maxSilentRetries;
}

/// Sends the user's words to Hermes and returns the reply as text deltas.
typedef SendToHermes = Stream<String> Function(String text);

class VoiceSession {
  VoiceSession({
    required SpeechToText stt,
    required TextToSpeech tts,
    required SendToHermes send,
    required Future<void> Function() cancelSend,
    VoiceSessionOptions Function()? options,
    String Function(Object error)? describeError,
  }) : _stt = stt,
       _tts = tts,
       _send = send,
       _cancelSend = cancelSend,
       _options = options ?? (() => const VoiceSessionOptions()),
       _describeError = describeError ?? ((e) => e.toString());

  final SpeechToText _stt;
  final TextToSpeech _tts;
  final SendToHermes _send;
  final Future<void> Function() _cancelSend;
  final VoiceSessionOptions Function() _options;
  final String Function(Object error) _describeError;

  final _states = StreamController<VoiceSessionState>.broadcast(sync: true);
  VoiceSessionState _state = const VoiceSessionState();

  /// Bumped on every transition that invalidates in-flight async work.
  int _epoch = 0;
  bool _disposed = false;

  StreamSubscription<SttEvent>? _sttSub;
  StreamSubscription<String>? _replySub;
  final Queue<String> _speakQueue = Queue<String>();
  final SentenceSplitter _splitter = SentenceSplitter();
  bool _speakLoopRunning = false;
  bool _replyDone = false;
  int _silentRetries = 0;

  VoiceSessionState get state => _state;
  Stream<VoiceSessionState> get states => _states.stream;

  void _set(VoiceSessionState next) {
    if (_disposed) return;
    _state = next;
    _states.add(next);
  }

  // ---------------------------------------------------------------- commands

  /// Start (or restart) listening. No-op while already listening.
  Future<void> start() async {
    if (_disposed || _state.phase == VoicePhase.listening) return;
    _silentRetries = 0;
    await _interruptWork();
    await _beginListening(clearTurn: false);
  }

  /// The big talk button. Its meaning depends on the phase:
  /// idle -> listen; listening -> finish the utterance now;
  /// thinking / speaking -> interrupt Hermes and listen.
  Future<void> talkPressed() async {
    if (_disposed) return;
    switch (_state.phase) {
      case VoicePhase.idle:
        if (_state.muted) _set(_state.copyWith(muted: false));
        await start();
      case VoicePhase.listening:
        await _stt.stop();
      case VoicePhase.thinking:
      case VoicePhase.speaking:
        await interrupt();
    }
  }

  /// Stop Hermes (generation and speech) and listen to the user instead.
  Future<void> interrupt() async {
    if (_disposed) return;
    _silentRetries = 0;
    await _interruptWork();
    if (_state.muted) {
      _set(_state.copyWith(phase: VoicePhase.idle, level: 0));
    } else {
      await _beginListening(clearTurn: false);
    }
  }

  /// End the session: stop everything and go idle.
  Future<void> end() async {
    if (_disposed) return;
    await _interruptWork();
    _set(
      _state.copyWith(phase: VoicePhase.idle, level: 0, partialTranscript: ''),
    );
  }

  /// Muting stops listening (an in-flight reply keeps playing); unmuting
  /// does not start listening by itself.
  Future<void> setMuted(bool muted) async {
    if (_disposed || muted == _state.muted) return;
    if (muted && _state.phase == VoicePhase.listening) {
      _epoch++;
      await _stopListening();
      _set(
        _state.copyWith(
          muted: true,
          phase: VoicePhase.idle,
          level: 0,
          partialTranscript: '',
        ),
      );
    } else {
      _set(_state.copyWith(muted: muted));
    }
  }

  /// Speaks arbitrary text once (the Chat screen's "Play again"). Interrupts
  /// whatever the session is doing; ends idle.
  Future<void> speakOnce(String text) async {
    if (_disposed) return;
    await _interruptWork();
    final epoch = _epoch;
    final splitter = SentenceSplitter();
    final chunks = [...splitter.add(text), ...splitter.flush()];
    if (chunks.isEmpty) return;
    _set(
      _state.copyWith(phase: VoicePhase.speaking, level: 0, clearError: true),
    );
    try {
      for (final chunk in chunks) {
        if (epoch != _epoch) return;
        await _tts.speak(chunk, locale: _options().locale);
      }
    } catch (e) {
      if (epoch == _epoch) _fail(e);
      return;
    }
    if (epoch == _epoch) _set(_state.copyWith(phase: VoicePhase.idle));
  }

  Future<void> dispose() async {
    if (_disposed) return;
    await _interruptWork();
    _disposed = true;
    await _states.close();
  }

  // --------------------------------------------------------------- listening

  Future<void> _beginListening({required bool clearTurn}) async {
    if (_state.muted) {
      _set(_state.copyWith(phase: VoicePhase.idle, level: 0));
      return;
    }
    final epoch = ++_epoch;
    _set(
      _state.copyWith(
        phase: VoicePhase.listening,
        level: 0,
        partialTranscript: '',
        lastUserText: clearTurn ? '' : null,
        lastReplyText: clearTurn ? '' : null,
        clearError: true,
      ),
    );
    try {
      final ok = await _stt.prepare();
      if (epoch != _epoch) return;
      if (!ok) {
        throw const SpeechEngineException(
          'Speech recognition is not available on this device.',
        );
      }
    } catch (e) {
      if (epoch == _epoch) _fail(e);
      return;
    }
    _sttSub = _stt
        .listen(locale: _options().locale)
        .listen(
          (event) {
            if (epoch != _epoch) return;
            switch (event) {
              case SttLevel(:final level):
                _set(_state.copyWith(level: level));
              case SttPartial(:final text):
                _set(_state.copyWith(partialTranscript: text));
              case SttFinal(:final text):
                _sttSub = null;
                _onUtterance(text.trim());
            }
          },
          onError: (Object e) {
            if (epoch != _epoch) return;
            _sttSub = null;
            _fail(e);
          },
          cancelOnError: true,
        );
  }

  Future<void> _stopListening() async {
    final sub = _sttSub;
    _sttSub = null;
    await sub?.cancel();
    try {
      await _stt.cancel();
    } catch (_) {
      // Best effort: the engine may already be stopped.
    }
  }

  void _onUtterance(String text) {
    if (text.isEmpty) {
      final opts = _options();
      if (opts.handsFree && _silentRetries < opts.maxSilentRetries) {
        _silentRetries++;
        unawaited(_beginListening(clearTurn: false));
      } else {
        _epoch++;
        _set(
          _state.copyWith(
            phase: VoicePhase.idle,
            level: 0,
            partialTranscript: '',
          ),
        );
      }
      return;
    }
    _silentRetries = 0;
    _beginThinking(text);
  }

  // ---------------------------------------------------- thinking / speaking

  void _beginThinking(String userText) {
    final epoch = ++_epoch;
    _speakQueue.clear();
    _splitter.reset();
    _replyDone = false;
    _set(
      _state.copyWith(
        phase: VoicePhase.thinking,
        level: 0,
        partialTranscript: '',
        lastUserText: userText,
        lastReplyText: '',
        clearError: true,
      ),
    );
    final Stream<String> reply;
    try {
      reply = _send(userText);
    } catch (e) {
      _fail(e);
      return;
    }
    _replySub = reply.listen(
      (delta) {
        if (epoch != _epoch) return;
        _set(_state.copyWith(lastReplyText: _state.lastReplyText + delta));
        _enqueue(_splitter.add(delta), epoch);
      },
      onError: (Object e) {
        if (epoch != _epoch) return;
        _replySub = null;
        // Whatever was already queued is dropped: a failed turn should not
        // keep talking.
        unawaited(_tts.stop());
        _fail(e);
      },
      onDone: () {
        if (epoch != _epoch) return;
        _replySub = null;
        _replyDone = true;
        _enqueue(_splitter.flush(), epoch);
        if (!_speakLoopRunning && _speakQueue.isEmpty) _finishTurn(epoch);
      },
      cancelOnError: true,
    );
  }

  void _enqueue(List<String> sentences, int epoch) {
    if (sentences.isEmpty) return;
    _speakQueue.addAll(sentences);
    if (!_speakLoopRunning) unawaited(_speakLoop(epoch));
  }

  Future<void> _speakLoop(int epoch) async {
    _speakLoopRunning = true;
    try {
      if (_state.phase != VoicePhase.speaking) {
        _set(_state.copyWith(phase: VoicePhase.speaking));
      }
      while (epoch == _epoch && _speakQueue.isNotEmpty) {
        final sentence = _speakQueue.removeFirst();
        await _tts.speak(sentence, locale: _options().locale);
      }
    } catch (e) {
      if (epoch == _epoch) {
        _speakLoopRunning = false;
        await _cancelReply();
        _fail(e);
      }
      return;
    } finally {
      _speakLoopRunning = false;
    }
    if (epoch != _epoch) return;
    if (_replyDone) {
      _finishTurn(epoch);
    }
    // Otherwise more text is still streaming; the next sentence restarts the
    // loop and the phase stays "speaking".
  }

  void _finishTurn(int epoch) {
    if (epoch != _epoch) return;
    if (_options().handsFree && !_state.muted) {
      unawaited(_beginListening(clearTurn: false));
    } else {
      _epoch++;
      _set(_state.copyWith(phase: VoicePhase.idle, level: 0));
    }
  }

  // ------------------------------------------------------------------ shared

  Future<void> _cancelReply() async {
    final sub = _replySub;
    _replySub = null;
    await sub?.cancel();
    try {
      await _cancelSend();
    } catch (_) {
      // Best effort.
    }
  }

  /// Invalidate and stop everything in flight (listen, reply, speech).
  Future<void> _interruptWork() async {
    _epoch++;
    final replyInFlight = _replySub != null;
    _speakQueue.clear();
    _splitter.reset();
    await _stopListening();
    if (replyInFlight) await _cancelReply();
    try {
      await _tts.stop();
    } catch (_) {
      // Best effort.
    }
  }

  void _fail(Object error) {
    _epoch++;
    _speakQueue.clear();
    _set(
      _state.copyWith(
        phase: VoicePhase.idle,
        level: 0,
        partialTranscript: '',
        error: _describeError(error),
      ),
    );
  }
}
