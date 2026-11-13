package dev.hermesvoice.ui.theme

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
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
import dev.hermesvoice.resources.spacegrotesk_500
import dev.hermesvoice.resources.spacegrotesk_600
import dev.hermesvoice.resources.spacegrotesk_700
import dev.hermesvoice.resources.jetbrainsmono_400
import dev.hermesvoice.resources.jetbrainsmono_500

/** Inter, the body face. Weights 400, 500 and 600 are bundled. */
@Composable
fun interFamily(): FontFamily = FontFamily(
    Font(Res.font.inter_400, FontWeight.Normal),
    Font(Res.font.inter_500, FontWeight.Medium),
    Font(Res.font.inter_600, FontWeight.SemiBold),
)

/** Space Grotesk, used for headings. Weights 500, 600 and 700 are bundled. */
@Composable
fun spaceGroteskFamily(): FontFamily = FontFamily(
    Font(Res.font.spacegrotesk_500, FontWeight.Medium),
    Font(Res.font.spacegrotesk_600, FontWeight.SemiBold),
    Font(Res.font.spacegrotesk_700, FontWeight.Bold),
)

/** JetBrains Mono, for technical strings such as hostnames. Weights 400 and 500 are bundled. */
@Composable
fun jetBrainsMonoFamily(): FontFamily = FontFamily(
    Font(Res.font.jetbrainsmono_400, FontWeight.Normal),
    Font(Res.font.jetbrainsmono_500, FontWeight.Medium),
)

/** Reusable text styles taken from the design. Read them through [AppText]. */
class AppTextStyles(
    private val inter: FontFamily,
    private val spaceGrotesk: FontFamily,
    private val jetBrainsMono: FontFamily,
) {
    /** 11px, w600, 0.08em tracking, muted. Callers (or SectionLabel) upper-case. */
    val eyebrow: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.eyebrow,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = AppTypeScale.eyebrowTracking,
        color = AppColors.muted,
    )

    /** Space Grotesk 30 w600, used for large screen headings. */
    val h1: TextStyle = TextStyle(
        fontFamily = spaceGrotesk,
        fontSize = AppTypeScale.h1,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = AppTypeScale.h1Tracking,
        color = AppColors.text,
    )

    /** Space Grotesk 26 w600, used for screen titles in the header. */
    val screenTitle: TextStyle = TextStyle(
        fontFamily = spaceGrotesk,
        fontSize = AppTypeScale.screenTitle,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = AppTypeScale.screenTitleTracking,
        color = AppColors.text,
    )

    /** Inter 14, primary text. */
    val body: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.body,
        color = AppColors.text,
    )

    /** Inter 14, muted text. */
    val bodyMuted: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.bodyMuted,
        color = AppColors.muted,
    )

    /** Inter 12, muted secondary text. */
    val caption: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.caption,
        color = AppColors.muted,
    )

    /** Label inside a PrimaryButton: Inter 16 w600 on amber. */
    val buttonPrimary: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.buttonPrimary,
        fontWeight = FontWeight.SemiBold,
        color = AppColors.onAmber,
    )

    /** Label inside an OutlineAmberButton: Inter 15 w600 in amber. */
    val buttonOutline: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.buttonOutline,
        fontWeight = FontWeight.SemiBold,
        color = AppColors.amber,
    )

    /** Text of the "Not yet available" tag. */
    val tag: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.tag,
        color = AppColors.muted,
    )

    /** Bottom nav tab label, Inter 11 w600. The colour is set by the tab. */
    val navLabel: TextStyle = TextStyle(
        fontFamily = inter,
        fontSize = AppTypeScale.navLabel,
        fontWeight = FontWeight.SemiBold,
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
    AppTextStyles(FontFamily.Default, FontFamily.Default, FontFamily.Default)
}

/** The design's text styles, for example `Text("Voice", style = AppText.h1)`. */
val AppText: AppTextStyles
    @Composable get() = LocalAppTextStyles.current

/** Dark theme built from the design tokens. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val inter = interFamily()
    val spaceGrotesk = spaceGroteskFamily()
    val jetBrainsMono = jetBrainsMonoFamily()
    val textStyles = remember(inter, spaceGrotesk, jetBrainsMono) {
        AppTextStyles(inter, spaceGrotesk, jetBrainsMono)
    }

    val colorScheme = darkColorScheme(
        primary = AppColors.amber,
        onPrimary = AppColors.onAmber,
        secondary = AppColors.teal,
        onSecondary = AppColors.onTeal,
        error = AppColors.danger,
        onError = AppColors.background,
        background = AppColors.background,
        onBackground = AppColors.text,
        surface = AppColors.surface,
        onSurface = AppColors.text,
        surfaceContainerLowest = AppColors.surface,
        surfaceContainerLow = AppColors.surface,
        surfaceContainer = AppColors.surface,
        surfaceContainerHigh = AppColors.surface2,
        surfaceContainerHighest = AppColors.surface2,
        outline = AppColors.line,
        outlineVariant = AppColors.line,
        surfaceTint = AppColors.transparent,
    )

    val typography = remember(inter) { appTypography(inter) }

    val selectionColors = TextSelectionColors(
        handleColor = AppColors.amber,
        backgroundColor = AppColors.amber.copy(alpha = AppAlpha.selection),
    )

    MaterialTheme(colorScheme = colorScheme, typography = typography) {
        CompositionLocalProvider(
            LocalAppTextStyles provides textStyles,
            LocalContentColor provides AppColors.text,
            LocalTextStyle provides textStyles.body,
            LocalTextSelectionColors provides selectionColors,
            // Flutter's NoSplash: no ripple on Material controls.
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
