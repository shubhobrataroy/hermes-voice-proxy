import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../../app/providers.dart';
import '../../core/theme/tokens.dart';
import '../../core/widgets/app_widgets.dart';
import '../../models/model_catalog.dart';
import '../../models/model_types.dart';
import '../../settings/settings_controller.dart';
import '../../voice/engines/lfm3_engines.dart';
import '../../voice/voice_session_controller.dart';

const String _previewLine =
    'Hello. This is how I will sound when I read replies to you.';

/// Bytes above which a download asks for confirmation first.
const int _bigDownloadBytes = 500 * 1000 * 1000;

/// "21 MB" / "2.6 GB" (decimal units).
String formatBytes(int bytes) {
  if (bytes >= 1000 * 1000 * 1000) {
    return '${(bytes / 1e9).toStringAsFixed(1)} GB';
  }
  if (bytes >= 1000 * 1000) return '${(bytes / 1e6).round()} MB';
  if (bytes >= 1000) return '${(bytes / 1e3).round()} KB';
  return '$bytes B';
}

/// How fast LFM3 Omni's voice runs on this phone, once measured.
final lfm3SpeedProvider = FutureProvider.autoDispose<Lfm3Speed?>((ref) async {
  final paths = lfm3VoicePaths(ref.watch(modelManagerProvider));
  if (paths == null) return null;
  return Lfm3Speed.read(paths.workDir);
});

/// Runs the LFM3 voice speed test. Override in tests.
final lfm3VoiceBenchmarkProvider =
    Provider<Future<Map<String, Object?>> Function()>((ref) {
      final manager = ref.watch(modelManagerProvider);
      return () async {
        final paths = lfm3VoicePaths(manager);
        final spec = manager.spec(ModelIds.lfm3OmniVoice);
        if (paths == null || spec == null) {
          throw StateError('LFM3 Omni is not fully downloaded.');
        }
        final engine = Lfm3TextToSpeech(spec: spec, paths: paths);
        try {
          return await engine.benchmark();
        } finally {
          await engine.dispose();
        }
      };
    });

/// "First sound after 1.2 s." after previewing the LFM3 voice.
final lfm3PreviewNoteProvider = NotifierProvider<ValueCell<String?>, String?>(
  () => ValueCell<String?>(null),
);

const _omniIds = [ModelIds.lfm3Omni, ModelIds.lfm3OmniVoice];

/// "Depth decoder on GPU: 1.42 s per second of speech.\nOn CPU: 1.80.\n..."
String describeLfm3Benchmark(Map<String, Object?> r) {
  String part(String key, String label, {required bool first}) {
    final v = r[key];
    if (v is! Map) return '${first ? '' : 'On '}$label: not run.';
    if (v['error'] != null) return '$label: could not run (${v['error']}).';
    final rtf = (v['rtf'] as num?)?.toDouble();
    if (rtf == null) return '$label: no result.';
    return first
        ? 'Depth decoder on $label: ${rtf.toStringAsFixed(2)} s per second '
              'of speech.'
        : 'On $label: ${rtf.toStringAsFixed(2)}.';
  }

  final lines = [
    part('gpu16', 'GPU', first: true),
    part('cpu', 'CPU', first: false),
  ];
  final chosen = r['chosen'];
  if (chosen == 'gpu16') lines.add('Using GPU.');
  if (chosen == 'cpu') lines.add('Using CPU.');
  return lines.join('\n');
}

/// On-device voice models: choose, download, pause, delete.
class ModelsScreen extends ConsumerWidget {
  const ModelsScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final manager = ref.watch(modelManagerProvider);
    final statuses = ref.watch(modelStatusesProvider).value ?? manager.statuses;
    final settings = ref.watch(settingsControllerProvider);
    final notifier = ref.read(settingsControllerProvider.notifier);

