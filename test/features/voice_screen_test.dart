import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/connection/connection_controller.dart';
import 'package:hermes_voice_proxy/features/voice/voice_screen.dart';
import 'package:hermes_voice_proxy/voice/thinking_narrator.dart';
import 'package:hermes_voice_proxy/voice/voice_route.dart';
import 'package:hermes_voice_proxy/voice/voice_session.dart';
import 'package:hermes_voice_proxy/voice/voice_session_controller.dart';
import 'package:material_ui/material_ui.dart';

import '../support/fakes_voice.dart';

Future<FakeVoiceController> pumpScreen(
  WidgetTester tester,
  VoiceSessionState state, {
  ActiveVoiceRoute route = ActiveVoiceRoute.onDevice,
  ServerConnectionState connection = const ServerConnectionState(
    status: ConnectionStatus.connected,
    serverUrl: 'http://192.168.20.166:8642',
  ),
}) async {
  tester.view.physicalSize = const Size(360, 640);
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.reset);
  final voice = FakeVoiceController(state);
  await tester.pumpWidget(
    ProviderScope(
      overrides: [
        voiceSessionControllerProvider.overrideWith(() => voice),
        activeVoiceRouteProvider.overrideWithValue(route),
        connectionControllerProvider.overrideWith(
          () => FakeConnectionController(connection),
        ),
      ],
      child: const MaterialApp(home: Scaffold(body: VoiceScreen())),
    ),
  );
  await tester.pump(const Duration(milliseconds: 200));
  return voice;
}

Future<void> unmount(WidgetTester tester) =>
    tester.pumpWidget(const SizedBox.shrink());

