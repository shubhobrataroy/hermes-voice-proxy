/// Cross-feature dependency providers.
///
/// CONTRACT FILE — owned by the orchestrator. Features read these; `main.dart`
/// overrides the ones marked "override in main".
library;

import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../chat/chat_message.dart';
import '../hermes/hermes_api.dart';
import '../hermes/hermes_models.dart';
import '../models/model_types.dart';
import '../settings/app_settings.dart';

Never _mustOverride(String name) =>
    throw UnimplementedError('$name must be overridden in main()/tests');

/// Plain-preferences store. Override in main.
final settingsStoreProvider = Provider<SettingsStore>(
  (ref) => _mustOverride('settingsStoreProvider'),
);

/// Secure key store. Override in main.
final apiKeyStoreProvider = Provider<ApiKeyStore>(
  (ref) => _mustOverride('apiKeyStoreProvider'),
);

/// Local conversation persistence. Override in main.
final conversationStoreProvider = Provider<ConversationStore>(
  (ref) => _mustOverride('conversationStoreProvider'),
);

/// Settings loaded before `runApp`. Override in main.
final initialSettingsProvider = Provider<AppSettings>(
  (ref) => const AppSettings(),
);

/// Conversation loaded before `runApp`. Override in main.
final initialConversationProvider = Provider<ConversationState>(
  (ref) => const ConversationState(),
);

/// Builds API clients. Override in main (real HTTP) or tests (fake).
final hermesApiFactoryProvider = Provider<HermesApiFactory>(
  (ref) => _mustOverride('hermesApiFactoryProvider'),
);

/// The endpoint the app is currently connected to, or null.
/// Written only by the connection controller.
final activeEndpointProvider =
    NotifierProvider<ValueCell<HermesEndpoint?>, HermesEndpoint?>(
      () => ValueCell<HermesEndpoint?>(null),
    );

/// Capabilities probed from the active endpoint, or null.
/// Written only by the connection controller.
final activeCapabilitiesProvider =
    NotifierProvider<ValueCell<HermesCapabilities?>, HermesCapabilities?>(
      () => ValueCell<HermesCapabilities?>(null),
    );

/// API client for the active endpoint; null while not connected.
final hermesApiProvider = Provider<HermesApi?>((ref) {
  final endpoint = ref.watch(activeEndpointProvider);
  if (endpoint == null) return null;
  final api = ref.watch(hermesApiFactoryProvider)(endpoint);
  ref.onDispose(api.close);
  return api;
});

/// What the voice loop uses to talk to Hermes. Override in main with the
/// conversation controller's notifier.
final conversationActionsProvider = Provider<ConversationActions>(
  (ref) => _mustOverride('conversationActionsProvider'),
);

/// A trivial settable notifier.
class ValueCell<T> extends Notifier<T> {
  ValueCell(this._initial);
  final T _initial;

  @override
  T build() => _initial;

  void set(T value) => state = value;
}

/// The on-device model manager. Overridden in `main.dart` (and in tests).
final modelManagerProvider = Provider<ModelManager>(
  (ref) => throw UnimplementedError('modelManagerProvider must be overridden'),
);

/// Live status of every catalogue model, keyed by id.
final modelStatusesProvider = StreamProvider<Map<String, ModelStatus>>((ref) {
  final manager = ref.watch(modelManagerProvider);
  final controller = StreamController<Map<String, ModelStatus>>();
  controller.add(manager.statuses);
  final sub = manager.changes.listen(controller.add);
  ref.onDispose(() {
    sub.cancel();
    controller.close();
  });
  return controller.stream;
});

/// Free bytes on the phone's storage, or null when unknown (the Models
/// screen then hides the line). Override in main:
/// `freeSpaceProvider.overrideWithValue(() => freeSpaceOf(dir))`.
final freeSpaceProvider = Provider<int? Function()>(
  (ref) =>
      () => null,
);
