import 'dart:async';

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
import 'package:hermes_voice_proxy/voice/engines/lfm3_engines.dart';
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
  _omniTests();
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
    const m = ModelSpec(
      id: 'gone',
      name: 'Gone Voice',
      kind: ModelKind.tts,
      runtime: ModelRuntime.none,
      summary: 'Not in this build.',
      unavailableReason: 'Not in this build yet.',
    );
    await _pump(t, catalog: const [m]);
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

const _base = ModelIds.lfm3Omni;
const _voice = ModelIds.lfm3OmniVoice;
const _done = ModelStatus(phase: ModelPhase.installed);

void _omniTests() {
  testWidgets('omni section shows combined size and no duplicates', (t) async {
    await _pump(
      t,
      extra: [freeSpaceProvider.overrideWithValue(() => 12400000000)],
    );
    final specs = defaultModelCatalog
        .where((m) => m.id == _base || m.id == _voice)
        .toList();
    final total = specs.fold(0, (a, m) => a + m.downloadBytes);
    expect(find.text('ONE MODEL FOR LISTENING AND SPEAKING'), findsOneWidget);
    expect(find.text('Both parts: ${formatBytes(total)}'), findsOneWidget);
    expect(find.text('LFM3 Omni 2B'), findsOneWidget);
    expect(find.text('LFM3 Omni 2B voice'), findsOneWidget);
    expect(find.text('12.4 GB free on this phone'), findsOneWidget);
    expect(
      find.text('Download 3.2 GB, plus about 5.2 GB written on first use.'),
      findsWidgets,
    );
    expect(find.text('Recommended'), findsOneWidget);
  });

  testWidgets('download both starts missing parts in order', (t) async {
    final h = await _pump(t);
    await _tapKey(t, 'lfm3-omni-download-both');
    await t.tap(find.byKey(const Key('confirm-action')));
    await t.pumpAndSettle();
    expect(h.manager.downloads, [_base, _voice]);
  });

  testWidgets('download both hidden when both installed', (t) async {
    await _pump(t, initial: {_base: _done, _voice: _done});
    expect(find.byKey(const Key('lfm3-omni-download-both')), findsNothing);
  });

  testWidgets('use both is disabled until both are installed', (t) async {
    final h = await _pump(t, initial: {_base: _done});
    await _tapKey(t, 'lfm3-omni-use-both');
    expect(h.settings.sttModelId, isNull);
    expect(h.settings.ttsModelId, isNull);
    h.manager.setStatus(_voice, _done);
    await t.pumpAndSettle();
    await _tapKey(t, 'lfm3-omni-use-both');
    expect(h.settings.sttModelId, _base);
    expect(h.settings.ttsModelId, _voice);
  });

  testWidgets('voice entry says what it needs when the base is missing', (
    t,
  ) async {
    final h = await _pump(t, initial: {_voice: _done});
    const reason = 'Needs LFM3 Omni 2B, which is not downloaded.';
    await t.ensureVisible(find.text(reason));
    expect(find.text(reason), findsOneWidget);
    await _tapKey(t, 'model-$_voice-use');
    expect(h.settings.ttsModelId, isNull);
  });

  Future<void> speed(WidgetTester t, double? rtf) => _pump(
    t,
    initial: {_base: _done, _voice: _done},
    extra: [
      lfm3SpeedProvider.overrideWith(
        (ref) async =>
            rtf == null ? null : Lfm3Speed(rtf: rtf, depthAccel: 'gpu16'),
      ),
    ],
  );

  testWidgets('speed line: not measured', (t) async {
    await speed(t, null);
    expect(
      find.text('Speed on this phone has not been measured yet. Tap Test.'),
      findsOneWidget,
    );
  });

  testWidgets('speed line: keeps up', (t) async {
    await speed(t, 0.8);
    expect(
      find.text(
        'On this phone: 0.80 s of work per second of speech. Keeps up with '
        'real time.',
      ),
      findsOneWidget,
    );
  });

  testWidgets('speed line: slower than real time', (t) async {
    await speed(t, 1.42);
    expect(find.textContaining('1.42 s of work per second'), findsOneWidget);
    expect(find.textContaining('slower than real time'), findsOneWidget);
    expect(find.textContaining('Piper is the recommended'), findsOneWidget);
  });

  testWidgets('Test runs the benchmark and shows the result', (t) async {
    final gate = Completer<Map<String, Object?>>();
    await _pump(
      t,
      initial: {_base: _done, _voice: _done},
      extra: [
        lfm3SpeedProvider.overrideWith((ref) async => null),
        lfm3VoiceBenchmarkProvider.overrideWithValue(() => gate.future),
      ],
    );
    await t.ensureVisible(find.byKey(const Key('model-$_voice-test')));
    await t.tap(find.byKey(const Key('model-$_voice-test')));
    await t.pump();
    expect(find.text('Testing…'), findsOneWidget);
    gate.complete({
      'gpu16': {'rtf': 1.42},
      'cpu': {'error': 'no delegate'},
      'chosen': 'gpu16',
    });
    await t.pumpAndSettle();
    expect(
      t.widget<Text>(find.byKey(const Key('lfm3-benchmark-result'))).data,
      'Depth decoder on GPU: 1.42 s per second of speech.\n'
      'CPU: could not run (no delegate).\nUsing GPU.',
    );
  });
}

class _SpeakVoice extends VoiceSessionController {
  final List<String> spoken = [];

  @override
  VoiceSessionState build() => const VoiceSessionState();

  @override
  Future<void> speakOnce(String text) async => spoken.add(text);
}
