import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/app/providers.dart';
import 'package:hermes_voice_proxy/core/theme/app_theme.dart';
import 'package:hermes_voice_proxy/features/models/models_screen.dart';
import 'package:hermes_voice_proxy/models/model_catalog.dart';
import 'package:hermes_voice_proxy/models/model_types.dart';
import 'package:hermes_voice_proxy/settings/app_settings.dart';
import 'package:hermes_voice_proxy/settings/settings_controller.dart';
import 'package:hermes_voice_proxy/voice/voice_session.dart';
import 'package:hermes_voice_proxy/voice/voice_session_controller.dart';
import 'package:material_ui/material_ui.dart';

import '../support/fakes_connection.dart';
import '../support/fakes_models.dart';

class _Harness {
  _Harness(this.manager, this.store, this.container);
  final FakeModelManager manager;
  final MemorySettingsStore store;
  final ProviderContainer container;
  AppSettings get settings => container.read(settingsControllerProvider);
}

const _small = [
  ModelSpec(
    id: 'tts-a',
    name: 'Voice A',
    kind: ModelKind.tts,
    runtime: ModelRuntime.sherpaPiper,
    summary: 'A small voice.',
    files: [ModelFile(url: 'u', size: 21000000, sha256: 'x', path: 'a')],
  ),
  ModelSpec(
    id: 'stt-a',
    name: 'Listener A',
    kind: ModelKind.stt,
    runtime: ModelRuntime.sherpaMoonshine,
    summary: 'A small recogniser.',
    files: [ModelFile(url: 'u', size: 132000000, sha256: 'x', path: 'b')],
  ),
  ModelSpec(
    id: 'stt-big',
    name: 'Big Listener',
    kind: ModelKind.stt,
    runtime: ModelRuntime.litertGemma,
    summary: 'A big recogniser.',
    files: [ModelFile(url: 'u', size: 2600000000, sha256: 'x', path: 'c')],
  ),
];

Future<_Harness> _pump(
  WidgetTester tester, {
  List<ModelSpec> catalog = defaultModelCatalog,
  Map<String, ModelStatus>? initial,
  AppSettings settings = const AppSettings(),
  Size size = const Size(360, 640),
  List<Override> extra = const [],
  bool settle = true,
}) async {
  tester.view.physicalSize = size * 2;
  tester.view.devicePixelRatio = 2;
  addTearDown(tester.view.reset);
  final manager = FakeModelManager(catalog, initial: initial);
  final store = MemorySettingsStore(settings);
  late ProviderContainer container;
  await tester.pumpWidget(
    ProviderScope(
      overrides: [
        modelManagerProvider.overrideWithValue(manager),
        settingsStoreProvider.overrideWithValue(store),
        initialSettingsProvider.overrideWithValue(settings),
        ...extra,
      ],
      child: Builder(
        builder: (context) {
          container = ProviderScope.containerOf(context);
          return MaterialApp(
            theme: buildAppTheme(),
            home: const Scaffold(body: ModelsScreen()),
          );
        },
      ),
    ),
  );
  settle ? await tester.pumpAndSettle() : await tester.pump();
  return _Harness(manager, store, container);
}

Future<void> _tapKey(WidgetTester t, String key) async {
  await t.ensureVisible(find.byKey(Key(key)));
  await t.pumpAndSettle();
  await t.tap(find.byKey(Key(key)));
  await t.pumpAndSettle();
}

