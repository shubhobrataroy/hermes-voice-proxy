import 'package:flutter_svg/flutter_svg.dart';
import 'package:material_ui/material_ui.dart';

import '../theme/tokens.dart';

/// Icons used by the design. Paths are copied from the design HTML (24x24 grid).
enum AppIcon {
  mic,
  micOff,
  chat,
  models,
  settings,
  arrowRight,
  check,
  dash,
  chevronRight,
  plus,
  close,
  play,
  download,
  stop,
  send,
}

String _iconPaths(AppIcon icon) => switch (icon) {
  AppIcon.mic =>
    '<path d="M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3z"/>'
        '<path d="M5 11a7 7 0 0 0 14 0M12 18v3"/>',
  AppIcon.micOff =>
    '<path d="M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3z"/>'
        '<path d="M5 11a7 7 0 0 0 14 0M12 18v3M4 4l16 16"/>',
  AppIcon.chat => '<path d="M4 5h16v11H9l-5 4z"/>',
  AppIcon.models =>
    '<rect x="6" y="6" width="12" height="12" rx="2"/>'
        '<path d="M9 2v4M15 2v4M9 18v4M15 18v4M2 9h4M2 15h4M18 9h4M18 15h4"/>',
  AppIcon.settings =>
    '<path d="M4 7h10M18 7h2M4 17h2M10 17h10"/>'
        '<circle cx="16" cy="7" r="2"/><circle cx="8" cy="17" r="2"/>',
  AppIcon.arrowRight => '<path d="M5 12h14M13 6l6 6-6 6"/>',
  AppIcon.check => '<path d="M5 12l5 5 9-10"/>',
  AppIcon.dash => '<path d="M6 12h12"/>',
  AppIcon.chevronRight => '<path d="M9 6l6 6-6 6"/>',
  AppIcon.plus => '<path d="M12 5v14M5 12h14"/>',
  AppIcon.close => '<path d="M6 6l12 12M18 6L6 18"/>',
  AppIcon.play => '<path d="M8 5l11 7-11 7z"/>',
  AppIcon.download => '<path d="M12 4v11M7 11l5 5 5-5M5 20h14"/>',
  AppIcon.stop => '<rect x="6" y="6" width="12" height="12" rx="2"/>',
  AppIcon.send => '<path d="M21 3L10 14"/><path d="M21 3l-7 18-4-7-7-4z"/>',
};

/// Renders an [AppIcon] as an SVG stroke icon.
class AppIconView extends StatelessWidget {
  const AppIconView(
    this.icon, {
    super.key,
    this.size = 22,
    this.color,
    this.strokeWidth = 1.8,
  });

  final AppIcon icon;
  final double size;

  /// Stroke colour. Defaults to the ambient [IconTheme] colour.
  final Color? color;
  final double strokeWidth;

  @override
  Widget build(BuildContext context) {
    final resolved = color ?? IconTheme.of(context).color ?? AppColors.text;
    final hex = (resolved.toARGB32() & 0xFFFFFF)
        .toRadixString(16)
        .padLeft(6, '0');
    final svg =
        '<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" '
        'viewBox="0 0 24 24" fill="none" stroke="#$hex" '
        'stroke-opacity="${resolved.a}" stroke-width="$strokeWidth" '
        'stroke-linecap="round" stroke-linejoin="round">'
        '${_iconPaths(icon)}</svg>';
    return SvgPicture.string(
      svg,
      width: size,
      height: size,
      excludeFromSemantics: true,
    );
  }
}
