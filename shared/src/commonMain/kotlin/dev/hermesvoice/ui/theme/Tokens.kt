package dev.hermesvoice.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Colour tokens of the light design. Widgets must use these instead of inline colour
 * literals.
 *
 * The look: a soft lilac-to-mint page, white cards without outlines, near-black buttons, and
 * one periwinkle accent for anything Hermes says or does.
 */
object AppColors {
    /** Page colour, and the middle of the page wash. */
    val background = Color(0xFFF7F6FB)

    /** Top and bottom of the page wash drawn by [appBackdrop]. */
    val washTop = Color(0xFFEDE9FC)
    val washBottom = Color(0xFFE6F4F0)

    /** Cards, fields and sheets. */
    val surface = Color(0xFFFFFFFF)

    /** Quiet fills: chips, tool rows, pressed areas. */
    val surface2 = Color(0xFFF0EFF6)

    val line = Color(0xFFE2E1EB)
    val text = Color(0xFF121317)
    val muted = Color(0xFF5F6470)

    /** Secondary body text, between [text] and [muted]: 10.5:1 on white. */
    val subtle = Color(0xFF3A3F4D)

    /** Icons and borders of something that cannot be used. 3.2:1, never for text. */
    val disabled = Color(0xFF8A90A0)

    /** Main buttons and the selected tab. */
    val primary = Color(0xFF121317)

    /** Text and icons drawn on [primary] or [accent]. */
    val onPrimary = Color(0xFFFFFFFF)

    /** Anything Hermes: its name, its progress, the selected choice. */
    val accent = Color(0xFF4A5FD6)

    /** Tinted fill behind accent text, and the user's chat bubble. */
    val accentSoft = Color(0xFFE8EBFD)

    /** Text and icons on [accentSoft], and the name "Hermes" above its replies. */
    val onAccentSoft = Color(0xFF3F52C4)

    /** Ends of the accent gradient (headline words, the voice orb, the live talk button). */
    val gradientStart = Color(0xFF566CDE)
    val gradientEnd = Color(0xFFA86FE6)

    /** Anything running on the phone, and "this worked". */
    val device = Color(0xFF0B7D70)
    val deviceSoft = Color(0xFFDCF3EE)

    /** Titles and icons on [deviceSoft], and the longer text under them. */
    val onDeviceSoft = Color(0xFF0B6A5F)
    val onDeviceSoftBody = Color(0xFF2B4A45)

    /** Something needs attention but is not broken. */
    val warning = Color(0xFF8A5300)

    /** Tinted fill of a note that needs attention, and the text on it. */
    val warningSoft = Color(0xFFFFF4E5)
    val onWarningSoft = Color(0xFF6B4300)

    /** The unfilled part of a step bar or size bar. */
    val track = Color(0xFFD9D8E4)

    val danger = Color(0xFFC0342B)
    val dangerSoft = Color(0xFFFCE9E7)

    /** Text and icons on [dangerSoft], and destructive text buttons. */
    val onDangerSoft = Color(0xFFA82A22)

    /** Resting bars of the voice orb, and the faint end of a "working" dot row. */
    val idleBar = Color(0xFFC9C8D6)

    /** Dashed outline of a server that is offline, and its empty radio. */
    val lineDashed = Color(0xFFC9CDE0)

    /** Columns of the voice route stepper: a faint mint for the phone, a faint indigo for Hermes. */
    val routePhoneWash = Color(0xFFEEF8F5)
    val routeHermesWash = Color(0xFFEEF0FC)

    /** Small captions inside the route stepper; 7.6:1 on its washes. */
    val routeCaption = Color(0xFF4E5361)

    /** Dashed connector to a route step that has not started yet. */
    val routeDashed = Color(0xFFB4B9C8)

    /** Outline of the small "text" chips that sit on the route connectors. */
    val chipLine = Color(0xFFD5D8E6)

    /** Tint of card shadows. */
    val shadow = Color(0xFF3A3F7A)

    /** Used where a fill or indicator track must be invisible. */
    val transparent = Color.Transparent
}

/** Gradients of the design. */
object AppBrushes {
    /** Periwinkle to lilac, left to right. */
    val accent: Brush = Brush.horizontalGradient(listOf(AppColors.gradientStart, AppColors.gradientEnd))

    /** Periwinkle to lilac from the top left corner: small tiles such as the Automatic voice. */
    val accentDiagonal: Brush = Brush.linearGradient(listOf(AppColors.gradientStart, AppColors.gradientEnd))

    /** The page wash: lilac at the top, mint at the bottom. */
    val backdrop: Brush = Brush.verticalGradient(
        0f to AppColors.washTop,
        0.45f to AppColors.background,
        1f to AppColors.washBottom,
    )
}

/** Paints the page wash behind a full screen. */
fun Modifier.appBackdrop(): Modifier = background(AppBrushes.backdrop)

/** Opacity values used by the design. */
object AppAlpha {
    /** Opacity of a control that has no action right now. */
    const val disabled = 0.45f

    /** Text selection highlight drawn over the accent. */
    const val selection = 0.25f

    /** The second and third dot of a "working" dot row, drawn in the accent. */
    const val dotMid = 0.5f
    const val dotFaint = 0.22f

