import 'package:go_router/go_router.dart';
import 'package:material_ui/material_ui.dart';

import '../core/theme/app_theme.dart';

/// Root widget of the Hermes Voice app.
class HermesVoiceApp extends StatelessWidget {
  const HermesVoiceApp({required this.router, super.key});

  final GoRouter router;

  @override
  Widget build(BuildContext context) => MaterialApp.router(
    title: 'Hermes Voice',
    theme: buildAppTheme(),
    routerConfig: router,
    debugShowCheckedModeBanner: false,
  );
}
