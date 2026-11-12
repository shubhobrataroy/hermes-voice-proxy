import 'package:material_ui/material_ui.dart';

import 'tokens.dart';

/// Dark theme built from the design tokens.
ThemeData buildAppTheme() {
  final colorScheme = ColorScheme.dark(
    primary: AppColors.amber,
    onPrimary: AppColors.onAmber,
    secondary: AppColors.teal,
    onSecondary: AppColors.onTeal,
    error: AppColors.danger,
    onError: AppColors.background,
    surface: AppColors.surface,
    onSurface: AppColors.text,
    surfaceContainer: AppColors.surface,
    surfaceContainerHighest: AppColors.surface2,
    outline: AppColors.line,
    outlineVariant: AppColors.line,
    surfaceTint: Colors.transparent,
  );

  final inputBorder = OutlineInputBorder(
    borderRadius: BorderRadius.circular(12),
    borderSide: const BorderSide(color: AppColors.line),
  );

  return ThemeData(
    useMaterial3: true,
    colorScheme: colorScheme,
    fontFamily: AppFonts.inter,
    scaffoldBackgroundColor: AppColors.background,
    canvasColor: AppColors.background,
    cardColor: AppColors.surface,
    dividerColor: AppColors.line,
    iconTheme: const IconThemeData(color: AppColors.text),
    splashFactory: NoSplash.splashFactory,
    splashColor: Colors.transparent,
    highlightColor: Colors.transparent,
    hoverColor: Colors.transparent,
    focusColor: Colors.transparent,
    textSelectionTheme: TextSelectionThemeData(
      cursorColor: AppColors.amber,
      selectionColor: AppColors.amber.withValues(alpha: 0.35),
      selectionHandleColor: AppColors.amber,
    ),
    inputDecorationTheme: InputDecorationTheme(
      isDense: true,
      filled: true,
      fillColor: AppColors.surface,
      constraints: const BoxConstraints(minHeight: 48),
      contentPadding: const EdgeInsets.symmetric(horizontal: 14, vertical: 14),
      hintStyle: const TextStyle(
        fontFamily: AppFonts.inter,
        fontSize: 15,
        color: AppColors.muted,
      ),
      border: inputBorder,
      enabledBorder: inputBorder,
      disabledBorder: inputBorder,
      focusedBorder: inputBorder.copyWith(
        borderSide: const BorderSide(color: AppColors.amber),
      ),
      errorBorder: inputBorder.copyWith(
        borderSide: const BorderSide(color: AppColors.danger),
      ),
      focusedErrorBorder: inputBorder.copyWith(
        borderSide: const BorderSide(color: AppColors.danger),
      ),
    ),
  );
}
