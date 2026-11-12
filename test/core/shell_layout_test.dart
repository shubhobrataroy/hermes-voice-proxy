import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/app/app.dart';
import 'package:hermes_voice_proxy/core/widgets/app_bottom_nav.dart';
import 'package:hermes_voice_proxy/routing/app_router.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  testWidgets('bottom nav stays a bar and leaves room for the screen',
      (tester) async {
    tester.view.physicalSize = const Size(390 * 3, 844 * 3);
    tester.view.devicePixelRatio = 3;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(
      ProviderScope(
        child: HermesVoiceApp(router: buildRouter(initialLocation: '/models')),
      ),
    );
    await tester.pump();

    final nav = tester.getSize(find.byType(AppBottomNav));
    expect(nav.height, lessThan(100));
    expect(nav.height, greaterThanOrEqualTo(48));
    // The screen content is actually visible above it.
    expect(
      tester.getTopLeft(find.text('Model downloads are not available yet')).dy,
      lessThan(844 - nav.height),
    );
  });
}