    final omniSpecs = [
      for (final id in _omniIds)
        if (manager.spec(id) != null) manager.spec(id)!,
    ];
    final hasOmni = omniSpecs.length == _omniIds.length;
    List<ModelSpec> of(ModelKind k) => manager.catalog
        .where((m) => m.kind == k && !(hasOmni && _omniIds.contains(m.id)))
        .toList();
    ModelStatus st(String id) => statuses[id] ?? const ModelStatus();
    bool installed(String? id) =>
        id != null && st(id).phase == ModelPhase.installed;

    final freeSpace = _knownFreeSpace(ref.watch(freeSpaceProvider)());
    final ttsBuiltIn = !installed(settings.ttsModelId);
    final sttBuiltIn = !installed(settings.sttModelId);

    String? blockedReason(ModelSpec m) {
      final missing = [
        for (final id in m.requires)
          if (!installed(id)) manager.spec(id)?.name ?? id,
      ];
      if (missing.isEmpty) return null;
      return 'Needs ${missing.join(' and ')}, which is not downloaded.';
    }

    Future<void> preview(ModelSpec m) async {
      await ref
          .read(voiceSessionControllerProvider.notifier)
          .speakOnce(_previewLine);
      if (m.runtime != ModelRuntime.litertLfm3Voice) return;
      final tts = ref.read(textToSpeechProvider);
      if (tts is! Lfm3TextToSpeech) return;
      final ms = tts.lastStats['first_sound_ms'];
      if (ms is num) {
        ref
            .read(lfm3PreviewNoteProvider.notifier)
            .set('First sound after ${(ms / 1000).toStringAsFixed(1)} s.');
      }
    }

    Widget card(ModelSpec m, String? selectedId) => _ModelCard(
      spec: m,
      status: st(m.id),
      selected: selectedId == m.id,
      manager: manager,
      blockedReason: blockedReason(m),
      recommended: m.id == ModelIds.piperLessac,
      footer: m.runtime == ModelRuntime.litertLfm3Voice
          ? _Lfm3VoicePanel(spec: m, manager: manager)
          : null,
      onUse: () => notifier.update(
        (s) => m.kind == ModelKind.tts
            ? s.copyWith(ttsModelId: m.id)
            : s.copyWith(sttModelId: m.id),
      ),
      onDeleted: () {
        if (selectedId != m.id) return;
        notifier.update(
          (s) => m.kind == ModelKind.tts
              ? s.copyWith(clearTtsModelId: true)
              : s.copyWith(clearSttModelId: true),
        );
      },
      onPreview: () => unawaited(preview(m)),
      onTest: () {
        final dir = manager.installedPath(m.id);
        if (dir == null) return;
        final result = ref.read(recogniserTestProvider)(m, dir);
        showDialog<void>(
          context: context,
          builder: (context) => AlertDialog(
            title: Text('Test ${m.name}'),
            content: FutureBuilder<String>(
              future: result,
              builder: (context, snap) => Text(
                snap.hasError
                    ? 'The test failed: ${snap.error}'
                    : snap.data ??
                          'Transcribing a short sample recording… The first '
                              'run also loads the model.',
                key: const Key('recogniser-test-result'),
              ),
            ),
            actions: [
              TextButton(
                onPressed: () => Navigator.of(context).pop(),
                child: const Text('Close'),
              ),
            ],
          ),
        );
      },
    );

