import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/app/providers.dart';
import 'package:hermes_voice_proxy/connection/connection_controller.dart';
import 'package:hermes_voice_proxy/hermes/hermes_models.dart';
import 'package:hermes_voice_proxy/settings/app_settings.dart';
import 'package:hermes_voice_proxy/settings/settings_controller.dart';

import '../support/fakes_connection.dart';

void main() {
  late MemorySettingsStore settings;
  late MemoryApiKeyStore keys;
  late List<FakeHermesApi> made;

  ProviderContainer make(
    FakeHermesApi Function(HermesEndpoint e) build, {
    AppSettings initial = const AppSettings(),
  }) {
    settings = MemorySettingsStore(initial);
    final container = ProviderContainer(
      overrides: connectionOverrides(
        settings: settings,
        keys: keys,
        initial: initial,
        factory: (e) {
          final api = build(e);
          made.add(api);
          return api;
        },
      ),
    );
    addTearDown(container.dispose);
    return container;
  }

  setUp(() {
    keys = MemoryApiKeyStore();
    made = [];
  });

  test('success sets endpoint, capabilities, saves url and key', () async {
    final c = make((e) => FakeHermesApi(e));
    final ok = await c
        .read(connectionControllerProvider.notifier)
        .connect(url: ' 192.168.1.10:8642/ ', apiKey: ' secret ');
    expect(ok, isTrue);
    final s = c.read(connectionControllerProvider);
    expect(s.status, ConnectionStatus.connected);
    expect(s.serverUrl, 'http://192.168.1.10:8642');
    expect(s.reachable, isTrue);
    expect(s.authorized, isTrue);
    expect(s.hostLabel, '192.168.1.10:8642');
    expect(c.read(activeEndpointProvider)!.apiKey, 'secret');
    expect(c.read(activeCapabilitiesProvider)!.chatStreaming, isTrue);
    expect(
      c.read(settingsControllerProvider).serverUrl,
      'http://192.168.1.10:8642',
    );
    expect(settings.saved.serverUrl, 'http://192.168.1.10:8642');
    expect(keys.key, 'secret');
    expect(made.single.closed, isTrue);
  });

  test('empty key deletes the stored key', () async {
    keys.key = 'old';
    final c = make((e) => FakeHermesApi(e));
    await c
        .read(connectionControllerProvider.notifier)
        .connect(url: 'http://h:1', apiKey: '');
    expect(keys.key, isNull);
    expect(c.read(activeEndpointProvider)!.apiKey, isNull);
  });

  test('unreachable', () async {
    final c = make(
      (e) => FakeHermesApi(e, healthError: const HermesUnreachable()),
    );
    final ok = await c
        .read(connectionControllerProvider.notifier)
        .connect(url: 'http://h:1', apiKey: '');
    expect(ok, isFalse);
    final s = c.read(connectionControllerProvider);
    expect(s.status, ConnectionStatus.failed);
    expect(s.reachable, isFalse);
    expect(s.authorized, isNull);
    expect(s.error, contains('Could not reach'));
    expect(c.read(activeEndpointProvider), isNull);
    expect(keys.key, isNull);
    expect(settings.saved.serverUrl, isNull);
    expect(made.single.closed, isTrue);
  });

  test('401 with a key: rejected, reachable true', () async {
    final c = make(
      (e) => FakeHermesApi(e, authError: const HermesUnauthorized()),
    );
    await c
        .read(connectionControllerProvider.notifier)
        .connect(url: 'http://h:1', apiKey: 'bad');
    final s = c.read(connectionControllerProvider);
    expect(s.status, ConnectionStatus.failed);
    expect(s.reachable, isTrue);
    expect(s.authorized, isFalse);
    expect(s.error, 'The server rejected the API key.');
  });

  test('401 without a key: key required', () async {
    final c = make(
      (e) => FakeHermesApi(e, authError: const HermesUnauthorized()),
    );
    await c
        .read(connectionControllerProvider.notifier)
        .connect(url: 'http://h:1', apiKey: '');
    expect(
      c.read(connectionControllerProvider).error,
      'This server requires an API key.',
    );
  });

  test('unexpected response', () async {
    final c = make(
      (e) => FakeHermesApi(e, capsError: const HermesProtocolError()),
    );
    await c
        .read(connectionControllerProvider.notifier)
        .connect(url: 'http://h:1', apiKey: '');
    final s = c.read(connectionControllerProvider);
    expect(s.status, ConnectionStatus.failed);
    expect(s.reachable, isTrue);
    expect(s.authorized, isTrue);
    expect(s.error, contains('unexpected response'));
  });

  test('bad URL fails without creating a client', () async {
    final c = make((e) => FakeHermesApi(e));
    final ok = await c
        .read(connectionControllerProvider.notifier)
        .connect(url: 'ftp://x y', apiKey: '');
    expect(ok, isFalse);
    expect(
      c.read(connectionControllerProvider).status,
      ConnectionStatus.failed,
    );
    expect(c.read(connectionControllerProvider).error, contains('not a valid'));
    expect(made, isEmpty);
  });

  test(
    'failure keeps a different working server, clears the same one',
    () async {
      var fail = false;
      final c = make(
        (e) => FakeHermesApi(
          e,
          healthError: fail ? const HermesUnreachable() : null,
        ),
      );
      final ctrl = c.read(connectionControllerProvider.notifier);
      await ctrl.connect(url: 'http://a:1', apiKey: '');
      fail = true;
      await ctrl.connect(url: 'http://b:2', apiKey: '');
      expect(c.read(activeEndpointProvider)!.baseUrl.host, 'a');
      await ctrl.connect(url: 'http://a:1', apiKey: '');
      expect(c.read(activeEndpointProvider), isNull);
      expect(c.read(activeCapabilitiesProvider), isNull);
    },
  );

  test('restore without saved URL does nothing', () async {
    final c = make((e) => FakeHermesApi(e));
    expect(
      await c.read(connectionControllerProvider.notifier).restore(),
      isFalse,
    );
    expect(
      c.read(connectionControllerProvider).status,
      ConnectionStatus.disconnected,
    );
    expect(made, isEmpty);
  });

  test('restore with saved URL connects using the stored key', () async {
    keys.key = 'k';
    final c = make(
      (e) => FakeHermesApi(e, caps: nativeVoiceCaps),
      initial: const AppSettings(serverUrl: 'http://h:8642'),
    );
    expect(c.read(connectionControllerProvider).serverUrl, 'http://h:8642');
    expect(
      c.read(connectionControllerProvider).status,
      ConnectionStatus.disconnected,
    );
    expect(
      await c.read(connectionControllerProvider.notifier).restore(),
      isTrue,
    );
    expect(made.single.endpoint.apiKey, 'k');
    expect(c.read(activeCapabilitiesProvider)!.hasNativeVoice, isTrue);
  });

  test('latest call wins', () async {
    final slow = Completer<void>();
    final c = make(
      (e) => e.baseUrl.host == 'slow'
          ? FakeHermesApi(e, gate: slow.future)
          : FakeHermesApi(e, caps: nativeVoiceCaps),
    );
    final ctrl = c.read(connectionControllerProvider.notifier);
    final first = ctrl.connect(url: 'http://slow:1', apiKey: '');
    final second = ctrl.connect(url: 'http://fast:1', apiKey: '');
    expect(await second, isTrue);
    slow.complete();
    expect(await first, isFalse);
    final s = c.read(connectionControllerProvider);
    expect(s.serverUrl, 'http://fast:1');
    expect(c.read(activeEndpointProvider)!.baseUrl.host, 'fast');
    expect(settings.saved.serverUrl, 'http://fast:1');
  });

  test('disconnect clears endpoint but keeps URL', () async {
    final c = make((e) => FakeHermesApi(e));
    final ctrl = c.read(connectionControllerProvider.notifier);
    await ctrl.connect(url: 'http://h:1', apiKey: 'k');
    ctrl.disconnect();
    expect(c.read(activeEndpointProvider), isNull);
    expect(
      c.read(connectionControllerProvider).status,
      ConnectionStatus.disconnected,
    );
    expect(c.read(connectionControllerProvider).serverUrl, 'http://h:1');
    expect(keys.key, 'k');
  });
}