void main() {
  testWidgets('lists every catalogue model', (t) async {
    await _pump(t);
    expect(find.text('VOICE · HOW HERMES SOUNDS'), findsOneWidget);
    expect(find.byKey(const Key('builtin-tts')), findsOneWidget);
    for (final m in defaultModelCatalog) {
      await t.ensureVisible(find.text(m.name));
      expect(find.text(m.name), findsOneWidget, reason: m.id);
    }
    expect(find.byKey(const Key('builtin-stt')), findsOneWidget);
  });

  testWidgets('Download calls the manager', (t) async {
    final h = await _pump(t, catalog: _small);
    await _tapKey(t, 'model-tts-a-download');
    expect(h.manager.downloads, ['tts-a']);
  });

  testWidgets('big download asks for confirmation', (t) async {
    final h = await _pump(t, catalog: _small);
    await _tapKey(t, 'model-stt-big-download');
    expect(find.textContaining('2.6 GB download. Use Wi-Fi.'), findsOneWidget);
    expect(h.manager.downloads, isEmpty);
    await t.tap(find.byKey(const Key('confirm-action')));
    await t.pumpAndSettle();
    expect(h.manager.downloads, ['stt-big']);
  });

  testWidgets('downloading shows percent and Pause cancels', (t) async {
    final h = await _pump(
      t,
      catalog: _small,
      initial: {
        'stt-a': const ModelStatus(
          phase: ModelPhase.downloading,
          receivedBytes: 55000000,
          totalBytes: 132000000,
        ),
      },
    );
    expect(find.text('42% · 55 of 132 MB'), findsOneWidget);
    await _tapKey(t, 'model-stt-a-pause');
    expect(h.manager.cancels, ['stt-a']);
  });

  testWidgets('paused shows Resume which downloads', (t) async {
    final h = await _pump(
      t,
      catalog: _small,
      initial: {
        'stt-a': const ModelStatus(
          phase: ModelPhase.paused,
          receivedBytes: 55000000,
          totalBytes: 132000000,
        ),
      },
    );
    expect(find.text('Paused · 55 of 132 MB'), findsOneWidget);
    await _tapKey(t, 'model-stt-a-resume');
    expect(h.manager.downloads, ['stt-a']);
  });

  testWidgets('verifying and unpacking show text', (t) async {
    final h = await _pump(
      t,
      catalog: _small,
      initial: {
        'stt-a': const ModelStatus(phase: ModelPhase.verifying),
        'tts-a': const ModelStatus(phase: ModelPhase.unpacking),
      },
      settle: false,
    );
    expect(find.text('Verifying…'), findsOneWidget);
    expect(find.text('Unpacking…'), findsOneWidget);
    expect(h.manager.downloads, isEmpty);
  });

  testWidgets('Use writes the setting and shows In use', (t) async {
    final h = await _pump(
      t,
      catalog: _small,
      initial: {'tts-a': const ModelStatus(phase: ModelPhase.installed)},
    );
    expect(find.text('In use'), findsNWidgets(2)); // both built-in rows
    await _tapKey(t, 'model-tts-a-use');
    expect(h.settings.ttsModelId, 'tts-a');
    expect(h.store.saved.ttsModelId, 'tts-a');
    expect(find.byKey(const Key('model-tts-a-use')), findsNothing);
    expect(find.byKey(const Key('model-tts-a-preview')), findsOneWidget);
    expect(find.text('In use'), findsNWidgets(2));
  });

  testWidgets('deleting the in-use model clears the setting', (t) async {
    final h = await _pump(
      t,
      catalog: _small,
      settings: const AppSettings(ttsModelId: 'tts-a'),
      initial: {'tts-a': const ModelStatus(phase: ModelPhase.installed)},
    );
    await _tapKey(t, 'model-tts-a-delete');
    expect(h.manager.deletes, isEmpty);
    await t.tap(find.byKey(const Key('confirm-action')));
    await t.pumpAndSettle();
    expect(h.manager.deletes, ['tts-a']);
    expect(h.settings.ttsModelId, isNull);
  });

  testWidgets('Preview speaks once', (t) async {
    final fake = _SpeakVoice();
    await _pump(
      t,
      catalog: _small,
      settings: const AppSettings(ttsModelId: 'tts-a'),
      initial: {'tts-a': const ModelStatus(phase: ModelPhase.installed)},
      extra: [voiceSessionControllerProvider.overrideWith(() => fake)],
    );
    await _tapKey(t, 'model-tts-a-preview');
    expect(fake.spoken, hasLength(1));
    expect(fake.spoken.single, startsWith('Hello.'));
  });

  testWidgets('unavailable model shows reason, no Download', (t) async {
    await _pump(t);
    final m = defaultModelCatalog.firstWhere((m) => m.id == ModelIds.lfm3Omni);
    await t.ensureVisible(find.text(m.name));
    expect(find.text('Not available'), findsOneWidget);
    expect(find.text(m.unavailableReason!), findsOneWidget);
    expect(find.byKey(Key('model-${m.id}-download')), findsNothing);
  });

  testWidgets('error text is displayed', (t) async {
    await _pump(
      t,
      catalog: _small,
      initial: {
        'tts-a': const ModelStatus(error: 'No space left on the phone.'),
      },
    );
    expect(find.text('No space left on the phone.'), findsOneWidget);
  });

  testWidgets('built-in rows clear the setting', (t) async {
    final h = await _pump(
      t,
      catalog: _small,
      settings: const AppSettings(ttsModelId: 'tts-a', sttModelId: 'stt-a'),
      initial: {
        'tts-a': const ModelStatus(phase: ModelPhase.installed),
        'stt-a': const ModelStatus(phase: ModelPhase.installed),
      },
    );
    await _tapKey(t, 'builtin-tts');
    expect(h.settings.ttsModelId, isNull);
    await _tapKey(t, 'builtin-stt');
    expect(h.settings.sttModelId, isNull);
  });

  testWidgets('no overflow at 360x640 with mixed states', (t) async {
    await _pump(
      t,
      catalog: _small,
      settings: const AppSettings(ttsModelId: 'tts-a'),
      initial: {
        'tts-a': const ModelStatus(phase: ModelPhase.installed),
        'stt-a': const ModelStatus(
          phase: ModelPhase.paused,
          receivedBytes: 55000000,
          totalBytes: 132000000,
          error: 'The connection dropped. Resume when you are back online.',
        ),
      },
    );
    expect(t.takeException(), isNull);
  });
}

class _SpeakVoice extends VoiceSessionController {
  final List<String> spoken = [];

  @override
  VoiceSessionState build() => const VoiceSessionState();

  @override
  Future<void> speakOnce(String text) async => spoken.add(text);
}