    return Material(
      type: MaterialType.transparency,
      child: SingleChildScrollView(
        padding: const EdgeInsets.fromLTRB(20, 24, 20, 24),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            const Text('On-device voice', style: AppText.screenTitle),
            const SizedBox(height: 6),
            const Text(
              'Used when the Hermes server has no voice model. Models run on '
              'this phone and work offline.',
              style: AppText.bodyMuted,
            ),
            if (freeSpace != null) ...[
              const SizedBox(height: 6),
              Text(
                '${formatBytes(freeSpace)} free on this phone',
                key: const Key('free-space'),
                style: AppText.caption,
              ),
            ],
            if (hasOmni) ...[
              const SizedBox(height: 18),
              const SectionLabel('One model for listening and speaking'),
              const SizedBox(height: 8),
              _OmniCard(
                specs: omniSpecs,
                statuses: statuses,
                selected:
                    settings.sttModelId == ModelIds.lfm3Omni &&
                    settings.ttsModelId == ModelIds.lfm3OmniVoice,
                onUseBoth: () => notifier.update(
                  (s) => s.copyWith(
                    sttModelId: ModelIds.lfm3Omni,
                    ttsModelId: ModelIds.lfm3OmniVoice,
                  ),
                ),
                manager: manager,
              ),
              for (final m in omniSpecs) ...[
                const SizedBox(height: 8),
                card(
                  m,
                  m.kind == ModelKind.tts
                      ? settings.ttsModelId
                      : settings.sttModelId,
                ),
              ],
            ],
            const SizedBox(height: 18),
            const SectionLabel('Voice · how Hermes sounds'),
            const SizedBox(height: 8),
            _BuiltInRow(
              key: const Key('builtin-tts'),
              title: 'Phone voice',
              caption: 'Built in, no download. Sounds robotic.',
              selected: ttsBuiltIn,
              onTap: () =>
                  notifier.update((s) => s.copyWith(clearTtsModelId: true)),
            ),
            for (final m in of(ModelKind.tts)) ...[
              const SizedBox(height: 8),
              card(m, settings.ttsModelId),
            ],
            const SizedBox(height: 18),
            const SectionLabel('Listening · speech to text'),
            const SizedBox(height: 8),
            _BuiltInRow(
              key: const Key('builtin-stt'),
              title: 'Phone speech recognition',
              caption: 'Built in, no download.',
              selected: sttBuiltIn,
              onTap: () =>
                  notifier.update((s) => s.copyWith(clearSttModelId: true)),
            ),
            for (final m in of(ModelKind.stt)) ...[
              const SizedBox(height: 8),
              card(m, settings.sttModelId),
            ],
            const SizedBox(height: 18),
            const SectionLabel('Omni · hears and speaks'),
            const SizedBox(height: 8),
            for (final m in of(ModelKind.omni)) ...[
              card(m, null),
              const SizedBox(height: 8),
            ],
          ],
        ),
      ),
    );
  }
}

int? _knownFreeSpace(int? bytes) =>
    bytes == null || bytes >= (1 << 50) ? null : bytes;

/// "Download 3.2 GB, plus about 5.2 GB written on first use."
String _storageLine(int download, int working) =>
    'Download ${formatBytes(download)}, plus about ${formatBytes(working)} '
    'written on first use.';

const TextStyle _titleStyle = TextStyle(
  fontFamily: AppFonts.inter,
  fontSize: 15,
  fontWeight: FontWeight.w600,
  color: AppColors.text,
);

class _BuiltInRow extends StatelessWidget {
  const _BuiltInRow({
    required this.title,
    required this.caption,
    required this.selected,
    required this.onTap,
    super.key,
  });

  final String title;
  final String caption;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) => Semantics(
    button: true,
    selected: selected,
    label: '$title. $caption',
    onTap: onTap,
    excludeSemantics: true,
    child: GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: onTap,
      child: AppCard(
        radius: 14,
        borderColor: selected ? AppColors.teal : null,
        child: Row(
          children: [
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(title, style: _titleStyle),
                  const SizedBox(height: 2),
                  Text(caption, style: AppText.caption),
                ],
              ),
            ),
            const SizedBox(width: 12),
            _Tag(
              selected ? 'In use' : 'Use',
              color: selected ? AppColors.teal : AppColors.muted,
            ),
          ],
        ),
      ),
    ),
  );
}

class _Tag extends StatelessWidget {
  const _Tag(this.text, {required this.color});
  final String text;
  final Color color;

