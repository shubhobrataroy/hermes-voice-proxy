import 'package:material_ui/material_ui.dart';

import '../../../core/theme/tokens.dart';
import '../../../core/widgets/app_icons.dart';
import '../../../core/widgets/app_widgets.dart';
import '../../../voice/voice_route.dart';

/// "VOICE ROUTE" card: who does the speech work for this session.
class RouteCard extends StatelessWidget {
  const RouteCard({required this.route, super.key});

  final ActiveVoiceRoute route;

  @override
  Widget build(BuildContext context) {
    final spec = _specFor(route);
    return AppCard(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              const SectionLabel('Voice route'),
              const SizedBox(width: 8),
              Flexible(
                child: Text(
                  spec.label,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                    fontFamily: AppFonts.inter,
                    fontSize: 12,
                    fontWeight: FontWeight.w600,
                    color: spec.labelColor,
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 10),
          Wrap(
            spacing: 6,
            runSpacing: 6,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              for (var i = 0; i < spec.chips.length; i++) ...[
                if (i > 0)
                  const AppIconView(
                    AppIcon.arrowRight,
                    size: 14,
                    color: AppColors.muted,
                    strokeWidth: 2,
                  ),
                _Chip(spec.chips[i]),
              ],
            ],
          ),
          const SizedBox(height: 10),
          Text(spec.caption, style: _captionStyle(AppColors.muted)),
          if (spec.warning != null) ...[
            const SizedBox(height: 4),
            Text(spec.warning!, style: _captionStyle(AppColors.danger)),
          ],
        ],
      ),
    );
  }

  static TextStyle _captionStyle(Color color) => TextStyle(
    fontFamily: AppFonts.inter,
    fontSize: 12,
    height: 1.45,
    color: color,
  );
}

class _ChipSpec {
  const _ChipSpec(this.text, this.color);
  final String text;
  final Color color;
}

class _RouteSpec {
  const _RouteSpec({
    required this.label,
    required this.labelColor,
    required this.chips,
    required this.caption,
    this.warning,
  });
  final String label;
  final Color labelColor;
  final List<_ChipSpec> chips;
  final String caption;
  final String? warning;
}

_RouteSpec _specFor(ActiveVoiceRoute route) => switch (route) {
  ActiveVoiceRoute.onDevice => const _RouteSpec(
    label: 'On-device voice',
    labelColor: AppColors.teal,
    chips: [
      _ChipSpec('ASR', AppColors.teal),
      _ChipSpec('Hermes agent', AppColors.amber),
      _ChipSpec('TTS', AppColors.teal),
    ],
    caption:
        'This server has no voice model. Speech is recognised and spoken '
        'on this phone; only text goes to Hermes.',
  ),
  ActiveVoiceRoute.hermesNative => const _RouteSpec(
    label: 'Hermes native voice',
    labelColor: AppColors.amber,
    chips: [
      _ChipSpec('Mic', AppColors.text),
      _ChipSpec('Hermes voice model', AppColors.amber),
      _ChipSpec('Speaker', AppColors.text),
    ],
    caption:
        "Audio streams straight to the server's voice model. On-device "
        'models stay idle.',
    warning: 'Not supported by this build yet.',
  ),
  ActiveVoiceRoute.textOnly => const _RouteSpec(
    label: 'Text only',
    labelColor: AppColors.muted,
    chips: [
      _ChipSpec('Keyboard', AppColors.text),
      _ChipSpec('Hermes agent', AppColors.amber),
      _ChipSpec('Text', AppColors.text),
    ],
    caption:
        'This server has no voice model and the route is set to Always '
        'Hermes. Use the Chat tab, or change the route in Settings.',
  ),
};

class _Chip extends StatelessWidget {
  const _Chip(this.spec);

  final _ChipSpec spec;

  @override
  Widget build(BuildContext context) {
    final bordered = spec.color != AppColors.text;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 6),
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: bordered ? spec.color : AppColors.line),
      ),
      child: Text(
        spec.text,
        style: TextStyle(
          fontFamily: AppFonts.inter,
          fontSize: 12,
          fontWeight: FontWeight.w500,
          color: spec.color,
        ),
      ),
    );
  }
}
