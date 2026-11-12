import 'package:material_ui/material_ui.dart';

import '../../core/theme/tokens.dart';
import '../../core/widgets/app_icons.dart';
import '../../core/widgets/app_widgets.dart';

/// On-device models screen. Static in this milestone: every action is
/// disabled and the shell provides the bottom navigation.
class ModelsScreen extends StatelessWidget {
  const ModelsScreen({super.key});

  static const double _disabledOpacity = 0.5;

  @override
  Widget build(BuildContext context) {
    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(20, 24, 20, 24),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const Text('On-device voice', style: AppText.screenTitle),
          const SizedBox(height: 6),
          const Text(
            'Used when the Hermes server has no voice model. Models run on '
            'this phone and work offline.',
            style: _lead,
          ),
          const SizedBox(height: 16),
          const AppCard(
            borderColor: AppColors.teal,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  'Model downloads are not available yet',
                  style: TextStyle(
                    fontFamily: AppFonts.inter,
                    fontSize: 13,
                    fontWeight: FontWeight.w600,
                    color: AppColors.teal,
                  ),
                ),
                SizedBox(height: 4),
                Text(
                  "This build uses Android's built-in speech recognition and "
                  'voice. The models below are placeholders.',
                  style: _noticeBody,
                ),
              ],
            ),
          ),
          const SizedBox(height: 16),
          const _PipelineToggle(),
          const SizedBox(height: 18),
          const _Section(
            title: 'Omni · hears and speaks',
            child: Opacity(
              opacity: _disabledOpacity,
              child: _ModelCard(
                borderColor: AppColors.teal,
                radio: _RadioDot(selected: true, color: AppColors.teal),
                title: TextSpan(text: 'LFM 3 Omni'),
                subtitle: 'Speech in, speech out · [SIZE]',
                trailing: Text(
                  'In use',
                  style: TextStyle(
                    fontFamily: AppFonts.inter,
                    fontSize: 12,
                    fontWeight: FontWeight.w600,
                    color: AppColors.teal,
                  ),
                ),
              ),
            ),
          ),
          const SizedBox(height: 16),
          _Section(
            title: 'Speech recognition · ASR',
            trailing: const ComingSoonTag(),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Opacity(
                  opacity: _disabledOpacity,
                  child: _ModelCard(
                    radio: const _RadioDot(
                      selected: false,
                      color: AppColors.muted,
                    ),
                    title: const TextSpan(
                      text: 'Gemma 3n',
                      children: [
                        TextSpan(
                          text: ' · LiteRT',
                          style: TextStyle(
                            fontWeight: FontWeight.w400,
                            color: AppColors.muted,
                          ),
                        ),
                      ],
                    ),
                    body: const Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        _ProgressTrack(fraction: 0.6),
                        SizedBox(height: 6),
                        Text('Downloading…', style: AppText.caption),
                      ],
                    ),
                    trailing: const CircleIconButton(
                      icon: AppIcon.close,
                      semanticLabel: 'Cancel download',
                      background: Colors.transparent,
                      iconColor: AppColors.text,
                    ),
                  ),
                ),
                const SizedBox(height: 8),
                Opacity(
                  opacity: _disabledOpacity,
                  child: _ModelCard(
                    radio: const _RadioDot(
                      selected: false,
                      color: AppColors.muted,
                    ),
                    title: const TextSpan(text: 'Whisper Small'),
                    subtitle: 'Multilingual · [SIZE]',
                    trailing: const CircleIconButton(
                      icon: AppIcon.download,
                      semanticLabel: 'Download Whisper Small',
                      iconColor: AppColors.amber,
                      background: Colors.transparent,
                    ),
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(height: 16),
          const _Section(
            title: 'Speech output · TTS',
            child: _ModelCard(
              radio: _RadioDot(selected: false, color: AppColors.muted),
              title: TextSpan(text: 'System voice'),
              subtitle: 'Built into the phone · no download',
              trailing: Text(
                'Ready',
                style: TextStyle(
                  fontFamily: AppFonts.inter,
                  fontSize: 12,
                  fontWeight: FontWeight.w600,
                  color: AppColors.muted,
                ),
              ),
            ),
          ),
          const SizedBox(height: 16),
          const Text(
            'Add a model from a file or a Hugging Face link.',
            style: TextStyle(
              fontFamily: AppFonts.inter,
              fontSize: 12,
              height: 1.45,
              color: AppColors.muted,
            ),
          ),
        ],
      ),
    );
  }

  static const TextStyle _lead = TextStyle(
    fontFamily: AppFonts.inter,
    fontSize: 13,
    height: 1.45,
    color: AppColors.muted,
  );

  static const TextStyle _noticeBody = TextStyle(
    fontFamily: AppFonts.inter,
    fontSize: 12,
    height: 1.45,
    color: AppColors.muted,
  );
}

