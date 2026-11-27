package dev.hermesvoice.ui.theme

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import org.jetbrains.compose.resources.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import dev.hermesvoice.resources.Res
import dev.hermesvoice.resources.inter_400
import dev.hermesvoice.resources.inter_500
import dev.hermesvoice.resources.inter_600
import dev.hermesvoice.resources.jetbrainsmono_400
import dev.hermesvoice.resources.jetbrainsmono_500

/** Inter, the face of all text. Weights 400, 500 and 600 are bundled. */
@Composable
fun interFamily(): FontFamily = FontFamily(
    Font(Res.font.inter_400, FontWeight.Normal),
    Font(Res.font.inter_500, FontWeight.Medium),
    Font(Res.font.inter_600, FontWeight.SemiBold),
)

/** JetBrains Mono, for technical strings such as hostnames. Weights 400 and 500 are bundled. */
@Composable
fun jetBrainsMonoFamily(): FontFamily = FontFamily(
    Font(Res.font.jetbrainsmono_400, FontWeight.Normal),
    Font(Res.font.jetbrainsmono_500, FontWeight.Medium),
)

/** Reusable text styles of the design. Read them through [AppText]. */
class AppTextStyles(
    private val inter: FontFamily,
    private val jetBrainsMono: FontFamily,
) {
    /** Heads a group of controls: 13 semibold, muted, sentence case. */
    val sectionLabel: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.sectionLabel,
        fontWeight = FontWeight.SemiBold,
        color = AppColors.muted,
    )

    /** 34 regular with tight tracking: the large, light headline of a screen. */
    val h1: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.h1,
        fontWeight = FontWeight.Normal,
        letterSpacing = AppTypeScale.h1Tracking,
        lineHeight = AppTypeScale.h1 * 1.15f,
        color = AppColors.text,
    )

    /** 28 regular, the title at the top of a tab. */
    val screenTitle: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.screenTitle,
        fontWeight = FontWeight.Normal,
        letterSpacing = AppTypeScale.screenTitleTracking,
        lineHeight = AppTypeScale.screenTitle * 1.2f,
        color = AppColors.text,
    )

    /** 16 semibold: the name of a card or a row. */
    val title: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.buttonPrimary,
        fontWeight = FontWeight.SemiBold,
        color = AppColors.text,
    )

    /** Inter 15, primary text. */
    val body: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.body,
        lineHeight = AppTypeScale.body * 1.45f,
        color = AppColors.text,
    )

    /** Inter 15, muted text. */
    val bodyMuted: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.bodyMuted,
        lineHeight = AppTypeScale.bodyMuted * 1.45f,
        color = AppColors.muted,
    )

    /** Inter 13, muted secondary text. */
    val caption: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.caption,
        lineHeight = AppTypeScale.caption * 1.4f,
        color = AppColors.muted,
    )

    /** Label inside a PrimaryButton: Inter 16 semibold on the dark fill. */
    val buttonPrimary: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.buttonPrimary,
        fontWeight = FontWeight.SemiBold,
        color = AppColors.onPrimary,
    )

    /** Label inside a SecondaryButton: Inter 15 semibold. */
    val buttonOutline: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.buttonOutline,
        fontWeight = FontWeight.SemiBold,
        color = AppColors.text,
    )

    /** Text of a Pill. The colour is set by the pill. */
    val tag: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.tag,
        fontWeight = FontWeight.SemiBold,
        color = AppColors.muted,
    )

    /** Bottom nav tab label. The colour and weight are set by the tab. */
    val navLabel: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.navLabel,
        fontWeight = FontWeight.Medium,
        color = AppColors.text,
    )

    /** Placeholder text of text fields. */
    val inputHint: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.inputHint,
        color = AppColors.muted,
    )

    /** JetBrains Mono at [size], for technical strings such as hostnames. */
    fun mono(size: TextUnit, color: Color = AppColors.text): TextStyle = TextStyle(
        fontFamily = jetBrainsMono,
        fontSize = size,
        color = color,
    )
}

/** Provided by [AppTheme]. The default only exists so previews without a theme still render. */
val LocalAppTextStyles = staticCompositionLocalOf {
    AppTextStyles(FontFamily.Default, FontFamily.Default)
}

/** The design's text styles, for example `Text("Voice", style = AppText.h1)`. */
val AppText: AppTextStyles
    @Composable get() = LocalAppTextStyles.current

/** Light theme built from the design tokens. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val inter = interFamily()
    val jetBrainsMono = jetBrainsMonoFamily()
    val textStyles = remember(inter, jetBrainsMono) {
        AppTextStyles(inter, jetBrainsMono)
    }

    val colorScheme = lightColorScheme(
        primary = AppColors.primary,
        onPrimary = AppColors.onPrimary,
        secondary = AppColors.accent,
        onSecondary = AppColors.onPrimary,
        tertiary = AppColors.device,
        onTertiary = AppColors.onPrimary,
        error = AppColors.danger,
        onError = AppColors.onPrimary,
        background = AppColors.background,
        onBackground = AppColors.text,
        surface = AppColors.surface,
        onSurface = AppColors.text,
        onSurfaceVariant = AppColors.muted,
        surfaceContainerLowest = AppColors.surface,
        surfaceContainerLow = AppColors.surface,
        surfaceContainer = AppColors.surface,
        surfaceContainerHigh = AppColors.surface,
        surfaceContainerHighest = AppColors.surface2,
        outline = AppColors.line,
        outlineVariant = AppColors.line,
        surfaceTint = AppColors.transparent,
        scrim = AppColors.text,
    )

    val typography = remember(inter) { appTypography(inter) }

    val selectionColors = TextSelectionColors(
        handleColor = AppColors.accent,
        backgroundColor = AppColors.accent.copy(alpha = AppAlpha.selection),
    )

    MaterialTheme(colorScheme = colorScheme, typography = typography) {
        CompositionLocalProvider(
            LocalAppTextStyles provides textStyles,
            LocalContentColor provides AppColors.text,
            LocalTextStyle provides textStyles.body,
            LocalTextSelectionColors provides selectionColors,
            // No ripple on Material controls.
            LocalRippleConfiguration provides null,
        ) {
            content()
        }
    }
}

/** Material 3 default type scale with the body face applied and the text colour set. */
private fun appTypography(inter: FontFamily): Typography {
    val base = Typography()
    fun TextStyle.inText(): TextStyle = copy(fontFamily = inter, color = AppColors.text)
    return Typography(
        displayLarge = base.displayLarge.inText(),
        displayMedium = base.displayMedium.inText(),
        displaySmall = base.displaySmall.inText(),
        headlineLarge = base.headlineLarge.inText(),
        headlineMedium = base.headlineMedium.inText(),
        headlineSmall = base.headlineSmall.inText(),
        titleLarge = base.titleLarge.inText(),
        titleMedium = base.titleMedium.inText(),
        titleSmall = base.titleSmall.inText(),
        bodyLarge = base.bodyLarge.inText(),
        bodyMedium = base.bodyMedium.inText(),
        bodySmall = base.bodySmall.inText(),
        labelLarge = base.labelLarge.inText(),
        labelMedium = base.labelMedium.inText(),
        labelSmall = base.labelSmall.inText(),
    )
}