  @override
  Widget build(BuildContext context) => Text(
    text,
    style: TextStyle(
      fontFamily: AppFonts.inter,
      fontSize: 12,
      fontWeight: FontWeight.w600,
      color: color,
    ),
  );
}

class _SmallButton extends StatelessWidget {
  const _SmallButton({
    required this.label,
    required this.onPressed,
    super.key,
    this.primary = false,
    this.danger = false,
    this.enabled = true,
  });

  final String label;
  final VoidCallback onPressed;
  final bool primary;
  final bool danger;
  final bool enabled;

  @override
  Widget build(BuildContext context) {
    final color = danger ? AppColors.danger : AppColors.amber;
    return Semantics(
      button: true,
      enabled: enabled,
      label: label,
      excludeSemantics: true,
      onTap: enabled ? onPressed : null,
      child: GestureDetector(
        behavior: HitTestBehavior.opaque,
        onTap: enabled ? onPressed : null,
        child: Opacity(
          opacity: enabled ? 1 : 0.45,
          child: Container(
            constraints: const BoxConstraints(minHeight: 44, minWidth: 44),
            padding: const EdgeInsets.symmetric(horizontal: 16),
            alignment: Alignment.center,
            decoration: BoxDecoration(
              color: primary ? AppColors.amber : null,
              borderRadius: BorderRadius.circular(12),
              border: Border.all(color: primary ? AppColors.amber : color),
            ),
            child: Text(
              label,
              style: TextStyle(
                fontFamily: AppFonts.inter,
                fontSize: 14,
                fontWeight: FontWeight.w600,
                color: primary ? AppColors.onAmber : color,
              ),
            ),
          ),
        ),
      ),
    );
  }
}

class _ModelCard extends StatelessWidget {
  const _ModelCard({
    required this.spec,
    required this.status,
    required this.selected,
    required this.manager,
    required this.onUse,
    required this.onDeleted,
    required this.onPreview,
    required this.onTest,
    this.blockedReason,
    this.recommended = false,
    this.footer,
  });

  final String? blockedReason;
  final bool recommended;
  final Widget? footer;
  final ModelSpec spec;
  final ModelStatus status;
  final bool selected;
  final ModelManager manager;
  final VoidCallback onUse;
  final VoidCallback onDeleted;
  final VoidCallback onPreview;
  final VoidCallback onTest;

  String get _id => spec.id;

  Future<void> _download(BuildContext context) async {
    if (spec.downloadBytes > _bigDownloadBytes) {
      final ok = await _confirm(
        context,
        title: 'Download ${spec.name}?',
        body:
            'This is a ${formatBytes(spec.downloadBytes)} download. Use Wi-Fi.',
        action: 'Download',
      );
      if (!ok) return;
    }
    manager.download(_id);
  }

  Future<void> _delete(BuildContext context) async {
    final ok = await _confirm(
      context,
      title: 'Delete ${spec.name}?',
      body: 'You can download it again later.',
      action: 'Delete',
    );
    if (!ok) return;
    onDeleted();
    manager.delete(_id);
  }

