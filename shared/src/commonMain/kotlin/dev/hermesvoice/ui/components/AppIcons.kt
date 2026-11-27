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

    fun send(strokeWidth: Float = AppIconStroke.regular): ImageVector =
        icon("send", strokeWidth, "M21 3L10 14", "M21 3l-7 18-4-7-7-4z")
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
