import 'dart:async';
import 'dart:io';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';
import 'package:path_provider/path_provider.dart';
import 'package:permission_handler/permission_handler.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:wakelock_plus/wakelock_plus.dart';

import 'app/app.dart';
import 'app/providers.dart';
import 'chat/chat_message.dart';
import 'chat/conversation_controller.dart';
import 'chat/conversation_store.dart';
import 'connection/connection_controller.dart';
import 'hermes/hermes_http_client.dart';
import 'models/free_space.dart';
import 'models/model_manager_impl.dart';
import 'phone_tools/phone_tools.dart';
import 'routing/app_router.dart';
import 'settings/settings_store.dart';
import 'voice/engines/system_speech_to_text.dart';
import 'voice/engines/system_text_to_speech.dart';
import 'voice/voice_session_controller.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();

  final prefs = await SharedPreferences.getInstance();
  final settingsStore = SharedPrefsSettingsStore(prefs);
  final conversationStore = SharedPrefsConversationStore(prefs);
  final settings = await settingsStore.load();
  final conversation =
      await conversationStore.load() ?? const ConversationState();

  final support = await getApplicationSupportDirectory();
  final modelManager = FileModelManager(
    root: Directory('${support.path}/models'),
    freeSpace: freeSpaceOf,
  );
  await modelManager.init();

  final container = ProviderContainer(
    overrides: [
      settingsStoreProvider.overrideWithValue(settingsStore),
      apiKeyStoreProvider.overrideWithValue(SecureApiKeyStore()),
      conversationStoreProvider.overrideWithValue(conversationStore),
      initialSettingsProvider.overrideWithValue(settings),
      initialConversationProvider.overrideWithValue(conversation),
      hermesApiFactoryProvider.overrideWithValue(defaultHermesApiFactory),
      conversationActionsProvider.overrideWith(
        (ref) => ref.read(conversationControllerProvider.notifier),
      ),
      modelManagerProvider.overrideWithValue(modelManager),
      freeSpaceProvider.overrideWithValue(() => freeSpaceOf(support)),
      systemSpeechToTextProvider.overrideWithValue(SystemSpeechToText()),
      systemTextToSpeechProvider.overrideWithValue(SystemTextToSpeech()),
      if (Platform.isAndroid) ...[
        phoneToolsBridgeProvider.overrideWithValue(ChannelPhoneToolsBridge()),
        phoneToolsPermissionsProvider.overrideWithValue(() async {
          // Reminders are notifications; and without the battery exemption
          // Android cuts the network while the phone sleeps, so Hermes
          // could not reach it.
          await Permission.notification.request();
          await Permission.ignoreBatteryOptimizations.request();
        }),
      ],
      wakelockProvider.overrideWithValue(
        (enable) => WakelockPlus.toggle(enable: enable),
      ),
    ],
  );

  // Reconnect to the saved server in the background; the UI shows
  // "Connecting…" until this settles.
  final hasServer = (settings.serverUrl ?? '').isNotEmpty;
  if (hasServer) {
    unawaited(container.read(connectionControllerProvider.notifier).restore());
  }

  runApp(
    UncontrolledProviderScope(
      container: container,
      child: HermesVoiceApp(
        router: buildRouter(
          initialLocation: hasServer ? AppRoutes.voice : AppRoutes.connect,
        ),
      ),
    ),
  );
}
