import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../../app/providers.dart';
import '../../core/theme/tokens.dart';
import '../../core/widgets/app_widgets.dart';
import '../../models/model_types.dart';
import '../../settings/settings_controller.dart';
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

/// On-device voice models: choose, download, pause, delete.
class ModelsScreen extends ConsumerWidget {
  const ModelsScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final manager = ref.watch(modelManagerProvider);
    final statuses = ref.watch(modelStatusesProvider).value ?? manager.statuses;
    final settings = ref.watch(settingsControllerProvider);
    final notifier = ref.read(settingsControllerProvider.notifier);

    List<ModelSpec> of(ModelKind k) =>
        manager.catalog.where((m) => m.kind == k).toList();
    ModelStatus st(String id) => statuses[id] ?? const ModelStatus();
    bool installed(String? id) =>
        id != null && st(id).phase == ModelPhase.installed;

    final ttsBuiltIn = !installed(settings.ttsModelId);
    final sttBuiltIn = !installed(settings.sttModelId);

    Widget card(ModelSpec m, String? selectedId) => _ModelCard(
      spec: m,
      status: st(m.id),
      selected: selectedId == m.id,
      manager: manager,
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
      onPreview: () => ref
          .read(voiceSessionControllerProvider.notifier)
          .speakOnce(_previewLine),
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
  });

  final String label;
  final VoidCallback onPressed;
  final bool primary;
  final bool danger;

  @override
  Widget build(BuildContext context) {
    final color = danger ? AppColors.danger : AppColors.amber;
    return Semantics(
      button: true,
      label: label,
      excludeSemantics: true,
      onTap: onPressed,
      child: GestureDetector(
        behavior: HitTestBehavior.opaque,
        onTap: onPressed,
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
  });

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
            const SizedBox(height: 2),
            Text(spec.summary, style: AppText.caption),
            if (!unavailable || spec.files.isNotEmpty) ...[
              const SizedBox(height: 2),
              Text(meta, style: AppText.caption),
            ] else ...[
              const SizedBox(height: 2),
              Text(spec.languages, style: AppText.caption),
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
            if (buttons.isNotEmpty) ...[
              const SizedBox(height: 12),
              Wrap(spacing: 8, runSpacing: 8, children: buttons),
            ],
          ],
        ),
      ),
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