  @override
  Widget build(BuildContext context) {
    final unavailable = spec.unavailableReason != null;
    final total = status.totalBytes > 0
        ? status.totalBytes
        : spec.downloadBytes;
    final amounts = total >= 1e9
        ? '${(status.receivedBytes / 1e9).toStringAsFixed(1)} of ${formatBytes(total)}'
        : '${(status.receivedBytes / 1e6).round()} of ${formatBytes(total)}';
    final pct = '${(status.progress * 100).round()}%';

    Widget? progress;
    String? line;
    final buttons = <Widget>[];
    Widget? tag;

    if (unavailable) {
      tag = const _Tag('Not available', color: AppColors.muted);
    } else {
      switch (status.phase) {
        case ModelPhase.notInstalled:
          buttons.add(
            _SmallButton(
              key: Key('model-$_id-download'),
              label: 'Download',
              primary: true,
              onPressed: () => _download(context),
            ),
          );
        case ModelPhase.downloading:
          progress = _Progress(fraction: status.progress);
          line = '$pct · $amounts';
          buttons.add(
            _SmallButton(
              key: Key('model-$_id-pause'),
              label: 'Pause',
              onPressed: () => manager.cancel(_id),
            ),
          );
        case ModelPhase.verifying:
          progress = const _Progress(fraction: null);
          line = 'Verifying…';
        case ModelPhase.unpacking:
          progress = const _Progress(fraction: null);
          line = 'Unpacking…';
        case ModelPhase.paused:
          progress = _Progress(fraction: status.progress);
          line = 'Paused · $amounts';
          buttons.addAll([
            _SmallButton(
              key: Key('model-$_id-resume'),
              label: 'Resume',
              primary: true,
              onPressed: () => _download(context),
            ),
            _SmallButton(
              key: Key('model-$_id-delete'),
              label: 'Delete',
              danger: true,
              onPressed: () => _delete(context),
            ),
          ]);
        case ModelPhase.installed:
          tag = selected
              ? const _Tag('In use', color: AppColors.teal)
              : const _Tag('Installed', color: AppColors.muted);
          if (!selected) {
            buttons.add(
              _SmallButton(
                key: Key('model-$_id-use'),
                label: 'Use',
                primary: true,
                enabled: blockedReason == null,
                onPressed: onUse,
              ),
            );
          }
          if (selected && spec.kind == ModelKind.tts) {
            buttons.add(
              _SmallButton(
                key: Key('model-$_id-preview'),
                label: 'Preview',
                onPressed: onPreview,
              ),
            );
          }
          if (spec.kind == ModelKind.stt) {
            buttons.add(
              _SmallButton(
                key: Key('model-$_id-test'),
                label: 'Test',
                onPressed: onTest,
              ),
            );
          }
          buttons.add(
            _SmallButton(
              key: Key('model-$_id-delete'),
              label: 'Delete',
              danger: true,
              onPressed: () => _delete(context),
            ),
          );
      }
    }

    final meta = '${spec.languages} · ${formatBytes(spec.downloadBytes)}';

    return Opacity(
      opacity: unavailable ? 0.6 : 1,
      child: AppCard(
        radius: 14,
        borderColor: selected && !unavailable ? AppColors.teal : null,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Expanded(child: Text(spec.name, style: _titleStyle)),
                if (tag != null) ...[const SizedBox(width: 8), tag],
              ],
            ),
            if (recommended) ...[
              const SizedBox(height: 2),
              const _Tag('Recommended', color: AppColors.teal),
            ],
            const SizedBox(height: 2),
            Text(spec.summary, style: AppText.caption),
            if (!unavailable || spec.files.isNotEmpty) ...[
              const SizedBox(height: 2),
              Text(meta, style: AppText.caption),
            ] else ...[
              const SizedBox(height: 2),
              Text(spec.languages, style: AppText.caption),
            ],
            if (spec.workingBytes > 0 &&
                !unavailable &&
                status.phase != ModelPhase.installed) ...[
              const SizedBox(height: 2),
              Text(
                _storageLine(spec.downloadBytes, spec.workingBytes),
                key: Key('model-$_id-storage'),
                style: AppText.caption,
              ),
            ],
            if (spec.note != null) ...[
              const SizedBox(height: 4),
              Text(spec.note!, style: AppText.caption),
            ],
            if (unavailable) ...[
              const SizedBox(height: 8),
              Text(spec.unavailableReason!, style: AppText.caption),
            ],
            if (progress != null) ...[const SizedBox(height: 10), progress],
            if (line != null) ...[
              const SizedBox(height: 6),
              Text(line, style: AppText.caption),
            ],
            if (status.error != null && !unavailable) ...[
              const SizedBox(height: 6),
              Text(
                status.error!,
                style: AppText.caption.copyWith(color: AppColors.amber),
              ),
            ],
            if (blockedReason != null &&
                !unavailable &&
                status.phase == ModelPhase.installed) ...[
              const SizedBox(height: 6),
              Text(
                blockedReason!,
                key: Key('model-$_id-requires'),
                style: AppText.caption.copyWith(color: AppColors.amber),
              ),
            ],
            if (buttons.isNotEmpty) ...[
              const SizedBox(height: 12),
              Wrap(spacing: 8, runSpacing: 8, children: buttons),
            ],
            ?footer,
          ],
        ),
      ),
    );
  }
}

