import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/app/providers.dart';
import 'package:hermes_voice_proxy/chat/chat_message.dart';
import 'package:hermes_voice_proxy/hermes/hermes_api.dart';
import 'package:hermes_voice_proxy/hermes/hermes_models.dart';
import 'package:hermes_voice_proxy/settings/app_settings.dart';
import 'package:hermes_voice_proxy/voice/speech_engines.dart';

/// One call to [FakeHermesApi.streamChat]; the test drives [controller].
class FakeTurn {
  FakeTurn(this.messages, this.sessionId) {
    controller = StreamController<ChatStreamEvent>(
      onCancel: () => cancelled = true,
    );
  }

  final List<ChatTurnMessage> messages;
  final String? sessionId;
  late final StreamController<ChatStreamEvent> controller;
  bool cancelled = false;

  void open([String? session]) =>
      controller.add(ChatStreamOpened(sessionId: session));
  void delta(String text) => controller.add(ChatTextDelta(text));
  void tool(String name, [String? status]) =>
      controller.add(ChatToolProgress(toolName: name, status: status));
  void keepAlive() => controller.add(const ChatKeepAlive());
  void done() {
    controller.add(const ChatStreamDone());
    controller.close();
  }

  void fail(HermesException e) => controller.addError(e);
}

/// A [HermesApi] whose chat streams are scripted by the test.
class FakeHermesApi implements HermesApi {
  final List<FakeTurn> turns = [];

  FakeTurn get last => turns.last;

  @override
  HermesEndpoint get endpoint =>
      HermesEndpoint(baseUrl: Uri.parse('http://localhost:8642'));

  @override
  Future<void> health() async {}

  @override
  Future<HermesCapabilities> capabilities() async => const HermesCapabilities(
    audioApi: false,
    realtimeVoice: false,
    chatStreaming: true,
    runStop: false,
    runSteer: false,
  );

  @override
  Future<void> checkAuth() async {}

  @override
  Stream<ChatStreamEvent> streamChat({
    required List<ChatTurnMessage> messages,
    String? sessionId,
    Duration idleTimeout = const Duration(seconds: 120),
  }) {
    final turn = FakeTurn(List.of(messages), sessionId);
    turns.add(turn);
    return turn.controller.stream;
  }

  @override
  void close() {}
}

class InMemoryConversationStore implements ConversationStore {
  ConversationState? saved;
  int saves = 0;

  @override
  Future<ConversationState?> load() async => saved;

  @override
  Future<void> save(ConversationState state) async {
    saved = state;
    saves++;
  }
}

class InMemorySettingsStore implements SettingsStore {
  @override
  Future<AppSettings> load() async => const AppSettings();

  @override
  Future<void> save(AppSettings settings) async {}
}

class FakeSpeechToText implements SpeechToText {
  @override
  String get id => 'fake';
  @override
  String get label => 'Fake';
  @override
  Future<bool> prepare() async => true;
  @override
  Stream<SttEvent> listen({String? locale}) => const Stream.empty();
  @override
  Future<void> stop() async {}
  @override
  Future<void> cancel() async {}
  @override
  Future<void> dispose() async {}
}

class FakeTextToSpeech implements TextToSpeech {
  final List<String> spoken = [];

  /// When set, [speak] waits for it (to test the "Stop" state).
  Completer<void>? gate;
  bool _speaking = false;

  @override
  String get id => 'fake';
  @override
  String get label => 'Fake';
  @override
  Future<bool> prepare() async => true;
  @override
  Future<void> speak(String text, {String? locale}) async {
    spoken.add(text);
    _speaking = true;
    await gate?.future;
    _speaking = false;
  }

  @override
  Future<void> stop() async {
    final g = gate;
    if (_speaking && g != null && !g.isCompleted) g.complete();
  }

  @override
  Future<void> dispose() async {}
}

/// Lets queued microtasks and zero-duration timers run.
Future<void> flush() async {
  for (var i = 0; i < 5; i++) {
    await Future<void>.delayed(Duration.zero);
  }
}

ProviderContainer makeContainer({
  HermesApi? api,
  ConversationStore? store,
  ConversationState initial = const ConversationState(),
}) {
  final container = ProviderContainer(
    overrides: [
      hermesApiProvider.overrideWithValue(api),
      conversationStoreProvider.overrideWithValue(
        store ?? InMemoryConversationStore(),
      ),
      initialConversationProvider.overrideWithValue(initial),
    ],
  );
  addTearDown(container.dispose);
  return container;
}