/// Section heading plus content, with an optional trailing widget.
class _Section extends StatelessWidget {
  const _Section({required this.title, required this.child, this.trailing});

  final String title;
  final Widget child;
  final Widget? trailing;

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Row(
          children: [
            Expanded(child: SectionLabel(title)),
            ?trailing,
          ],
        ),
        const SizedBox(height: 8),
        child,
      ],
    );
  }
}

/// One model row. Shows [title] (or [body] when given) with [subtitle],
/// a leading radio dot and a trailing widget.
class _ModelCard extends StatelessWidget {
  const _ModelCard({
    required this.radio,
    required this.title,
    required this.trailing,
    this.subtitle,
    this.body,
    this.borderColor,
  });

  final Widget radio;
  final InlineSpan title;
  final String? subtitle;
  final Widget? body;
  final Widget trailing;
  final Color? borderColor;

  @override
  Widget build(BuildContext context) {
    return AppCard(
      radius: 14,
      borderColor: borderColor,
      child: Row(
        children: [
          radio,
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                Text.rich(
                  TextSpan(
                    style: const TextStyle(
                      fontFamily: AppFonts.inter,
                      fontSize: 15,
                      fontWeight: FontWeight.w600,
                      color: AppColors.text,
                    ),
                    children: [title],
                  ),
                ),
                if (subtitle != null) ...[
                  const SizedBox(height: 2),
                  Text(subtitle!, style: AppText.caption),
                ],
                ?body,
              ],
            ),
          ),
          const SizedBox(width: 12),
          trailing,
        ],
      ),
    );
  }
}

/// Radio indicator: teal-style thick ring when selected, thin ring otherwise.
class _RadioDot extends StatelessWidget {
  const _RadioDot({required this.selected, required this.color});

  final bool selected;
  final Color color;

  @override
  Widget build(BuildContext context) {
    return Container(
      width: 20,
      height: 20,
      decoration: BoxDecoration(
        shape: BoxShape.circle,
        color: selected ? AppColors.background : Colors.transparent,
        border: Border.all(color: color, width: selected ? 6 : 2),
      ),
    );
  }
}

/// Download progress bar.
class _ProgressTrack extends StatelessWidget {
  const _ProgressTrack({required this.fraction});

  final double fraction;

  @override
  Widget build(BuildContext context) {
    return Semantics(
      label: 'Download progress',
      value: '${(fraction * 100).round()}%',
      child: Container(
        height: 4,
        decoration: BoxDecoration(
          color: AppColors.line,
          borderRadius: BorderRadius.circular(2),
        ),
        child: FractionallySizedBox(
          alignment: Alignment.centerLeft,
          widthFactor: fraction,
          child: Container(
            decoration: BoxDecoration(
              color: AppColors.amber,
              borderRadius: BorderRadius.circular(2),
            ),
          ),
        ),
      ),
    );
  }
}

/// Segmented pipeline selector. Non-functional in this milestone.
class _PipelineToggle extends StatelessWidget {
  const _PipelineToggle();

  @override
  Widget build(BuildContext context) {
    return Opacity(
      opacity: ModelsScreen._disabledOpacity,
      child: Container(
        padding: const EdgeInsets.all(4),
        decoration: BoxDecoration(
          color: AppColors.surface,
          borderRadius: BorderRadius.circular(14),
          border: Border.all(color: AppColors.line),
        ),
        child: const Row(
          children: [
            Expanded(
              child: _PipelineSegment(label: 'One omni model', selected: true),
            ),
            SizedBox(width: 4),
            Expanded(
              child: _PipelineSegment(label: 'ASR + TTS pair', selected: false),
            ),
          ],
        ),
      ),
    );
  }
}

class _PipelineSegment extends StatelessWidget {
  const _PipelineSegment({required this.label, required this.selected});

  final String label;
  final bool selected;

  @override
  Widget build(BuildContext context) {
    return Semantics(
      button: true,
      enabled: false,
      toggled: selected,
      label: label,
      excludeSemantics: true,
      child: Container(
        height: 44,
        alignment: Alignment.center,
        decoration: BoxDecoration(
          color: selected ? AppColors.teal : Colors.transparent,
          borderRadius: BorderRadius.circular(10),
        ),
        child: Text(
          label,
          style: TextStyle(
            fontFamily: AppFonts.inter,
            fontSize: 14,
            fontWeight: FontWeight.w600,
            color: selected ? AppColors.onTeal : AppColors.muted,
          ),
        ),
      ),
    );
  }
}
