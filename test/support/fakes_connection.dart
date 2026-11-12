import 'dart:async';

import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:hermes_voice_proxy/app/providers.dart';
import 'package:hermes_voice_proxy/hermes/hermes_api.dart';
import 'package:hermes_voice_proxy/hermes/hermes_models.dart';
import 'package:hermes_voice_proxy/settings/app_settings.dart';

class MemorySettingsStore implements SettingsStore {
  MemorySettingsStore([this.saved = const AppSettings()]);
  AppSettings saved;
  int saves = 0;

  @override
  Future<AppSettings> load() async => saved;

  @override
  Future<void> save(AppSettings settings) async {
    saved = settings;
    saves++;
  }
}

class MemoryApiKeyStore implements ApiKeyStore {
  MemoryApiKeyStore([this.key]);
  String? key;

  @override
  Future<String?> read() async => key;

  @override
  Future<void> write(String? value) async =>
      key = (value == null || value.isEmpty) ? null : value;
}

const streamingCaps = HermesCapabilities(
  audioApi: false,
  realtimeVoice: false,
  chatStreaming: true,
  runStop: false,
  runSteer: false,
);

const nativeVoiceCaps = HermesCapabilities(
  audioApi: true,
  realtimeVoice: false,
  chatStreaming: true,
  runStop: false,
  runSteer: false,
);

/// Scriptable [HermesApi]. Fail by setting the `*Error` fields; delay
/// [health] by setting [gate].
class FakeHermesApi implements HermesApi {
  FakeHermesApi(
    this.endpoint, {
    this.caps = streamingCaps,
    this.healthError,
    this.authError,
    this.capsError,
    this.gate,
  });

  @override
  final HermesEndpoint endpoint;
  final HermesCapabilities caps;
  final HermesException? healthError;
  final HermesException? authError;
  final HermesException? capsError;
  final Future<void>? gate;
  bool closed = false;

  @override
  Future<void> health() async {
    await gate;
    if (healthError != null) throw healthError!;
  }

  @override
  Future<void> checkAuth() async {
    if (authError != null) throw authError!;
  }

  @override
  Future<HermesCapabilities> capabilities() async {
    if (capsError != null) throw capsError!;
    return caps;
  }

  @override
  Stream<ChatStreamEvent> streamChat({
    required List<ChatTurnMessage> messages,
    String? sessionId,
    Duration idleTimeout = const Duration(seconds: 120),
  }) => const Stream.empty();

  @override
  void close() => closed = true;
}

/// Overrides common to the connection tests.
List<Override> connectionOverrides({
  required MemorySettingsStore settings,
  required MemoryApiKeyStore keys,
  required HermesApiFactory factory,
  AppSettings initial = const AppSettings(),
}) => [
  settingsStoreProvider.overrideWithValue(settings),
  apiKeyStoreProvider.overrideWithValue(keys),
  initialSettingsProvider.overrideWithValue(initial),
  hermesApiFactoryProvider.overrideWithValue(factory),
];
