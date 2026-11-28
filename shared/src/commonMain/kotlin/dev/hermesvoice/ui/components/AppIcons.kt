package dev.hermesvoice.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppIconStroke
import dev.hermesvoice.ui.theme.AppSizes

// Path data on a 24x24 grid. Rects and circles are written as the equivalent path.
private const val MIC_CAPSULE = "M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3z"
private const val MIC_CRADLE = "M5 11a7 7 0 0 0 14 0M12 18v3"
private const val MIC_SLASH = "M4 4l16 16"
private const val ROUNDED_SQUARE = "M8 6h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2z"

/**
 * Icons of the design, drawn as stroked paths on a 24x24 grid with round caps and joins.
 * Each function returns the icon with the given stroke width. Tint the drawn icon with
 * [AppIconView]; the stroke colour inside the vector is only a placeholder.
 */
object AppIcons {
    fun mic(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("mic", strokeWidth, MIC_CAPSULE, MIC_CRADLE)

    fun micOff(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("micOff", strokeWidth, MIC_CAPSULE, "$MIC_CRADLE$MIC_SLASH")

    fun chat(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("chat", strokeWidth, "M4 5h16v11H9l-5 4z")

    fun models(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon(
            "models",
            strokeWidth,
            ROUNDED_SQUARE,
            "M9 2v4M15 2v4M9 18v4M15 18v4M2 9h4M2 15h4M18 9h4M18 15h4",
        )

    fun settings(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon(
            "settings",
            strokeWidth,
            "M4 7h10M18 7h2M4 17h2M10 17h10",
            // Circles centred on (16, 7) and (8, 17), radius 2.
            "M18 7a2 2 0 1 1-4 0a2 2 0 1 1 4 0z",
            "M10 17a2 2 0 1 1-4 0a2 2 0 1 1 4 0z",
        )

    fun arrowRight(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("arrowRight", strokeWidth, "M5 12h14M13 6l6 6-6 6")

    fun check(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("check", strokeWidth, "M5 12l5 5 9-10")

    fun dash(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("dash", strokeWidth, "M6 12h12")

    fun chevronRight(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("chevronRight", strokeWidth, "M9 6l6 6-6 6")

    fun plus(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("plus", strokeWidth, "M12 5v14M5 12h14")

    fun close(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("close", strokeWidth, "M6 6l12 12M18 6L6 18")

    fun play(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("play", strokeWidth, "M8 5l11 7-11 7z")

    fun download(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("download", strokeWidth, "M12 4v11M7 11l5 5 5-5M5 20h14")

    fun stop(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("stop", strokeWidth, ROUNDED_SQUARE)

    fun chevronDown(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("chevronDown", strokeWidth, "M6 9l6 6 6-6")

    /** A phone: speech handled on this device. */
    fun phone(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon(
            "phone",
            strokeWidth,
            "M9 3h6a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H9a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z",
            "M11 18h2",
        )

    /** A four-point spark: Hermes itself. */
    /** Four-point star, the mark of anything Hermes. [filled] draws it solid, as in the app name. */
    fun spark(strokeWidth: Float = AppIconStroke.regular, filled: Boolean = false): ImageVector =
        icon(
            if (filled) "spark-filled" else "spark",
            strokeWidth,
            "M12 3l2.2 6.8L21 12l-6.8 2.2L12 21l-2.2-6.8L3 12l6.8-2.2z",
            filled = filled,
        )

    fun chevronLeft(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("chevronLeft", strokeWidth, "M15 6l-6 6 6 6")

    /** Lightning: fast replies. */
    fun bolt(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("bolt", strokeWidth, "M13 3L5 13h6l-1 8 8-10h-6z")

    /** A pair of scales: balanced. */
    fun scale(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("scale", strokeWidth, "M12 3v18M5 7h14M5 7l-3 7a3 3 0 0 0 6 0zM19 7l-3 7a3 3 0 0 0 6 0z")

    /** Five-point star: best answers. */
    fun star(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("star", strokeWidth, "M12 3l2.6 5.6 6 .7-4.5 4.1 1.2 6L12 16.4 6.7 19.4l1.2-6L3.4 9.3l6-.7z")

    /** A prompt: running commands. */
    fun terminal(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("terminal", strokeWidth, "M4 17l6-5-6-5M12 19h8")

    fun translate(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("translate", strokeWidth, "M4 5h8M8 3v2M6 5c0 4 3 7 6 8M10 5c0 4-3 7-6 8M13 21l4-9 4 9M14.5 18h5")

    /** A circled exclamation mark: something to know. */
    fun info(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("info", strokeWidth, "M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0z", "M12 8v5M12 16h.01")

    /** A circle struck through: not a fit. */
    fun blocked(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("blocked", strokeWidth, "M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0z", "M6 18L18 6")

    fun lightbulb(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon(
            "lightbulb",
            strokeWidth,
            "M9 18h6M10 21h4M12 3a6 6 0 0 0-4 10.5c.8.8 1 1.5 1 2.5h6c0-1 .2-1.7 1-2.5A6 6 0 0 0 12 3z",
        )

    /** A speaker: how Hermes sounds. */
    fun speaker(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("speaker", strokeWidth, "M4 9v6h4l5 4V5L8 9z", "M16.5 9a4 4 0 0 1 0 6")

    /** A speaker with two waves: speaking out loud, as drawn in the voice route. */
    fun speakerLoud(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("speakerLoud", strokeWidth, "M4 9v6h4l5 4V5L8 9z", "M16.5 9a4 4 0 0 1 0 6M19 6.5a7.5 7.5 0 0 1 0 11")

    /** Two stacked rack units: the Hermes server. */
    fun server(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("server", strokeWidth, "M4 5h16v5H4zM4 14h16v5H4z", "M8 7.5h.01M8 16.5h.01")

    /** A stopwatch: timing a test. */
    fun timer(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("timer", strokeWidth, "M20 13a8 8 0 1 1-16 0a8 8 0 1 1 16 0z", "M12 9v4l2 2M10 2h4")

    /** Two curved arrows: check again. */
    fun refresh(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("refresh", strokeWidth, "M20 11a8 8 0 0 0-14.9-3.5M4 4v4h4M4 13a8 8 0 0 0 14.9 3.5M20 20v-4h-4")

    /** A padlock: needs an API key. */
    fun lock(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("lock", strokeWidth, "M7 11V8a5 5 0 0 1 10 0v3M5 11h14v10H5z")

    /** Three dots in a column: more options. Drawn filled. */
    fun moreVertical(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon(
            "moreVertical",
            strokeWidth,
            "M13.8 5a1.8 1.8 0 1 1-3.6 0a1.8 1.8 0 1 1 3.6 0z",
            "M13.8 12a1.8 1.8 0 1 1-3.6 0a1.8 1.8 0 1 1 3.6 0z",
            "M13.8 19a1.8 1.8 0 1 1-3.6 0a1.8 1.8 0 1 1 3.6 0z",
            filled = true,
        )

    /** Wi-Fi arcs: found on this network. */
    fun wifi(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("wifi", strokeWidth, "M5 12.5a10 10 0 0 1 14 0M8.5 16a5 5 0 0 1 7 0M12 19.5h.01")

    fun send(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("send", strokeWidth, "M21 3L10 14", "M21 3l-7 18-4-7-7-4z")

    /** A shield with a tick: stays on this phone. */
    fun shieldCheck(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("shieldCheck", strokeWidth, "M12 3l8 3v6c0 4.5-3.4 8.3-8 9-4.6-.7-8-4.5-8-9V6z", "M8.5 12l2.5 2.5 4.5-5")

    /** Wi-Fi struck through: works offline. */
    fun wifiOff(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("wifiOff", strokeWidth, "M3 3l18 18M8.5 16a5 5 0 0 1 7 0M5 12.5a10 10 0 0 1 4-2.3M14.5 10.2a10 10 0 0 1 4.5 2.3M12 19.5h.01")

    /** A bell: notifications. */
    fun bell(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("bell", strokeWidth, "M6 16V11a6 6 0 0 1 12 0v5l2 2H4z", "M10 20a2 2 0 0 0 4 0")

    /** Three ragged lines: type an address. */
    fun lines(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("lines", strokeWidth, "M4 7h16M4 12h10M4 17h7")
}

private fun icon(
    name: String,
    strokeWidth: Float,
    vararg pathData: String,
    filled: Boolean = false,
): ImageVector {
    val builder = ImageVector.Builder(
        name = name,
        defaultWidth = AppSizes.iconGrid,
        defaultHeight = AppSizes.iconGrid,
        viewportWidth = AppSizes.iconGridUnits,
        viewportHeight = AppSizes.iconGridUnits,
    )
    for (d in pathData) {
        builder.addPath(
            pathData = addPathNodes(d),
            // Fill is none unless asked for, as in the SVG.
            fill = if (filled) SolidColor(AppColors.text) else null,
            stroke = SolidColor(AppColors.text),
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }
    return builder.build()
}

/**
 * Draws an [AppIcons] vector at [size], tinted with [color]. Defaults to the ambient content
 * colour.
 */
@Composable
fun AppIconView(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = AppSizes.iconDefault,
    color: Color = LocalContentColor.current,
) {
    Image(
        painter = rememberVectorPainter(icon),
        contentDescription = null,
        modifier = modifier.size(size),
        colorFilter = ColorFilter.tint(color),
    )
}
