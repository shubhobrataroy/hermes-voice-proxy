import 'dart:async';

import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/app/providers.dart';
import 'package:hermes_voice_proxy/core/theme/app_theme.dart';
import 'package:hermes_voice_proxy/core/widgets/app_widgets.dart';
import 'package:hermes_voice_proxy/features/settings/settings_screen.dart';
import 'package:hermes_voice_proxy/models/model_catalog.dart';
import 'package:hermes_voice_proxy/phone_tools/phone_tools.dart';
import 'package:material_ui/material_ui.dart';

import '../support/fakes_connection.dart';
import '../support/fakes_models.dart';

class FakePhoneTools implements PhoneToolsBridge {
  FakePhoneTools({this.enabled = false, List<ScheduledItem>? items})
    : items = items ?? [];

  bool enabled;
  String key = 'first-key';
  List<ScheduledItem> items;
  final List<String> calls = [];
  final changed = StreamController<void>.broadcast();

  @override
  Stream<void> get changes => changed.stream;

  PhoneToolsStatus get _status => PhoneToolsStatus(
    supported: true,
    enabled: enabled,
    running: enabled,
    addresses: const ['192.168.20.50'],
    accessKey: key,
    items: List.of(items),
  );

  @override
  Future<PhoneToolsStatus> status() async => _status;

  @override
  Future<PhoneToolsStatus> setEnabled(bool value) async {
    calls.add('setEnabled($value)');
    enabled = value;
    return _status;
  }

  @override
  Future<PhoneToolsStatus> newKey() async {
    calls.add('newKey');
    key = 'second-key';
    return _status;
  }

  @override
  Future<PhoneToolsStatus> cancel(String id) async {
    calls.add('cancel($id)');
    items.removeWhere((i) => i.id == id);
    return _status;
  }
}

Future<void> _pump(
  WidgetTester tester, {
  PhoneToolsBridge? bridge,
  Future<void> Function()? permissions,
}) async {
  tester.view.physicalSize = const Size(390 * 3, 1400 * 3);
  tester.view.devicePixelRatio = 3;
  addTearDown(tester.view.reset);
  await tester.pumpWidget(
    ProviderScope(
      overrides: [
        ...connectionOverrides(
          settings: MemorySettingsStore(),
          keys: MemoryApiKeyStore(),
          factory: (e) => FakeHermesApi(e),
        ),
        modelManagerProvider.overrideWithValue(
          FakeModelManager(defaultModelCatalog),
        ),
        if (bridge != null) phoneToolsBridgeProvider.overrideWithValue(bridge),
        if (permissions != null)
          phoneToolsPermissionsProvider.overrideWithValue(permissions),
      ],
      child: MaterialApp(
        theme: buildAppTheme(),
        home: const Scaffold(body: SafeArea(child: SettingsScreen())),
      ),
    ),
  );
  await tester.pumpAndSettle();
}

