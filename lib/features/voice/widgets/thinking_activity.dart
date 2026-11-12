import 'package:material_ui/material_ui.dart';

import '../../../core/theme/tokens.dart';
import '../../../voice/thinking_narrator.dart';

/// Compact "what is the agent doing" block shown while Hermes is thinking.
class ThinkingActivity extends StatelessWidget {
  const ThinkingActivity({
    required this.view,
    required this.holdingLine,
    super.key,
  });

  final ThinkingView view;
  final String holdingLine;

  @override
  Widget build(BuildContext context) {
    final steps = view.steps.length > 4
        ? view.steps.sublist(view.steps.length - 4)
        : view.steps;
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        for (final s in steps)
          Padding(
            padding: const EdgeInsets.only(bottom: 6),
            child: Row(
              children: [
                SizedBox(
                  width: 16,
                  height: 16,
                  child: Center(
                    child: s.done
                        ? const Icon(
                            Icons.check,
                            size: 14,
                            color: AppColors.amber,
                          )
                        : const SizedBox(
                            width: 10,
                            height: 10,
                            child: CircularProgressIndicator(
                              strokeWidth: 1.5,
                              color: AppColors.amber,
                            ),
                          ),
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: Text(
                    s.text,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(
                      fontFamily: AppFonts.inter,
                      fontSize: 13,
                      color: s.done ? AppColors.muted : AppColors.text,
                    ),
                  ),
                ),
              ],
            ),
          ),
        if (view.reasoning.isNotEmpty)
          Padding(
            padding: const EdgeInsets.only(top: 2, bottom: 6),
            child: Text(
              view.reasoning,
              maxLines: 2,
              overflow: TextOverflow.ellipsis,
              style: const TextStyle(
                fontFamily: AppFonts.inter,
                fontSize: 12,
                height: 1.4,
                fontStyle: FontStyle.italic,
                color: AppColors.muted,
              ),
            ),
          ),
        if (holdingLine.isNotEmpty)
          Padding(
            padding: const EdgeInsets.only(top: 2),
            child: Row(
              children: [
                const Icon(Icons.volume_up, size: 14, color: AppColors.muted),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    '“$holdingLine”',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(
                      fontFamily: AppFonts.inter,
                      fontSize: 13,
                      color: AppColors.muted,
                    ),
                  ),
                ),
              ],
            ),
          ),
      ],
    );
  }
}