    /** Fill opacity of a row whose server is offline; its text keeps full contrast. */
    const val offlineRow = 0.6f

    /** Card shadow strength (ambient and spot). */
    const val shadowAmbient = 0.06f
    const val shadowSpot = 0.12f
}

/** Padding and gaps between controls. */
object AppSpacing {
    /** Left and right inset of every screen. */
    val screen: Dp = 20.dp

    /** Inner padding of an AppCard. */
    val cardPadding: Dp = 16.dp

    /** Gap between a button label and its trailing icon. */
    val buttonIconGap: Dp = 10.dp

    /** Gap between a bottom-nav icon pill and its label. */
    val navIconGap: Dp = 4.dp

    /** Horizontal and top inset of the bottom nav row. */
    val navHorizontal: Dp = 12.dp
    val navTop: Dp = 8.dp

    /** Bottom inset of the bottom nav row, added to the system navigation bar inset. */
    val navBottom: Dp = 10.dp

    /** Padding inside a Pill, and the gap after its icon. */
    val tagHorizontal: Dp = 10.dp
    val tagVertical: Dp = 4.dp
    val pillIconGap: Dp = 5.dp
}

/** Corner radii. Buttons and pills are fully round and need no token. */
object AppRadius {
    /** AppCard corners. */
    val card: Dp = 24.dp

    /** Smaller cards: list rows, settings groups, the model cards. */
    val cardSmall: Dp = 20.dp

    /** Text field corners, and tinted note boxes inside a card. */
    val field: Dp = 16.dp

    /** Chat bubbles: three round corners and the small one that points at the speaker. */
    val bubble: Dp = 20.dp
    val bubbleTail: Dp = 6.dp

    /** Switch pill corners: half its height, so the ends are round. */
    val switch: Dp = 15.dp
}

/** Component sizes. */
object AppSizes {
    /** Minimum touch target edge. Every tappable control hits at least this size. */
    val minTouchTarget: Dp = 48.dp

    /** Full-width call-to-action height. */
    val primaryButtonHeight: Dp = 56.dp

    /** Secondary button height. */
    val outlineButtonHeight: Dp = 48.dp

    /** Icon drawn inside a PrimaryButton. */
    val trailingIcon: Dp = 20.dp

    /** Spinner shown in place of the label while a SecondaryButton is busy. */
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
    val switchKnobOn: Dp = 22.dp
    val switchKnobOff: Dp = 18.dp

    /** Gap between the knob and the pill edge when on and off. */
    val switchInsetOn: Dp = 2.dp
    val switchInsetOff: Dp = 4.dp

    /** Icon size in the bottom nav, and the pill drawn behind the selected one. */
    val navIcon: Dp = 20.dp
    val navPillWidth: Dp = 56.dp
    val navPillHeight: Dp = 32.dp

    /** Minimum height of a bottom nav tab. */
    val navItemMinHeight: Dp = minTouchTarget

    /** Icon drawn inside a Pill. */
    val pillIcon: Dp = 12.dp

    /** Default size of AppIconView. */
    val iconDefault: Dp = 22.dp

    /** Size and view box of the icon grid the design draws on. */
    val iconGrid: Dp = 24.dp
    const val iconGridUnits = 24f

    /** Hairline width for borders and dividers. */
    val borderWidth: Dp = 1.dp

    /** Outline of the card that is in use. */
    val selectedBorderWidth: Dp = 2.dp

    /** Card shadow depth. */
    val cardElevation: Dp = 10.dp

    /** Shadow depth of small raised controls: round buttons and the connection chip. */
    val buttonElevation: Dp = 4.dp

    /** Small action pill under a chat reply or inside a card: its height and tap height. */
    val actionPillHeight: Dp = 32.dp
    val actionPillTapHeight: Dp = 44.dp

    /** Pill-shaped buttons inside a card. */
    val cardButtonHeight: Dp = 44.dp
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

    /** Easing of the switch knob movement (ease-out). */
    val switchKnobEasing: Easing = CubicBezierEasing(0f, 0f, 0.58f, 1f)

    /** Easing of the switch colour and size changes. */
    val switchEasing: Easing = LinearEasing
}

/** Font sizes and tracking of the design. */
object AppTypeScale {
    val sectionLabel: TextUnit = 13.sp

    val h1: TextUnit = 34.sp
    val h1Tracking: TextUnit = (-0.6).sp

    val screenTitle: TextUnit = 28.sp
    val screenTitleTracking: TextUnit = (-0.4).sp

    val body: TextUnit = 15.sp
    val bodyMuted: TextUnit = 15.sp
    val caption: TextUnit = 13.sp

    val buttonPrimary: TextUnit = 16.sp
    val buttonOutline: TextUnit = 15.sp

    val tag: TextUnit = 12.sp
    val navLabel: TextUnit = 12.sp
    val inputHint: TextUnit = 15.sp

    /** Overline and micro caption: 11 sp, on 13 and 14 sp lines; the overline tracks +0.6. */
    val overline: TextUnit = 11.sp
    val overlineLine: TextUnit = 13.sp
    val overlineTracking: TextUnit = 0.6.sp
    val microLine: TextUnit = 14.sp
}
