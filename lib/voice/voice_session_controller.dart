/// Riverpod wiring for the voice session: picks the route, builds the
/// [VoiceSession] from the selected engines, and exposes its state.
library;

import 'dart:async';

import 'package:flutter/foundation.dart';

import 'package:flutter/services.dart';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../app/providers.dart';
import '../chat/chat_message.dart';
import '../hermes/hermes_models.dart';
import '../models/model_catalog.dart';
import '../models/model_types.dart';
import '../settings/settings_controller.dart';
import 'audio/mic_source.dart';
import 'engines/lfm3_engines.dart';
import 'companion/companion_model.dart';
import 'engines/gemma_runtime.dart';
import 'engines/language_routing_tts.dart';
import 'engines/model_engines.dart';
import 'engines/pcm_speech_to_text.dart';
import 'local_answers.dart';
import 'reply_voicer.dart';
import 'speech_engines.dart';
import 'voice_route.dart';
import 'voice_session.dart';

/// The phone's built-in recogniser. Override in main.
final systemSpeechToTextProvider = Provider<SpeechToText>(
  (ref) =>
      throw UnimplementedError('systemSpeechToTextProvider must be overridden'),
);

/// The phone's built-in voice. Override in main.
final systemTextToSpeechProvider = Provider<TextToSpeech>(
  (ref) =>
      throw UnimplementedError('systemTextToSpeechProvider must be overridden'),
);

/// Microphone for model-based recognisers. Override in tests.
final micSourceProvider = Provider<MicSource>((ref) => RecordMicSource());

/// Audio output for neural voices. Override in tests.
final pcmPlayerProvider = Provider<PcmPlayer>((ref) => ChannelPcmPlayer());

/// The transcriber for an installed recognition model, or null when this
/// build has no runtime for it.
Transcriber? transcriberFor(ModelSpec spec, String dir) {
  switch (spec.runtime) {
    case ModelRuntime.sherpaMoonshine:
    case ModelRuntime.sherpaWhisper:
      return SherpaTranscriber(spec: spec, dir: dir);
    case ModelRuntime.litertGemma:
      return GemmaTranscriber(spec: spec, dir: dir);
    case ModelRuntime.litertLfm3:
      return Lfm3Transcriber(spec: spec, paths: Lfm3Paths.of(spec, dir));
    default:
      return null;
  }
}

/// Runs an installed recogniser on a short bundled recording (no
/// microphone) and reports what it heard and how long it took.
typedef RecogniserTest = Future<String> Function(ModelSpec spec, String dir);

final recogniserTestProvider = Provider<RecogniserTest>((ref) {
  return (spec, dir) async {
    final transcriber = transcriberFor(spec, dir);
    if (transcriber == null) return 'This model cannot run in this build.';
    final data = await rootBundle.load('assets/audio/sample_en.wav');
    final bytes = data.buffer.asUint8List(
      data.offsetInBytes,
      data.lengthInBytes,
    );
    // Skip the WAV header: audio starts after the "data" chunk header.
    var start = 44;
    for (var i = 12; i + 8 <= bytes.length && i < 4096; i++) {
      if (bytes[i] == 0x64 &&
          bytes[i + 1] == 0x61 &&
          bytes[i + 2] == 0x74 &&
          bytes[i + 3] == 0x61) {
        start = i + 8;
        break;
      }
    }
    final pcm = Uint8List.fromList(bytes.sublist(start));
    final load = Stopwatch()..start();
    await transcriber.load();
    load.stop();
    final run = Stopwatch()..start();
    final text = await transcriber.transcribe(pcm, sampleRate: 16000);
    run.stop();
    String secs(Stopwatch w) =>
        (w.elapsedMilliseconds / 1000).toStringAsFixed(1);
    final seconds = (pcm.length / 32000).toStringAsFixed(1);
    return 'Heard: "${text.trim()}"\n\n'
        'Loaded in ${secs(load)} s. Transcribed $seconds s of speech in '
        '${secs(run)} s.';
  };
});

