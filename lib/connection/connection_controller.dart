/// Probes a Hermes server and holds the result of the last connection attempt.
library;

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../app/providers.dart';
import '../hermes/hermes_http_client.dart' show normalizeServerUrl;
import '../hermes/hermes_models.dart';
import '../settings/settings_controller.dart';

enum ConnectionStatus { disconnected, checking, connected, failed }

/// Immutable snapshot of the last server check.
class ServerConnectionState {
  const ServerConnectionState({
    this.status = ConnectionStatus.disconnected,
    this.serverUrl,
    this.reachable,
    this.authorized,
    this.capabilities,
    this.error,
  });

  final ConnectionStatus status;

  /// Normalised URL last tested/connected.
  final String? serverUrl;

  /// Null = not checked yet.
  final bool? reachable;

  /// Null = not checked / not reached.
  final bool? authorized;
  final HermesCapabilities? capabilities;

  /// Short human-readable reason when [status] is failed.
  final String? error;

  /// Host (and non-default port) for chips, e.g. `192.168.20.166:8642`.
  /// Empty when no URL is known.
  String get hostLabel {
    final url = serverUrl;
    if (url == null) return '';
    final uri = Uri.tryParse(url);
    if (uri == null || uri.host.isEmpty) return url;
    return uri.hasPort ? '${uri.host}:${uri.port}' : uri.host;
  }

  ServerConnectionState copyWith({
    ConnectionStatus? status,
    String? serverUrl,
    bool? reachable,
    bool? authorized,
    HermesCapabilities? capabilities,
    String? error,
    bool clearReachable = false,
    bool clearAuthorized = false,
    bool clearCapabilities = false,
    bool clearError = false,
  }) {
    return ServerConnectionState(
      status: status ?? this.status,
      serverUrl: serverUrl ?? this.serverUrl,
      reachable: clearReachable ? null : (reachable ?? this.reachable),
      authorized: clearAuthorized ? null : (authorized ?? this.authorized),
      capabilities: clearCapabilities
          ? null
          : (capabilities ?? this.capabilities),
      error: clearError ? null : (error ?? this.error),
    );
  }
}

final connectionControllerProvider =
    NotifierProvider<ConnectionController, ServerConnectionState>(
      ConnectionController.new,
    );

class ConnectionController extends Notifier<ServerConnectionState> {
  int _generation = 0;

  @override
  ServerConnectionState build() {
    final saved = ref.read(settingsControllerProvider).serverUrl;
    return ServerConnectionState(serverUrl: saved);
  }

  /// Reads the stored key (to prefill the Connect form).
  Future<String?> storedApiKey() => ref.read(apiKeyStoreProvider).read();

  Future<bool> restore() async {
    final url = ref.read(settingsControllerProvider).serverUrl;
    if (url == null || url.isEmpty) return false;
    final key = await storedApiKey();
    return connect(url: url, apiKey: key ?? '');
  }

  void disconnect() {
    _generation++;
    ref.read(activeEndpointProvider.notifier).set(null);
    ref.read(activeCapabilitiesProvider.notifier).set(null);
    state = ServerConnectionState(serverUrl: state.serverUrl);
  }

  Future<bool> connect({required String url, required String apiKey}) async {
    final generation = ++_generation;
    bool stale() => generation != _generation || !ref.mounted;

    final base = normalizeServerUrl(url);
    if (base == null) {
      state = ServerConnectionState(
        status: ConnectionStatus.failed,
        serverUrl: state.serverUrl,
        error:
            'That is not a valid server address. '
            'Use a form like http://192.168.1.10:8642.',
      );
      return false;
    }
    final normalized = base.toString();
    final key = apiKey.trim();

    state = ServerConnectionState(
      status: ConnectionStatus.checking,
      serverUrl: normalized,
    );

    final api = ref.read(hermesApiFactoryProvider)(
      HermesEndpoint(baseUrl: base, apiKey: key.isEmpty ? null : key),
    );
    bool? reachable;
    bool? authorized;
    HermesCapabilities? caps;
    String? error;
    try {
      await api.health();
      reachable = true;
      await api.checkAuth();
      authorized = true;
      caps = await api.capabilities();
    } on HermesUnauthorized {
      authorized = false;
      error = key.isEmpty
          ? 'This server requires an API key.'
          : 'The server rejected the API key.';
    } on HermesUnreachable {
      reachable = false;
      error =
          'Could not reach the server. Check the address and that this '
          'phone is on the same network.';
    } on HermesTimeout {
      reachable = false;
      error = 'The server did not answer in time.';
    } on HermesHttpError catch (e) {
      reachable ??= true;
      error =
          'The server answered with an unexpected response '
          '(HTTP ${e.statusCode}).';
    } on HermesException {
      reachable ??= true;
      error = 'The server answered with an unexpected response.';
    } catch (_) {
      error = 'Something went wrong while checking the server.';
    } finally {
      api.close();
    }

    if (stale()) return false;

    if (caps != null) {
      await ref
          .read(settingsControllerProvider.notifier)
          .update((s) => s.copyWith(serverUrl: normalized));
      await ref.read(apiKeyStoreProvider).write(key.isEmpty ? null : key);
      if (stale()) return false;
      ref
          .read(activeEndpointProvider.notifier)
          .set(HermesEndpoint(baseUrl: base, apiKey: key.isEmpty ? null : key));
      ref.read(activeCapabilitiesProvider.notifier).set(caps);
      state = ServerConnectionState(
        status: ConnectionStatus.connected,
        serverUrl: normalized,
        reachable: true,
        authorized: true,
        capabilities: caps,
      );
      return true;
    }

    _dropEndpointIfSameServer(base);
    state = ServerConnectionState(
      status: ConnectionStatus.failed,
      serverUrl: normalized,
      reachable: reachable,
      authorized: authorized,
      error: error,
    );
    return false;
  }

  /// A failed test of the server we are already connected to means that
  /// connection can no longer be trusted; a different server is left alone.
  void _dropEndpointIfSameServer(Uri tested) {
    final active = ref.read(activeEndpointProvider);
    if (active == null) return;
    if (active.baseUrl == tested) {
      ref.read(activeEndpointProvider.notifier).set(null);
      ref.read(activeCapabilitiesProvider.notifier).set(null);
    }
  }
}
