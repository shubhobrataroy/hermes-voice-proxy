import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:hermes_voice_proxy/core/theme/app_theme.dart';
import 'package:hermes_voice_proxy/core/widgets/app_widgets.dart';
import 'package:hermes_voice_proxy/features/connect/connect_screen.dart';
import 'package:hermes_voice_proxy/hermes/hermes_models.dart';
import 'package:hermes_voice_proxy/routing/app_router.dart';
import 'package:material_ui/material_ui.dart';

import '../support/fakes_connection.dart';

void _phone(WidgetTester tester) {
  tester.view.physicalSize = const Size(390 * 3, 844 * 3);
  tester.view.devicePixelRatio = 3;
  addTearDown(tester.view.reset);
}

Future<void> _pump(
  WidgetTester tester,
  FakeHermesApi Function(HermesEndpoint) build, {
  MemoryApiKeyStore? keys,
}) async {
  _phone(tester);
  final router = GoRouter(
    initialLocation: AppRoutes.connect,
    routes: [
      GoRoute(
        path: AppRoutes.connect,
        builder: (_, _) => const ConnectScreen(),
      ),
      GoRoute(
        path: AppRoutes.voice,
        builder: (_, _) => const Scaffold(body: Text('VOICE PAGE')),
      ),
    ],
  );
  await tester.pumpWidget(
    ProviderScope(
      overrides: connectionOverrides(
        settings: MemorySettingsStore(),
        keys: keys ?? MemoryApiKeyStore(),
        factory: build,
      ),
      child: MaterialApp.router(theme: buildAppTheme(), routerConfig: router),
    ),
  );
  await tester.pumpAndSettle();
}

PrimaryButton _start(WidgetTester tester) =>
    tester.widget<PrimaryButton>(find.byType(PrimaryButton));

void main() {
  testWidgets('initial state: dashes and disabled start button', (t) async {
    await _pump(t, (e) => FakeHermesApi(e));
    expect(find.text('—'), findsNWidgets(3));
    expect(find.text('On-device voice will be used'), findsNothing);
    expect(_start(t).onPressed, isNull);
  });

  testWidgets('successful connect shows results and enables start', (t) async {
    await _pump(t, (e) => FakeHermesApi(e));
    await t.enterText(find.byType(TextField).first, '192.168.1.10:8642');
    await t.tap(find.text('Test connection'));
    await t.pumpAndSettle();

    expect(find.text('Yes'), findsOneWidget);
    expect(find.text('Streaming'), findsOneWidget);
    expect(find.text('Not found'), findsOneWidget);
    expect(find.text('On-device voice will be used'), findsOneWidget);
    expect(find.text('Choose models'), findsOneWidget);
    expect(_start(t).onPressed, isNotNull);

    // Editing the URL makes the result stale.
    await t.enterText(find.byType(TextField).first, '192.168.1.11:8642');
    await t.pump();
    expect(_start(t).onPressed, isNull);

    await t.enterText(find.byType(TextField).first, '192.168.1.10:8642');
    await t.pump();
    expect(_start(t).onPressed, isNotNull);

    await t.ensureVisible(find.text('Start voice session'));
    await t.pumpAndSettle();
    await t.tap(find.text('Start voice session'));
    await t.pumpAndSettle();
    expect(find.text('VOICE PAGE'), findsOneWidget);
  });

  testWidgets('native voice shows the amber outcome', (t) async {
    await _pump(t, (e) => FakeHermesApi(e, caps: nativeVoiceCaps));
    await t.enterText(find.byType(TextField).first, 'http://h:1');
    await t.tap(find.text('Test connection'));
    await t.pumpAndSettle();
    expect(find.text('Available'), findsOneWidget);
    expect(find.text('Hermes native voice is available'), findsOneWidget);
    expect(find.text('Choose models'), findsNothing);
  });

  testWidgets('failure shows the error box and keeps start disabled', (
    t,
  ) async {
    await _pump(
      t,
      (e) => FakeHermesApi(e, authError: const HermesUnauthorized()),
    );
    await t.enterText(find.byType(TextField).first, 'http://h:1');
    await t.enterText(find.byType(TextField).last, 'wrong');
    await t.tap(find.text('Test connection'));
    await t.pumpAndSettle();
    expect(find.text('The server rejected the API key.'), findsOneWidget);
    expect(find.text('Key rejected'), findsOneWidget);
    expect(find.text('Yes'), findsOneWidget);
    expect(_start(t).onPressed, isNull);
  });

  testWidgets('unreachable server shows No', (t) async {
    await _pump(
      t,
      (e) => FakeHermesApi(e, healthError: const HermesUnreachable()),
    );
    await t.enterText(find.byType(TextField).first, 'http://h:1');
    await t.tap(find.text('Test connection'));
    await t.pumpAndSettle();
    expect(find.text('No'), findsOneWidget);
    expect(find.textContaining('Could not reach the server'), findsOneWidget);
  });

  testWidgets('stored key prefills the obscured field', (t) async {
    await _pump(t, (e) => FakeHermesApi(e), keys: MemoryApiKeyStore('abc'));
    final field = t.widget<TextField>(find.byType(TextField).last);
    expect(field.obscureText, isTrue);
    expect(field.controller!.text, 'abc');
  });
}
