/// Riverpod wiring for the voice session: picks the route, builds the
/// [VoiceSession] from the selected engines, and exposes its state.
library;

import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../app/providers.dart';
import '../chat/chat_message.dart';
import '../hermes/hermes_models.dart';
import '../settings/settings_controller.dart';
import 'speech_engines.dart';
import 'voice_route.dart';
import 'voice_session.dart';

/// The speech-to-text engine in use. Override in main.
final speechToTextProvider = Provider<SpeechToText>(
  (ref) => throw UnimplementedError('speechToTextProvider must be overridden'),
);

/// The text-to-speech engine in use. Override in main.
final textToSpeechProvider = Provider<TextToSpeech>(
  (ref) => throw UnimplementedError('textToSpeechProvider must be overridden'),
);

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
    final tts = ref.watch(textToSpeechProvider);
    final session = VoiceSession(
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
        );
      },
      describeError: describeVoiceError,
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
