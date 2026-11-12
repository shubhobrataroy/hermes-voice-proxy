import 'package:hermes_voice_proxy/connection/connection_controller.dart';
import 'package:hermes_voice_proxy/voice/voice_session.dart';
import 'package:hermes_voice_proxy/voice/voice_session_controller.dart';

/// Voice controller whose state is fixed by the test and which records calls.
class FakeVoiceController extends VoiceSessionController {
  FakeVoiceController(this.initial);

  final VoiceSessionState initial;
  int talkCalls = 0;
  int muteCalls = 0;
  int endCalls = 0;

  @override
  VoiceSessionState build() => initial;

  @override
  Future<void> talkPressed() async => talkCalls++;

  @override
  Future<void> toggleMute() async => muteCalls++;

  @override
  Future<void> end() async => endCalls++;
}

/// Connection controller with a fixed state.
class FakeConnectionController extends ConnectionController {
  FakeConnectionController(this.initial);

  final ServerConnectionState initial;

  @override
  ServerConnectionState build() => initial;
}
