import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../../../core/theme/tokens.dart';
import '../../../voice/voice_session.dart';

const List<double> _listeningShape = [18, 34, 52, 28, 64, 40, 56, 24, 14];
const List<double> _speakingShape = [30, 58, 42, 70, 36, 62, 48, 26, 40];
const double _restHeight = 8;

/// The 216px ring around a 168px disc with nine animated bars.
///
/// A looping controller runs only in the thinking and speaking phases.
class VoiceOrb extends StatefulWidget {
  const VoiceOrb({required this.phase, required this.level, super.key});

  final VoicePhase phase;
  final double level;

  @override
  State<VoiceOrb> createState() => _VoiceOrbState();
}

class _VoiceOrbState extends State<VoiceOrb>
    with SingleTickerProviderStateMixin {
  late final AnimationController _controller = AnimationController(vsync: this);

  @override
  void initState() {
    super.initState();
    _syncAnimation();
  }

  @override
  void didUpdateWidget(VoiceOrb oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.phase != widget.phase) _syncAnimation();
  }

  void _syncAnimation() {
    switch (widget.phase) {
      case VoicePhase.thinking:
        // One bar rises at a time, 150 ms each.
        _controller
          ..duration = const Duration(milliseconds: 150 * 9)
          ..repeat();
      case VoicePhase.speaking:
        _controller
          ..duration = const Duration(milliseconds: 1600)
          ..repeat();
      case VoicePhase.idle:
      case VoicePhase.listening:
        _controller
          ..stop()
          ..value = 0;
    }
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  List<double> _heights() {
    switch (widget.phase) {
      case VoicePhase.listening:
        final gain = 0.25 + 0.75 * widget.level.clamp(0.0, 1.0);
        return [
          for (final s in _listeningShape)
            _restHeight + (s - _restHeight) * gain,
        ];
      case VoicePhase.thinking:
        final active = (_controller.value * 9).floor() % 9;
        return [for (var i = 0; i < 9; i++) i == active ? 16.0 : _restHeight];
      case VoicePhase.speaking:
        return [
          for (var i = 0; i < 9; i++)
            _speakingShape[i] *
                (1 + 0.3 * math.sin(2 * math.pi * _controller.value + i * 0.9)),
        ];
      case VoicePhase.idle:
        return List.filled(9, _restHeight);
    }
  }

  Color get _barColor => switch (widget.phase) {
    VoicePhase.listening || VoicePhase.thinking => AppColors.amber,
    VoicePhase.speaking => AppColors.text,
    VoicePhase.idle => AppColors.muted,
  };

  @override
  Widget build(BuildContext context) {
    return ExcludeSemantics(
      child: Container(
        width: 216,
        height: 216,
        alignment: Alignment.center,
        decoration: BoxDecoration(
          shape: BoxShape.circle,
          border: Border.all(
            color: widget.phase == VoicePhase.listening
                ? AppColors.amber
                : AppColors.line,
          ),
        ),
        child: Container(
          width: 168,
          height: 168,
          alignment: Alignment.center,
          decoration: BoxDecoration(
            shape: BoxShape.circle,
            color: AppColors.surface,
            border: Border.all(color: AppColors.line),
          ),
          child: AnimatedBuilder(
            animation: _controller,
            builder: (context, _) {
              final heights = _heights();
              return Row(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.center,
                children: [
                  for (var i = 0; i < heights.length; i++) ...[
                    if (i > 0) const SizedBox(width: 6),
                    AnimatedContainer(
                      duration: const Duration(milliseconds: 120),
                      curve: Curves.easeOut,
                      width: 5,
                      height: heights[i],
                      decoration: BoxDecoration(
                        borderRadius: BorderRadius.circular(3),
                        color: _barColor,
                      ),
                    ),
                  ],
                ],
              );
            },
          ),
        ),
      ),
    );
  }
}
