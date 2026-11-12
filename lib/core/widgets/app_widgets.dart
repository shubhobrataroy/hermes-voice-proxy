import 'package:material_ui/material_ui.dart';

import '../theme/tokens.dart';
import 'app_icons.dart';

/// Upper-case 11px eyebrow label that heads a group of controls.
class SectionLabel extends StatelessWidget {
  const SectionLabel(this.text, {super.key});

  final String text;

  @override
  Widget build(BuildContext context) => Semantics(
    header: true,
    child: Text(text.toUpperCase(), style: AppText.eyebrow),
  );
}

/// Surface card with a 1px line border (or [borderColor]).
class AppCard extends StatelessWidget {
  const AppCard({
    required this.child,
    this.padding,
    this.radius = 16,
    this.borderColor,
    super.key,
  });

  final Widget child;
  final EdgeInsets? padding;
  final double radius;
  final Color? borderColor;

  @override
  Widget build(BuildContext context) => Container(
    padding: padding ?? const EdgeInsets.all(14),
    decoration: BoxDecoration(
      color: AppColors.surface,
      borderRadius: BorderRadius.circular(radius),
      border: Border.all(color: borderColor ?? AppColors.line),
    ),
    child: child,
  );
}

/// Full-width amber call-to-action. Dimmed to 50% when [onPressed] is null.
class PrimaryButton extends StatelessWidget {
  const PrimaryButton({
    required this.label,
    this.onPressed,
    this.trailingIcon,
    this.height = 54,
    super.key,
  });

  final String label;
  final VoidCallback? onPressed;
  final AppIcon? trailingIcon;
  final double height;

  @override
  Widget build(BuildContext context) {
    final enabled = onPressed != null;
    return Semantics(
      button: true,
      enabled: enabled,
      label: label,
      excludeSemantics: true,
      child: Opacity(
        opacity: enabled ? 1 : 0.5,
        child: GestureDetector(
          behavior: HitTestBehavior.opaque,
          onTap: onPressed,
          child: Container(
            height: height,
            alignment: Alignment.center,
            decoration: BoxDecoration(
              color: AppColors.amber,
              borderRadius: BorderRadius.circular(14),
            ),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  label,
                  style: const TextStyle(
                    fontFamily: AppFonts.inter,
                    fontSize: 16,
                    fontWeight: FontWeight.w600,
                    color: AppColors.onAmber,
                  ),
                ),
                if (trailingIcon != null) ...[
                  const SizedBox(width: 10),
                  AppIconView(
                    trailingIcon!,
                    size: 20,
                    color: AppColors.onAmber,
                  ),
                ],
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// Amber-outlined secondary button. Shows a spinner instead of the label
/// while [busy]. Dimmed to 50% when [onPressed] is null and not [busy].
class OutlineAmberButton extends StatelessWidget {
  const OutlineAmberButton({
    required this.label,
    this.onPressed,
    this.busy = false,
    this.height = 48,
    super.key,
  });

  final String label;
  final VoidCallback? onPressed;
  final bool busy;
  final double height;

  @override
  Widget build(BuildContext context) {
    final enabled = onPressed != null;
    return Semantics(
      button: true,
      enabled: enabled,
      label: label,
      excludeSemantics: true,
      child: Opacity(
        opacity: enabled || busy ? 1 : 0.5,
        child: GestureDetector(
          behavior: HitTestBehavior.opaque,
          onTap: busy ? null : onPressed,
          child: Container(
            height: height,
            alignment: Alignment.center,
            decoration: BoxDecoration(
              borderRadius: BorderRadius.circular(12),
              border: Border.all(color: AppColors.amber),
            ),
            child: busy
                ? const SizedBox(
                    width: 20,
                    height: 20,
                    child: CircularProgressIndicator(
                      strokeWidth: 2,
                      color: AppColors.amber,
                    ),
                  )
                : Text(
                    label,
                    style: const TextStyle(
                      fontFamily: AppFonts.inter,
                      fontSize: 15,
                      fontWeight: FontWeight.w600,
                      color: AppColors.amber,
                    ),
                  ),
          ),
        ),
      ),
    );
  }
}

/// Round icon-only button. Dimming for disabled state is left to the caller.
class CircleIconButton extends StatelessWidget {
  const CircleIconButton({
    required this.icon,
    required this.semanticLabel,
    this.onPressed,
    this.size = 44,
    this.iconColor,
    this.background,
    this.bordered = true,
    super.key,
  });

  final AppIcon icon;
  final String semanticLabel;
  final VoidCallback? onPressed;
  final double size;
  final Color? iconColor;
  final Color? background;
  final bool bordered;

  @override
  Widget build(BuildContext context) => Semantics(
    button: true,
    enabled: onPressed != null,
    label: semanticLabel,
    excludeSemantics: true,
    child: GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: onPressed,
      child: Container(
        width: size,
        height: size,
        alignment: Alignment.center,
        decoration: BoxDecoration(
          shape: BoxShape.circle,
          color: background ?? AppColors.surface,
          border: bordered ? Border.all(color: AppColors.line) : null,
        ),
        child: AppIconView(
          icon,
          size: size * 0.45,
          color: iconColor ?? AppColors.text,
        ),
      ),
    ),
  );
}

/// Settings-style switch. On: amber pill with a dark knob on the right.
/// Off: outlined pill with a muted knob on the left. Tap target 52x44.
class AppSwitch extends StatelessWidget {
  const AppSwitch({
    required this.value,
    required this.onChanged,
    required this.semanticLabel,
    super.key,
  });

  final bool value;
  final ValueChanged<bool>? onChanged;
  final String semanticLabel;

  static const Duration _duration = Duration(milliseconds: 150);

  @override
  Widget build(BuildContext context) {
    final knobInset = value ? 1.0 : 3.0;
    return Semantics(
      toggled: value,
      enabled: onChanged != null,
      label: semanticLabel,
      excludeSemantics: true,
      child: GestureDetector(
        behavior: HitTestBehavior.opaque,
        onTap: onChanged == null ? null : () => onChanged!(!value),
        child: SizedBox(
          width: 52,
          height: 44,
          child: Center(
            child: AnimatedContainer(
              duration: _duration,
              width: 52,
              height: 30,
              decoration: BoxDecoration(
                color: value ? AppColors.amber : Colors.transparent,
                borderRadius: BorderRadius.circular(15),
                border: Border.all(
                  color: value ? AppColors.amber : AppColors.muted,
                  width: 2,
                ),
              ),
              child: AnimatedAlign(
                duration: _duration,
                curve: Curves.easeOut,
                alignment: value ? Alignment.centerRight : Alignment.centerLeft,
                child: Padding(
                  padding: EdgeInsets.symmetric(
                    horizontal: knobInset,
                    vertical: knobInset,
                  ),
                  child: AnimatedContainer(
                    duration: _duration,
                    curve: Curves.easeOut,
                    width: value ? 24 : 20,
                    height: value ? 24 : 20,
                    decoration: BoxDecoration(
                      shape: BoxShape.circle,
                      color: value ? AppColors.onAmber : AppColors.muted,
                    ),
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}

/// Small pill reading "Not yet available", for disabled features.
class ComingSoonTag extends StatelessWidget {
  const ComingSoonTag({super.key});

  @override
  Widget build(BuildContext context) => Container(
    padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 3),
    decoration: BoxDecoration(
      borderRadius: BorderRadius.circular(8),
      border: Border.all(color: AppColors.line),
    ),
    child: const Text(
      'Not yet available',
      style: TextStyle(
        fontFamily: AppFonts.inter,
        fontSize: 11,
        color: AppColors.muted,
      ),
    ),
  );
}
