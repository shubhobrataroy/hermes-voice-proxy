import 'package:material_ui/material_ui.dart';

/// Colour tokens from the design system. Widgets must use these instead of
/// inline colour literals.
abstract final class AppColors {
  static const Color background = Color(0xFF0B0D12);
  static const Color surface = Color(0xFF141821);
  static const Color surface2 = Color(0xFF1C212C);
  static const Color line = Color(0xFF2A3140);
  static const Color text = Color(0xFFEEF1F6);
  static const Color muted = Color(0xFF9BA4B5);

  /// Anything Hermes or a primary action.
  static const Color amber = Color(0xFFF5B83D);
  static const Color amberHover = Color(0xFFFFD27A);

  /// Text drawn on amber.
  static const Color onAmber = Color(0xFF1A1300);

  /// Anything running on the phone.
  static const Color teal = Color(0xFF5CC8D6);

  /// Text drawn on teal.
  static const Color onTeal = Color(0xFF06181B);

  static const Color danger = Color(0xFFFF8A7A);
}

/// Font family names declared in pubspec.yaml.
abstract final class AppFonts {
  static const String inter = 'Inter';
  static const String spaceGrotesk = 'SpaceGrotesk';
  static const String jetBrainsMono = 'JetBrainsMono';
}

/// Reusable text styles taken from the design.
abstract final class AppText {
  /// 11px, w600, 0.08em tracking, muted. Callers (or SectionLabel) upper-case.
  static const TextStyle eyebrow = TextStyle(
    fontFamily: AppFonts.inter,
    fontSize: 11,
    fontWeight: FontWeight.w600,
    letterSpacing: 0.88,
    color: AppColors.muted,
  );

  /// Space Grotesk 30 w600, used for large screen headings.
  static const TextStyle h1 = TextStyle(
    fontFamily: AppFonts.spaceGrotesk,
    fontSize: 30,
    fontWeight: FontWeight.w600,
    letterSpacing: -0.3,
    color: AppColors.text,
  );

  /// Space Grotesk 26 w600, used for screen titles in the header.
  static const TextStyle screenTitle = TextStyle(
    fontFamily: AppFonts.spaceGrotesk,
    fontSize: 26,
    fontWeight: FontWeight.w600,
    letterSpacing: -0.26,
    color: AppColors.text,
  );

  /// Inter 14, primary text.
  static const TextStyle body = TextStyle(
    fontFamily: AppFonts.inter,
    fontSize: 14,
    color: AppColors.text,
  );

  /// Inter 14, muted text.
  static const TextStyle bodyMuted = TextStyle(
    fontFamily: AppFonts.inter,
    fontSize: 14,
    color: AppColors.muted,
  );

  /// Inter 12, muted secondary text.
  static const TextStyle caption = TextStyle(
    fontFamily: AppFonts.inter,
    fontSize: 12,
    color: AppColors.muted,
  );

  /// JetBrains Mono at [size], for technical strings such as hostnames.
  static TextStyle mono(double size, {Color? color}) => TextStyle(
    fontFamily: AppFonts.jetBrainsMono,
    fontSize: size,
    color: color ?? AppColors.text,
  );
}