void main() {
  testWidgets('hidden where the phone side does not exist', (t) async {
    await _pump(t);
    expect(find.text('Hermes on this phone'), findsNothing);
    expect(find.text('Alarms and reminders'), findsNothing);
  });

  testWidgets('switching on asks for permissions, then shows the address', (
    t,
  ) async {
    final bridge = FakePhoneTools();
    var asked = 0;
    await _pump(t, bridge: bridge, permissions: () async => asked++);
    expect(find.text('Let Hermes set them on this phone'), findsOneWidget);
    expect(find.text('Connect Hermes'), findsNothing);

    await t.tap(find.byType(AppSwitch).last);
    await t.pumpAndSettle();
    expect(asked, 1);
    expect(bridge.calls, ['setEnabled(true)']);
    expect(find.text('Hermes can set them while this is on'), findsOneWidget);
    expect(find.text('192.168.20.50:8765'), findsOneWidget);
    expect(find.text('Nothing yet'), findsOneWidget);
  });

  testWidgets('a failed permission prompt does not block the switch', (
    t,
  ) async {
    final bridge = FakePhoneTools();
    await _pump(
      t,
      bridge: bridge,
      permissions: () async => throw StateError('no prompt'),
    );
    await t.tap(find.byType(AppSwitch).last);
    await t.pumpAndSettle();
    expect(bridge.enabled, isTrue);
  });

  testWidgets('the setup hides the key on screen and copies it in full', (
    t,
  ) async {
    String? copied;
    t.binding.defaultBinaryMessenger.setMockMethodCallHandler(
      SystemChannels.platform,
      (call) async {
        if (call.method == 'Clipboard.setData') {
          copied = (call.arguments as Map)['text'] as String;
        }
        return null;
      },
    );
    addTearDown(
      () => t.binding.defaultBinaryMessenger.setMockMethodCallHandler(
        SystemChannels.platform,
        null,
      ),
    );
    final bridge = FakePhoneTools(enabled: true);
    await _pump(t, bridge: bridge);
    await t.ensureVisible(find.text('Connect Hermes'));
    await t.pumpAndSettle();
    await t.tap(find.text('Connect Hermes'));
    await t.pumpAndSettle();
    expect(find.textContaining('first-key'), findsNothing);
    expect(
      find.textContaining('url: http://192.168.20.50:8765/mcp'),
      findsOneWidget,
    );

    await t.tap(find.text('Copy setup'));
    await t.pumpAndSettle();
    expect(copied, contains('Authorization: "Bearer first-key"'));
    expect(copied, contains('url: http://192.168.20.50:8765/mcp'));
    expect(find.text('Copied'), findsOneWidget);

    await t.tap(find.text('New access key'));
    await t.pumpAndSettle();
    expect(bridge.calls, ['newKey']);
    await t.tap(find.text('Copy setup'));
    await t.pumpAndSettle();
    expect(copied, contains('Bearer second-key'));
  });

  testWidgets('scheduled items are listed and can be cancelled', (t) async {
    final bridge = FakePhoneTools(
      enabled: true,
      items: [
        ScheduledItem(
          id: 'a1',
          isAlarm: true,
          text: 'Wake up',
          at: DateTime(2026, 11, 22, 7, 30),
          repeatDays: const [1, 2],
        ),
        ScheduledItem(
          id: 'r1',
          isAlarm: false,
          text: 'Call the bank',
          at: DateTime(2026, 11, 23, 10, 0),
        ),
      ],
    );
    await _pump(t, bridge: bridge);
    expect(find.text('2 waiting'), findsOneWidget);
    await t.ensureVisible(find.text('Scheduled'));
    await t.pumpAndSettle();
    await t.tap(find.text('Scheduled'));
    await t.pumpAndSettle();
    expect(find.text('Wake up'), findsOneWidget);
    expect(
      find.text('Alarm · Sun 22 Nov, 07:30 · every Mon, Tue'),
      findsOneWidget,
    );
    expect(find.text('Reminder · Mon 23 Nov, 10:00'), findsOneWidget);

    await t.tap(find.text('Cancel').first);
    await t.pumpAndSettle();
    expect(bridge.calls, ['cancel(a1)']);
    expect(find.text('Wake up'), findsNothing);
    expect(find.text('Call the bank'), findsOneWidget);
  });

  testWidgets('the count follows what Hermes does while the screen is open', (
    t,
  ) async {
    final bridge = FakePhoneTools(enabled: true);
    await _pump(t, bridge: bridge);
    expect(find.text('Nothing yet'), findsOneWidget);
    bridge.items.add(
      ScheduledItem(
        id: 'n1',
        isAlarm: false,
        text: 'Tea',
        at: DateTime(2026, 11, 22, 16, 0),
      ),
    );
    bridge.changed.add(null);
    await t.pumpAndSettle();
    expect(find.text('1 waiting'), findsOneWidget);
  });

  test('status reads the map the phone side sends', () {
    final status = PhoneToolsStatus.fromMap({
      'enabled': true,
      'running': false,
      'error': 'Port 8765 is in use',
      'port': 8765,
      'addresses': ['10.0.0.7'],
      'key': 'k',
      'notificationsAllowed': false,
      'items': [
        {
          'id': 'x',
          'kind': 'reminder',
          'text': 'Tea',
          'triggerAt': 1000,
          'repeatDays': [7],
        },
      ],
    });
    expect(status.supported, isTrue);
    expect(status.error, 'Port 8765 is in use');
    expect(status.hostPort, '10.0.0.7:8765');
    expect(status.notificationsAllowed, isFalse);
    expect(status.items.single.isAlarm, isFalse);
    expect(status.items.single.repeatDays, [7]);
  });
}
