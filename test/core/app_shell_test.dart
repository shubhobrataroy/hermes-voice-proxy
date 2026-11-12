import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/app/app.dart';
import 'package:hermes_voice_proxy/app/providers.dart';
import 'package:hermes_voice_proxy/models/model_catalog.dart';
import 'package:hermes_voice_proxy/core/widgets/app_widgets.dart';
import 'package:hermes_voice_proxy/routing/app_router.dart';
import 'package:material_ui/material_ui.dart';

import '../support/fakes_models.dart';

void _usePhoneViewport(WidgetTester tester) {
  tester.view.physicalSize = const Size(390 * 3, 844 * 3);
  tester.view.devicePixelRatio = 3;
  addTearDown(tester.view.reset);
}

void main() {
  testWidgets(
    'models route shows the four tabs and the on-device voice title',
    (tester) async {
      _usePhoneViewport(tester);
      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            modelManagerProvider.overrideWithValue(
              FakeModelManager(defaultModelCatalog),
            ),
          ],
          child: HermesVoiceApp(
            router: buildRouter(initialLocation: '/models'),
          ),
        ),
      );
      await tester.pumpAndSettle();

      for (final label in ['Voice', 'Chat', 'Models', 'Settings']) {
        expect(find.text(label), findsOneWidget);
      }
      expect(find.text('On-device voice'), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets('tapping Settings in the nav shows the settings screen', (
    tester,
  ) async {
    _usePhoneViewport(tester);
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          modelManagerProvider.overrideWithValue(
            FakeModelManager(defaultModelCatalog),
          ),
        ],
        child: HermesVoiceApp(router: buildRouter(initialLocation: '/models')),
      ),
    );
    await tester.pumpAndSettle();

    await tester.tap(find.text('Settings'));
    await tester.pumpAndSettle();

    expect(find.text('Settings'), findsAtLeastNWidgets(2));
    expect(tester.takeException(), isNull);
  });

  testWidgets('AppSwitch reports the toggled value', (tester) async {
    _usePhoneViewport(tester);
    final calls = <bool>[];

    Future<void> pumpSwitch(bool value) => tester.pumpWidget(
      Directionality(
        textDirection: TextDirection.ltr,
        child: Center(
          child: AppSwitch(
            value: value,
            semanticLabel: 'Hands-free',
            onChanged: calls.add,
          ),
        ),
      ),
    );

    await pumpSwitch(false);
    await tester.tap(find.byType(AppSwitch));
    await tester.pumpAndSettle();
    expect(calls, [true]);

    await pumpSwitch(true);
    await tester.tap(find.byType(AppSwitch));
    await tester.pumpAndSettle();
    expect(calls, [true, false]);
  });
}