/// The speech-to-text engine in use: the model chosen on the Models screen
/// when it is installed, otherwise the phone's recogniser.
final speechToTextProvider = Provider<SpeechToText>((ref) {
  final id = ref.watch(settingsControllerProvider.select((s) => s.sttModelId));
  final system = ref.watch(systemSpeechToTextProvider);
  if (id == null) return system;
  final manager = ref.watch(modelManagerProvider);
  final spec = manager.spec(id);
  final dir = manager.installedPath(id);
  if (spec == null || dir == null) return system;
  final transcriber = transcriberFor(spec, dir);
  if (transcriber == null) return system;
  final engine = PcmSpeechToText(
    mic: ref.watch(micSourceProvider),
    transcriber: transcriber,
  );
  ref.onDispose(() => unawaited(engine.dispose()));
  return engine;
});

/// The voice in use: the downloaded one chosen on the Models screen when it
/// is installed, otherwise the phone's text-to-speech.
final textToSpeechProvider = Provider<TextToSpeech>((ref) {
  final id = ref.watch(settingsControllerProvider.select((s) => s.ttsModelId));
  final system = ref.watch(systemTextToSpeechProvider);
  if (id == null) return system;
  final manager = ref.watch(modelManagerProvider);
  final spec = manager.spec(id);
  final dir = manager.installedPath(id);
  if (spec == null || dir == null) return system;
  switch (spec.runtime) {
    case ModelRuntime.sherpaPiper:
    case ModelRuntime.sherpaKokoro:
      return NeuralTextToSpeech(
        id: spec.id,
        label: spec.name,
        synthesizer: SherpaSynthesizer(spec: spec, dir: dir),
        player: ref.watch(pcmPlayerProvider),
        languages: spec.languageCodes,
      );
    case ModelRuntime.litertLfm3Voice:
      // The voice reads the recognition entry's model file as well.
      final paths = lfm3VoicePaths(manager);
      if (paths == null) return system;
      final engine = Lfm3TextToSpeech(spec: spec, paths: paths);
      ref.onDispose(() => unawaited(engine.dispose()));
      return engine;
    default:
      return system;
  }
});

/// Where LFM3 Omni's files are when both of its parts are installed.
Lfm3Paths? lfm3VoicePaths(ModelManager manager) {
  final base = manager.spec(ModelIds.lfm3Omni);
  final baseDir = manager.installedPath(ModelIds.lfm3Omni);
  final voiceDir = manager.installedPath(ModelIds.lfm3OmniVoice);
  if (base == null || baseDir == null || voiceDir == null) return null;
  return Lfm3Paths.of(base, baseDir, voiceDir: voiceDir);
}

/// What actually speaks: the chosen voice, with the phone's own voice
/// standing in for sentences in a language the chosen one cannot read.
final voiceOutputProvider = Provider<TextToSpeech>(
  (ref) => LanguageRoutingTextToSpeech(
    primary: ref.watch(textToSpeechProvider),
    fallback: ref.watch(systemTextToSpeechProvider),
  ),
);

/// The installed model that can act as the voice companion (word spoken
/// updates, rewrite replies for listening), or null when none is installed.
final companionSpecProvider = Provider<ModelSpec?>((ref) {
  final manager = ref.watch(modelManagerProvider);
  ref.watch(modelStatusesProvider);
  for (final spec in manager.catalog) {
    if (spec.writesText &&
        spec.available &&
        manager.installedPath(spec.id) != null) {
      return spec;
    }
  }
  return null;
});

/// The voice companion in use: the installed model, unless the user has
/// switched rewriting off in Settings. Override in tests.
final companionModelProvider = Provider<CompanionModel?>((ref) {
  final enabled = ref.watch(
    settingsControllerProvider.select((s) => s.rewriteReplies),
  );
  if (!enabled) return null;
  final spec = ref.watch(companionSpecProvider);
  if (spec == null) return null;
  final dir = ref.watch(modelManagerProvider).installedPath(spec.id);
  if (dir == null) return null;
  switch (spec.runtime) {
    case ModelRuntime.litertGemma:
      final model = GemmaCompanion(
        id: spec.id,
        label: spec.name,
        modelPath: GemmaTranscriber.modelPath(spec, dir),
      );
      ref.onDispose(() => unawaited(model.dispose()));
      return model;
    default:
      return null;
  }
});

/// Turns the screen wakelock on/off. Override in main; no-op by default.
final wakelockProvider = Provider<Future<void> Function(bool enable)>(
  (ref) => (enable) async {},
);

/// The route in effect, from the Settings preference and server capabilities.
final activeVoiceRouteProvider = Provider<ActiveVoiceRoute>((ref) {
  final preference = ref.watch(
    settingsControllerProvider.select((s) => s.voiceRoute),
  );
  final caps = ref.watch(activeCapabilitiesProvider);
  return resolveVoiceRoute(preference, caps);
});