/// The summary card for LFM3 Omni: both parts, one download, one switch.
class _OmniCard extends StatelessWidget {
  const _OmniCard({
    required this.specs,
    required this.statuses,
    required this.selected,
    required this.onUseBoth,
    required this.manager,
  });

  final List<ModelSpec> specs;
  final Map<String, ModelStatus> statuses;
  final bool selected;
  final VoidCallback onUseBoth;
  final ModelManager manager;

  ModelPhase _phase(ModelSpec m) =>
      (statuses[m.id] ?? const ModelStatus()).phase;

  @override
  Widget build(BuildContext context) {
    final total = specs.fold(0, (a, m) => a + m.downloadBytes);
    final working = specs.fold(0, (a, m) => a + m.workingBytes);
    final allInstalled = specs.every((m) => _phase(m) == ModelPhase.installed);
    final toFetch = [
      for (final m in specs)
        if (m.available &&
            (_phase(m) == ModelPhase.notInstalled ||
                _phase(m) == ModelPhase.paused))
          m,
    ];
    final remaining = toFetch.fold(0, (a, m) => a + m.downloadBytes);

    Future<void> downloadBoth() async {
      if (remaining > _bigDownloadBytes) {
        final ok = await _confirm(
          context,
          title: 'Download LFM3 Omni?',
          body: 'This is a ${formatBytes(remaining)} download. Use Wi-Fi.',
          action: 'Download',
        );
        if (!ok) return;
      }
      for (final m in toFetch) {
        unawaited(manager.download(m.id));
      }
    }

    return AppCard(
      radius: 14,
      borderColor: selected ? AppColors.teal : null,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              const Expanded(
                child: Text('LFM3 Omni, both parts', style: _titleStyle),
              ),
              if (selected) const _Tag('In use', color: AppColors.teal),
            ],
          ),
          const SizedBox(height: 2),
          const Text(
            'One model hears you and speaks the replies. English only.',
            style: AppText.caption,
          ),
          const SizedBox(height: 2),
          Text(
            'Both parts: ${formatBytes(total)}',
            key: const Key('lfm3-omni-total'),
            style: AppText.caption,
          ),
          if (working > 0 && !allInstalled) ...[
            const SizedBox(height: 2),
            Text(
              _storageLine(total, working),
              key: const Key('lfm3-omni-storage'),
              style: AppText.caption,
            ),
          ],
          const SizedBox(height: 12),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              if (!allInstalled)
                _SmallButton(
                  key: const Key('lfm3-omni-download-both'),
                  label: 'Download both',
                  primary: true,
                  enabled: toFetch.isNotEmpty,
                  onPressed: downloadBoth,
                ),
              _SmallButton(
                key: const Key('lfm3-omni-use-both'),
                label: selected ? 'In use' : 'Use both',
                primary: !selected,
                enabled: allInstalled && !selected,
                onPressed: onUseBoth,
              ),
            ],
          ),
        ],
      ),
    );
  }
}

/// Speed line and Test button under the LFM3 voice card.
class _Lfm3VoicePanel extends ConsumerStatefulWidget {
  const _Lfm3VoicePanel({required this.spec, required this.manager});
  final ModelSpec spec;
  final ModelManager manager;

  @override
  ConsumerState<_Lfm3VoicePanel> createState() => _Lfm3VoicePanelState();
}

