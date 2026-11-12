import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/app/providers.dart';
import 'package:hermes_voice_proxy/core/theme/app_theme.dart';
import 'package:hermes_voice_proxy/models/model_catalog.dart';
import 'package:hermes_voice_proxy/models/model_types.dart';
import 'package:hermes_voice_proxy/core/widgets/app_widgets.dart';
import 'package:hermes_voice_proxy/features/settings/settings_screen.dart';
import 'package:hermes_voice_proxy/settings/app_settings.dart';
import 'package:material_ui/material_ui.dart';

import '../support/fakes_connection.dart';
import '../support/fakes_models.dart';

Future<MemorySettingsStore> _pump(
  WidgetTester tester, {
  Iterable<String> installed = const [],
}) async {
  tester.view.physicalSize = const Size(390 * 3, 844 * 3);
  tester.view.devicePixelRatio = 3;
  addTearDown(tester.view.reset);
  final store = MemorySettingsStore();
  await tester.pumpWidget(
    ProviderScope(
      overrides: [
        ...connectionOverrides(
          settings: store,
          keys: MemoryApiKeyStore(),
          factory: (e) => FakeHermesApi(e),
        ),
        modelManagerProvider.overrideWithValue(
          FakeModelManager(
            defaultModelCatalog,
            initial: {
              for (final id in installed)
                id: const ModelStatus(phase: ModelPhase.installed),
            },
          ),
        ),
      ],
      child: MaterialApp(
        theme: buildAppTheme(),
        home: const Scaffold(body: SafeArea(child: SettingsScreen())),
      ),
    ),
  );
  await tester.pumpAndSettle();
  return store;
}

void main() {
  testWidgets('rewriting replies needs the on-device model', (t) async {
    final store = await _pump(t);
    expect(
      find.text('Needs Gemma 4 E2B from the Models screen'),
      findsOneWidget,
    );
    final sw = t.widget<AppSwitch>(find.byType(AppSwitch).at(4));
    expect(sw.onChanged, isNull);
    expect(sw.value, isFalse);
    expect(store.saved.rewriteReplies, isTrue);
  });

  testWidgets('rewriting replies can be switched off once it is installed', (
    t,
  ) async {
    final store = await _pump(t, installed: [ModelIds.gemmaE2b]);
    expect(find.text('On-device, by Gemma 4 E2B'), findsOneWidget);
    await t.ensureVisible(find.byType(AppSwitch).at(4));
    await t.tap(find.byType(AppSwitch).at(4));
    await t.pumpAndSettle();
    expect(store.saved.rewriteReplies, isFalse);
  });

  testWidgets('choosing Always on-device persists', (t) async {
    final store = await _pump(t);
    expect(store.saved.voiceRoute, VoiceRoutePreference.automatic);
    await t.tap(find.text('Always on-device'));
    await t.pumpAndSettle();
    expect(store.saved.voiceRoute, VoiceRoutePreference.onDevice);
  });

  testWidgets('hands-free toggles and persists', (t) async {
    final store = await _pump(t);
    expect(store.saved.handsFree, isTrue);
    await t.tap(find.byType(AppSwitch).at(0));
    await t.pumpAndSettle();
    expect(store.saved.handsFree, isFalse);
  });

  testWidgets('interrupt switch is disabled', (t) async {
    final store = await _pump(t);
    final sw = t.widget<AppSwitch>(find.byType(AppSwitch).at(1));
    expect(sw.onChanged, isNull);
    expect(
      find.text('Not available yet — tap the mic button to interrupt'),
      findsOneWidget,
    );
    await t.tap(find.byType(AppSwitch).at(1));
    await t.pumpAndSettle();
    expect(store.saved.interruptBySpeaking, isTrue);
  });

  testWidgets('shows Not connected and picks a language', (t) async {
    final store = await _pump(t);
    expect(find.text('Not connected'), findsOneWidget);
    expect(find.text('Auto-detect'), findsOneWidget);
    await t.ensureVisible(find.text('Spoken language'));
    await t.pumpAndSettle();
    await t.tap(find.text('Spoken language'));
    await t.pumpAndSettle();
    await t.tap(find.text('Hindi'));
    await t.pumpAndSettle();
    expect(store.saved.spokenLanguage, 'hi-IN');
    expect(find.text('Hindi'), findsOneWidget);
  });
}
