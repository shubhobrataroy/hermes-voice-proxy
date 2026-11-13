package dev.hermesvoice.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Colour tokens from the design system. Widgets must use these instead of
 * inline colour literals.
 */
object AppColors {
    val background = Color(0xFF0B0D12)
    val surface = Color(0xFF141821)
    val surface2 = Color(0xFF1C212C)
    val line = Color(0xFF2A3140)
    val text = Color(0xFFEEF1F6)
    val muted = Color(0xFF9BA4B5)

    /** Anything Hermes or a primary action. */
    val amber = Color(0xFFF5B83D)
    val amberHover = Color(0xFFFFD27A)

    /** Text drawn on amber. */
    val onAmber = Color(0xFF1A1300)

    /** Anything running on the phone. */
    val teal = Color(0xFF5CC8D6)

    /** Text drawn on teal. */
    val onTeal = Color(0xFF06181B)

    val danger = Color(0xFFFF8A7A)

    /** Used where a fill or indicator track must be invisible. */
    val transparent = Color.Transparent
}

/** Opacity values used by the design. */
object AppAlpha {
    /** Opacity of a control that has no action right now. */
    const val disabled = 0.5f

    /** Text selection highlight drawn over the amber accent. */
    const val selection = 0.35f
}

/** Padding and gaps between controls. */
object AppSpacing {
    /** Inner padding of an AppCard. */
    val cardPadding: Dp = 14.dp

    /** Gap between an amber button label and its trailing icon. */
    val buttonIconGap: Dp = 10.dp

    /** Gap between a bottom-nav icon and its label. */
    val navIconGap: Dp = 4.dp

    /** Horizontal and top inset of the bottom nav row. */
    val navHorizontal: Dp = 12.dp
    val navTop: Dp = 8.dp

    /** Bottom inset of the bottom nav row, added to the system navigation bar inset. */
    val navBottom: Dp = 14.dp

    /** Padding inside the "Not yet available" tag. */
    val tagHorizontal: Dp = 7.dp
    val tagVertical: Dp = 3.dp
}

/** Corner radii. */
object AppRadius {
    /** AppCard corners. */
    val card: Dp = 16.dp

    /** PrimaryButton corners. */
    val button: Dp = 14.dp

    /** OutlineAmberButton and text field corners. */
    val outlineButton: Dp = 12.dp

    /** ComingSoonTag corners. */
    val tag: Dp = 8.dp

    /** Switch pill corners: half its height, so the ends are round. */
    val switch: Dp = 15.dp
}

/** Component sizes. */
object AppSizes {
    /** Minimum touch target edge. Every tappable control hits at least this size. */
    val minTouchTarget: Dp = 48.dp

    /** Full-width amber call-to-action height. */
    val primaryButtonHeight: Dp = 54.dp

    /** Amber-outlined secondary button height. */
    val outlineButtonHeight: Dp = 48.dp

    /** Icon drawn inside a PrimaryButton. */
    val trailingIcon: Dp = 20.dp

    /** Spinner shown in place of the label while an OutlineAmberButton is busy. */
    val spinner: Dp = 20.dp
    val spinnerStroke: Dp = 2.dp

    /** Default diameter of CircleIconButton. */
    val circleIconButton: Dp = 44.dp

    /** Glyph size as a fraction of the CircleIconButton diameter. */
    const val circleIconGlyphRatio = 0.45f

    /** Visual pill of AppSwitch. */
    val switchWidth: Dp = 52.dp
    val switchHeight: Dp = 30.dp

    /** Tap area of AppSwitch: the pill's width, and the minimum touch height. */
    val switchTapWidth: Dp = 52.dp
    val switchTapHeight: Dp = 48.dp

    /** Pill outline width. */
    val switchBorder: Dp = 2.dp

    /** Knob diameter when on and off. */
    val switchKnobOn: Dp = 24.dp
    val switchKnobOff: Dp = 20.dp

    /** Gap between the knob and the pill edge when on and off. */
    val switchInsetOn: Dp = 1.dp
    val switchInsetOff: Dp = 3.dp

    /** Icon size in the bottom nav. */
    val navIcon: Dp = 22.dp

    /** Minimum height of a bottom nav tab. */
    val navItemMinHeight: Dp = minTouchTarget

    /** Default size of AppIconView. */
    val iconDefault: Dp = 22.dp

    /** Size and view box of the icon grid the design draws on. */
    val iconGrid: Dp = 24.dp
    const val iconGridUnits = 24f

    /** Hairline width for borders and dividers. */
    val borderWidth: Dp = 1.dp
}

/** Stroke widths for the SVG-style icons, in the 24-unit icon grid. */
object AppIconStroke {
    const val regular = 1.8f
    const val bold = 2f
}

/** Animation timings and easing. */
object AppMotion {
    /** Duration of the switch knob, pill and colour transitions. */
    val switchDuration: Duration = 150.milliseconds

    /** Easing of the switch knob movement, the same as Flutter's Curves.easeOut. */
    val switchKnobEasing: Easing = CubicBezierEasing(0f, 0f, 0.58f, 1f)

    /** Easing of the switch colour and size changes (Flutter's AnimatedContainer default). */
    val switchEasing: Easing = LinearEasing
}

/** Font sizes, weights and tracking taken from the design. */
object AppTypeScale {
    val eyebrow: TextUnit = 11.sp
    val eyebrowTracking: TextUnit = 0.88.sp

    val h1: TextUnit = 30.sp
    val h1Tracking: TextUnit = (-0.3).sp

    val screenTitle: TextUnit = 26.sp
    val screenTitleTracking: TextUnit = (-0.26).sp

    val body: TextUnit = 14.sp
    val bodyMuted: TextUnit = 14.sp
    val caption: TextUnit = 12.sp

    val buttonPrimary: TextUnit = 16.sp
    val buttonOutline: TextUnit = 15.sp

    val tag: TextUnit = 11.sp
    val navLabel: TextUnit = 11.sp
    val inputHint: TextUnit = 15.sp
}