class _Lfm3VoicePanelState extends ConsumerState<_Lfm3VoicePanel> {
  bool _running = false;
  String? _result;

  Future<void> _test() async {
    setState(() {
      _running = true;
      _result = null;
    });
    String text;
    try {
      text = describeLfm3Benchmark(
        await ref.read(lfm3VoiceBenchmarkProvider)(),
      );
    } on Object catch (e) {
      text = 'The test failed: $e';
    }
    if (!mounted) return;
    ref.invalidate(lfm3SpeedProvider);
    setState(() {
      _running = false;
      _result = text;
    });
  }

  @override
  Widget build(BuildContext context) {
    if (lfm3VoicePaths(widget.manager) == null) return const SizedBox.shrink();
    final speed = ref.watch(lfm3SpeedProvider);
    final preview = ref.watch(lfm3PreviewNoteProvider);
    final id = widget.spec.id;

    String? speedText;
    if (speed.hasValue) {
      final v = speed.value;
      if (v == null) {
        speedText = 'Speed on this phone has not been measured yet. Tap Test.';
      } else {
        final rtf = v.rtf.toStringAsFixed(2);
        speedText = v.keepsUp
            ? 'On this phone: $rtf s of work per second of speech. Keeps up '
                  'with real time.'
            : 'On this phone: $rtf s of work per second of speech, slower '
                  'than real time. Each sentence is held back before it '
                  'plays so it does not pause in the middle; expect a wait '
                  'before every sentence. Piper is the recommended voice on '
                  'this phone.';
      }
    }

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        if (speedText != null) ...[
          const SizedBox(height: 8),
          Text(speedText, key: const Key('lfm3-speed'), style: AppText.caption),
        ],
        if (preview != null) ...[
          const SizedBox(height: 4),
          Text(
            preview,
            key: const Key('lfm3-first-sound'),
            style: AppText.caption,
          ),
        ],
        const SizedBox(height: 12),
        Wrap(
          spacing: 8,
          runSpacing: 8,
          children: [
            _SmallButton(
              key: Key('model-$id-test'),
              label: _running ? 'Testing…' : 'Test',
              enabled: !_running,
              onPressed: _test,
            ),
          ],
        ),
        if (_running) ...[
          const SizedBox(height: 10),
          const _Progress(fraction: null),
          const SizedBox(height: 6),
          const Text(
            'Measuring speed. This can take a minute.',
            style: AppText.caption,
          ),
        ],
        if (_result != null) ...[
          const SizedBox(height: 8),
          Text(
            _result!,
            key: const Key('lfm3-benchmark-result'),
            style: AppText.caption,
          ),
        ],
      ],
    );
  }
}

Future<bool> _confirm(
  BuildContext context, {
  required String title,
  required String body,
  required String action,
}) async {
  final result = await showDialog<bool>(
    context: context,
    builder: (ctx) => AlertDialog(
      backgroundColor: AppColors.surface,
      title: Text(title, style: _titleStyle),
      content: Text(body, style: AppText.bodyMuted),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(ctx).pop(false),
          child: const Text('Cancel'),
        ),
        TextButton(
          key: const Key('confirm-action'),
          onPressed: () => Navigator.of(ctx).pop(true),
          child: Text(action),
        ),
      ],
    ),
  );
  return result ?? false;
}

/// Determinate (fraction given) or indeterminate progress bar.
class _Progress extends StatelessWidget {
  const _Progress({required this.fraction});

  final double? fraction;

  @override
  Widget build(BuildContext context) => Semantics(
    label: 'Download progress',
    value: fraction == null ? null : '${(fraction! * 100).round()}%',
    child: ClipRRect(
      borderRadius: BorderRadius.circular(2),
      child: LinearProgressIndicator(
        value: fraction,
        minHeight: 4,
        backgroundColor: AppColors.line,
        color: AppColors.amber,
      ),
    ),
  );
}