void main() {
  testWidgets('idle shows Ready', (tester) async {
    await pumpScreen(tester, const VoiceSessionState());
    expect(find.text('Ready'), findsOneWidget);
    expect(find.text('Tap the mic to talk.'), findsOneWidget);
    expect(find.text('192.168.20.166:8642'), findsOneWidget);
    expect(find.text('Connected'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('muted idle shows muted label', (tester) async {
    await pumpScreen(tester, const VoiceSessionState(muted: true));
    expect(find.text('Microphone muted'), findsOneWidget);
  });

  testWidgets('listening shows partial transcript and on-device route', (
    tester,
  ) async {
    await pumpScreen(
      tester,
      const VoiceSessionState(
        phase: VoicePhase.listening,
        level: 0.6,
        partialTranscript: 'what is still open',
      ),
    );
    expect(find.text('Listening'), findsOneWidget);
    expect(find.textContaining('what is still open'), findsOneWidget);
    expect(find.text('ASR'), findsOneWidget);
    expect(find.text('Hermes agent'), findsOneWidget);
    expect(find.text('TTS'), findsOneWidget);
    expect(find.text('On-device voice'), findsOneWidget);
  });

  testWidgets('thinking shows Thinking and elapsed time after 8 s', (
    tester,
  ) async {
    await pumpScreen(
      tester,
      const VoiceSessionState(
        phase: VoicePhase.thinking,
        lastUserText: 'hello',
      ),
    );
    expect(find.text('Thinking'), findsOneWidget);
    expect(find.text('Hermes is working on it.'), findsOneWidget);
    await tester.pump(const Duration(seconds: 9));
    expect(find.textContaining('Hermes is working on it. 9 s'), findsOneWidget);
    await unmount(tester);
  });

  testWidgets('speaking shows Speaking and the reply', (tester) async {
    await pumpScreen(
      tester,
      const VoiceSessionState(
        phase: VoicePhase.speaking,
        lastUserText: 'hello',
        lastReplyText: 'Two items are open.',
      ),
    );
    expect(find.text('Speaking'), findsOneWidget);
    expect(find.textContaining('Two items are open.'), findsOneWidget);
    await tester.pump(const Duration(milliseconds: 700));
    expect(tester.takeException(), isNull);
    await unmount(tester);
  });

  testWidgets('error text is shown instead of the reply', (tester) async {
    await pumpScreen(
      tester,
      const VoiceSessionState(
        lastUserText: 'hello',
        lastReplyText: 'partial reply',
        error: 'The server did not answer in time.',
      ),
    );
    expect(find.text('The server did not answer in time.'), findsOneWidget);
    expect(find.textContaining('partial reply'), findsNothing);
  });

  testWidgets('long text keeps only its tail', (tester) async {
    final long = '${'a' * 300}END';
    await pumpScreen(tester, VoiceSessionState(lastReplyText: long));
    expect(find.textContaining('…'), findsOneWidget);
    expect(find.textContaining('END'), findsOneWidget);
  });

  testWidgets('talk button calls talkPressed', (tester) async {
    final voice = await pumpScreen(tester, const VoiceSessionState());
    await tester.tap(find.byKey(const Key('voice-talk')));
    expect(voice.talkCalls, 1);
  });

  testWidgets('mute button calls toggleMute', (tester) async {
    final voice = await pumpScreen(tester, const VoiceSessionState());
    await tester.tap(find.byKey(const Key('voice-mute')));
    expect(voice.muteCalls, 1);
  });

  testWidgets('end is disabled when idle', (tester) async {
    final voice = await pumpScreen(tester, const VoiceSessionState());
    await tester.tap(find.byKey(const Key('voice-end')));
    expect(voice.endCalls, 0);
  });

  testWidgets('end works when active', (tester) async {
    final voice = await pumpScreen(
      tester,
      const VoiceSessionState(phase: VoicePhase.speaking),
    );
    await tester.tap(find.byKey(const Key('voice-end')));
    expect(voice.endCalls, 1);
    await unmount(tester);
  });

  testWidgets('text-only route shows Text only', (tester) async {
    await pumpScreen(
      tester,
      const VoiceSessionState(),
      route: ActiveVoiceRoute.textOnly,
    );
    expect(find.text('Text only'), findsOneWidget);
    expect(find.text('Keyboard'), findsOneWidget);
  });

  testWidgets('native route shows unsupported note', (tester) async {
    await pumpScreen(
      tester,
      const VoiceSessionState(),
      route: ActiveVoiceRoute.hermesNative,
    );
    expect(find.text('Hermes native voice'), findsOneWidget);
    expect(find.text('Not supported by this build yet.'), findsOneWidget);
  });

  testWidgets('no overflow at 360x640 with long host and long text', (
    tester,
  ) async {
    await pumpScreen(
      tester,
      VoiceSessionState(
        phase: VoicePhase.speaking,
        lastUserText: 'word ' * 80,
        lastReplyText: 'reply ' * 80,
      ),
      route: ActiveVoiceRoute.textOnly,
      connection: ServerConnectionState(
        status: ConnectionStatus.failed,
        serverUrl: 'http://${'very-long-host-name.' * 6}example.com:8642',
      ),
    );
    await tester.pump(const Duration(milliseconds: 500));
    expect(tester.takeException(), isNull);
    await unmount(tester);
  });

  group('thinking activity', () {
    testWidgets('shows headline, steps, reasoning and holding line', (
      tester,
    ) async {
      await pumpScreen(
        tester,
        const VoiceSessionState(
          phase: VoicePhase.thinking,
          holdingLine: 'Still working on it.',
          thinking: ThinkingView(
            headline: 'Running a command',
            steps: [
              ActivityStep(text: 'Searched the web', done: true),
              ActivityStep(text: 'ls -la /tmp'),
            ],
            reasoning: 'I should list the files first.',
          ),
        ),
      );
      expect(find.byKey(const Key('thinking-activity')), findsOneWidget);
      expect(find.text('Running a command'), findsOneWidget);
      expect(find.text('Searched the web'), findsOneWidget);
      expect(find.text('ls -la /tmp'), findsOneWidget);
      expect(find.text('I should list the files first.'), findsOneWidget);
      expect(find.text('“Still working on it.”'), findsOneWidget);
      expect(tester.takeException(), isNull);
      await unmount(tester);
    });

    testWidgets('empty view shows plain Thinking and no steps', (tester) async {
      await pumpScreen(
        tester,
        const VoiceSessionState(phase: VoicePhase.thinking),
      );
      expect(find.text('Thinking'), findsOneWidget);
      expect(find.byIcon(Icons.check), findsNothing);
      expect(find.byType(CircularProgressIndicator), findsNothing);
      await unmount(tester);
    });

    testWidgets('absent while listening', (tester) async {
      await pumpScreen(
        tester,
        const VoiceSessionState(
          phase: VoicePhase.listening,
          thinking: ThinkingView(headline: 'Running a command'),
        ),
      );
      expect(find.byKey(const Key('thinking-activity')), findsNothing);
      expect(find.text('Running a command'), findsNothing);
    });

    testWidgets('no overflow at 360x640 with long content', (tester) async {
      final long = 'a very long step description ' * 6;
      await pumpScreen(
        tester,
        VoiceSessionState(
          phase: VoicePhase.thinking,
          lastUserText: 'word ' * 80,
          holdingLine: long,
          thinking: ThinkingView(
            headline: 'Running a rather long command headline ' * 3,
            steps: [
              for (var i = 0; i < 4; i++)
                ActivityStep(text: '$i $long', done: i < 3),
            ],
            reasoning: 'thinking about things ' * 40,
          ),
        ),
      );
      await tester.pump(const Duration(milliseconds: 500));
      expect(tester.takeException(), isNull);
      await unmount(tester);
    });
  });
}
