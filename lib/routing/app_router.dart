import 'package:go_router/go_router.dart';

import '../app/app_shell.dart';
import '../features/chat/chat_screen.dart';
import '../features/connect/connect_screen.dart';
import '../features/models/models_screen.dart';
import '../features/settings/settings_screen.dart';
import '../features/voice/voice_screen.dart';

/// Route paths used across the app.
abstract final class AppRoutes {
  static const connect = '/connect';
  static const voice = '/voice';
  static const chat = '/chat';
  static const models = '/models';
  static const settings = '/settings';
}

/// Builds the app router. [ConnectScreen] has no bottom nav; the four tabs
/// share [AppShell] and keep their state through an indexed stack.
GoRouter buildRouter({required String initialLocation}) => GoRouter(
  initialLocation: initialLocation,
  routes: [
    GoRoute(path: AppRoutes.connect, builder: (_, _) => const ConnectScreen()),
    StatefulShellRoute.indexedStack(
      builder: (context, state, navigationShell) =>
          AppShell(navigationShell: navigationShell),
      branches: [
        StatefulShellBranch(
          routes: [
            GoRoute(
              path: AppRoutes.voice,
              builder: (_, _) => const VoiceScreen(),
            ),
          ],
        ),
        StatefulShellBranch(
          routes: [
            GoRoute(
              path: AppRoutes.chat,
              builder: (_, _) => const ChatScreen(),
            ),
          ],
        ),
        StatefulShellBranch(
          routes: [
            GoRoute(
              path: AppRoutes.models,
              builder: (_, _) => const ModelsScreen(),
            ),
          ],
        ),
        StatefulShellBranch(
          routes: [
            GoRoute(
              path: AppRoutes.settings,
              builder: (_, _) => const SettingsScreen(),
            ),
          ],
        ),
      ],
    ),
  ],
);