final voiceSessionControllerProvider =
    NotifierProvider<VoiceSessionController, VoiceSessionState>(
      VoiceSessionController.new,
    );

class VoiceSessionController extends Notifier<VoiceSessionState> {
  late VoiceSession _session;
  StreamSubscription<VoiceSessionState>? _sub;
  bool _wakelockHeld = false;

  @override
  VoiceSessionState build() {
    final stt = ref.watch(speechToTextProvider);
    final tts = ref.watch(voiceOutputProvider);
    final session = VoiceSession(
      voicer: ReplyVoicer(
        log: debugPrint,
        companion: () => ref.read(companionModelProvider),
        profile: () => VoiceProfile(
          languages: tts is VoiceLanguages
              ? (tts as VoiceLanguages).languages
              : const {},
          preferred: ref.read(settingsControllerProvider).spokenLanguage,
        ),
      ),
      localAnswer: LocalAnswers(api: () => ref.read(hermesApiProvider)).match,
      stt: stt,
      tts: tts,
      send: (text) => ref
          .read(conversationActionsProvider)
          .send(text, origin: MessageOrigin.spoken),
      cancelSend: () => ref.read(conversationActionsProvider).cancel(),
      options: () {
        final s = ref.read(settingsControllerProvider);
        return VoiceSessionOptions(
          handsFree: s.handsFree,
          locale: s.spokenLanguage,
          narrate: s.narrateThinking,
          // A model-based recogniser waits 8 s for speech by itself; the
          // phone's recogniser gives up after 2 s, so it gets retries.
          maxSilentRetries: stt is PcmSpeechToText ? 0 : 2,
        );
      },
      describeError: describeVoiceError,
      activity: ref.read(conversationActionsProvider).activity,
    );
    _session = session;
    _sub = session.states.listen((s) {
      state = s;
      _syncWakelock(s);
    });
    ref.onDispose(() {
      _sub?.cancel();
      unawaited(session.dispose());
      if (_wakelockHeld) unawaited(ref.read(wakelockProvider)(false));
    });
    return session.state;
  }

  void _syncWakelock(VoiceSessionState s) {
    final want =
        s.active && ref.read(settingsControllerProvider).keepScreenAwake;
    if (want == _wakelockHeld) return;
    _wakelockHeld = want;
    unawaited(ref.read(wakelockProvider)(want).catchError((_) {}));
  }

  /// False when the selected route cannot do voice on this build
  /// (text-only fallback, or Hermes native voice which is not implemented).
  bool get voiceAvailable =>
      ref.read(activeVoiceRouteProvider) == ActiveVoiceRoute.onDevice;

  /// The big talk button.
  Future<void> talkPressed() async {
    if (!voiceAvailable && !state.active) {
      state = state.copyWith(error: _routeUnavailableMessage());
      return;
    }
    await _session.talkPressed();
  }

  Future<void> toggleMute() => _session.setMuted(!state.muted);

  /// End the session (the red X).
  Future<void> end() => _session.end();

  /// Speak a reply again (Chat screen's "Play again").
  Future<void> speakOnce(String text) => _session.speakOnce(text);

  String _routeUnavailableMessage() {
    switch (ref.read(activeVoiceRouteProvider)) {
      case ActiveVoiceRoute.textOnly:
        return 'This server has no voice model. Use the Chat tab, or change '
            'the voice route in Settings.';
      case ActiveVoiceRoute.hermesNative:
        return 'Hermes native voice is not supported by this build yet. '
            'Choose "Always on-device" in Settings.';
      case ActiveVoiceRoute.onDevice:
        return '';
    }
  }
}

/// Short, human-readable text for anything the voice loop can throw.
String describeVoiceError(Object error) {
  if (error is SpeechEngineException) return error.message;
  if (error is HermesUnauthorized) {
    return 'Hermes rejected the API key. Check it on the Connect screen.';
  }
  if (error is HermesUnreachable) {
    return 'Could not reach Hermes. Check the server and your network.';
  }
  if (error is HermesTimeout) return 'Hermes stopped responding.';
  if (error is HermesException) return error.message;
  if (error is StateError) return error.message;
  return 'Something went wrong: $error';
}
