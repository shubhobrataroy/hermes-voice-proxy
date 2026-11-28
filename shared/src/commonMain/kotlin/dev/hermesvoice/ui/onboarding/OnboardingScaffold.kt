package dev.hermesvoice.ui.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.hermesvoice.onboarding.OnboardingStep
import dev.hermesvoice.resources.Res
import dev.hermesvoice.resources.onboarding_back
import dev.hermesvoice.resources.onboarding_progress
import dev.hermesvoice.resources.onboarding_skip
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.CircleIconButton
import dev.hermesvoice.ui.components.cardShadow
import dev.hermesvoice.ui.finder.IconDisc
import dev.hermesvoice.ui.finder.TextAction
import dev.hermesvoice.ui.finder.finderCaption
import dev.hermesvoice.ui.finder.finderLabel
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppIconStroke
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppSpacing
import dev.hermesvoice.ui.theme.AppText
import org.jetbrains.compose.resources.stringResource

/**
 * The frame of onboarding steps 2–6 (design/Onboard*.dc.html): a back button, progress dots
 * centred between it and Skip, the scrolling [content], and the [bottom] action. The page wash
 * is drawn by the app root. The body scrolls, so nothing is cut off at large font sizes.
 */
@Composable
internal fun OnboardingScaffold(
    step: OnboardingStep,
    onBack: () -> Unit,
    onSkip: (() -> Unit)?,
    bottom: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().testTag("onboarding-${step.name}")) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 12.dp, end = AppSpacing.screen),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(
                icon = AppIcons.chevronLeft(AppIconStroke.bold),
                semanticLabel = stringResource(Res.string.onboarding_back),
                onPressed = onBack,
                raised = true,
                modifier = Modifier.testTag("onboarding-back"),
            )
            ProgressDots(step, Modifier.weight(1f))
            if (onSkip != null) {
                TextAction(stringResource(Res.string.onboarding_skip), onSkip, Modifier.testTag("onboarding-skip"))
            } else {
                Spacer(Modifier.width(48.dp))
            }
        }
        OnboardingBody(content)
        OnboardingBottom(bottom)
    }
}

/** The scrolling middle of a step. */
@Composable
internal fun ColumnScope.OnboardingBody(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = AppSpacing.screen, top = 20.dp, end = AppSpacing.screen, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

/** The pinned call to action at the bottom of a step. */
@Composable
internal fun OnboardingBottom(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = AppSpacing.screen, top = 12.dp, end = AppSpacing.screen, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/**
 * Six dots, the current step's one wide. Read out as one item, "Step 3 of 6", with progress
 * semantics.
 */
@Composable
internal fun ProgressDots(step: OnboardingStep, modifier: Modifier = Modifier) {
    val description = stringResource(Res.string.onboarding_progress, step.number, OnboardingStep.count)
    Row(
        modifier = modifier
            .testTag("onboarding-progress")
            .clearAndSetSemantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = step.number.toFloat(),
                    range = 1f..OnboardingStep.count.toFloat(),
                    steps = OnboardingStep.count - 2,
                )
            },
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OnboardingStep.entries.forEach { s ->
            Box(
                Modifier
                    .size(width = if (s == step) 22.dp else 8.dp, height = 8.dp)
                    .background(if (s <= step) AppColors.accent else AppColors.track, CircleShape),
            )
        }
    }
}

/** A step's light headline and the line under it. */
@Composable
internal fun OnboardingTitle(title: String, subtitle: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = AppText.screenTitle, modifier = Modifier.semantics { heading() })
        if (subtitle != null) Text(subtitle, style = AppText.bodyMuted)
    }
}

/** A white card on the soft shadow, the design's 20 dp corner. */
@Composable
internal fun OnboardingCard(
    modifier: Modifier = Modifier,
    border: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(AppRadius.cardSmall)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .cardShadow(shape)
            .background(AppColors.surface, shape)
            .then(if (border != null) Modifier.border(2.dp, border, shape) else Modifier)
            .clip(shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** An icon disc, a bold title and a muted line: one point of a card. */
@Composable
internal fun IconPoint(
    icon: ImageVector,
    disc: Color,
    tint: Color,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    overline: (@Composable () -> Unit)? = null,
    discSize: Int = 40,
) {
    Row(modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
        IconDisc(icon, disc, tint, size = discSize, glyph = if (discSize >= 48) 22 else 18)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            overline?.invoke()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = finderLabel(15))
                trailing?.invoke()
            }
            Text(body, style = finderCaption(13))
        }
    }
}

/**
 * The winged orb (design/BrandIcon.dc.html, the same artwork as the launcher icon): indigo and
 * violet wings round a white orb with five gradient level bars, on the brand tile, inside a soft
 * glow. [size] is the tile.
 */
@Composable
internal fun BrandOrb(size: Dp, modifier: Modifier = Modifier, glow: Boolean = true) {
    val glowPad = if (glow) size / 6 else 0.dp
    Box(
        modifier = modifier
            .size(size + glowPad * 2)
            .then(
                if (glow) {
                    Modifier.background(
                        Brush.radialGradient(
                            0f to AppColors.gradientEnd.copy(alpha = 0.30f),
                            0.55f to AppColors.gradientStart.copy(alpha = 0.12f),
                            0.72f to AppColors.gradientStart.copy(alpha = 0f),
                        ),
                        CircleShape,
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        val tile = RoundedCornerShape(size * 30 / 132)
        Box(
            Modifier
                .size(size)
                .cardShadow(tile)
                .background(Brush.linearGradient(listOf(AppColors.washTop, AppColors.washBottom)), tile)
                .clip(tile),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                // The artwork lives on the 108-unit adaptive-icon grid; the tile shows 18..90.
                val unit = this.size.width / 72f
                fun p(x: Float, y: Float) = Offset((x - 18f) * unit, (y - 18f) * unit)
                val stroke = Stroke(width = 5f * unit, cap = StrokeCap.Round)
                fun wing(points: List<Float>, color: Color) {
                    val path = Path().apply {
                        moveTo(p(points[0], points[1]).x, p(points[0], points[1]).y)
                        quadraticTo(p(points[2], points[3]).x, p(points[2], points[3]).y, p(points[4], points[5]).x, p(points[4], points[5]).y)
                    }
                    drawPath(path, color, style = stroke)
                }
                val left = AppColors.gradientStart
                val right = AppColors.gradientEnd
                wing(listOf(37f, 50f, 31f, 43f, 27f, 35f), left)
                wing(listOf(36f, 56f, 29f, 52f, 24f, 46f), left)
                wing(listOf(37f, 62f, 31f, 61f, 26f, 57f), left)
                wing(listOf(71f, 50f, 77f, 43f, 81f, 35f), right)
                wing(listOf(72f, 56f, 79f, 52f, 84f, 46f), right)
                wing(listOf(71f, 62f, 77f, 61f, 82f, 57f), right)
                drawCircle(Color.White, radius = 19f * unit, center = p(54f, 56f))
                val bars = Brush.horizontalGradient(listOf(left, right), startX = p(42f, 0f).x, endX = p(66f, 0f).x)
                listOf(43.3f to 53f to 6f, 48.3f to 49f to 14f, 53.3f to 45f to 22f, 58.3f to 49f to 14f, 63.3f to 53f to 6f)
                    .forEach { (xy, h) ->
                        val (x, y) = xy
                        drawRoundRect(
                            brush = bars,
                            topLeft = p(x, y),
                            size = Size(3.4f * unit, h * unit),
                            cornerRadius = CornerRadius(1.7f * unit),
                        )
                    }
            }
        }
    }
}

/** A small rounded tag such as "Needed" or "Optional". */
@Composable
internal fun Badge(text: String, color: Color, background: Color) {
    Text(
        text,
        style = AppText.tag.copy(color = color),
        modifier = Modifier
            .background(background, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** Vertical space. */
@Composable
internal fun Gap(height: Dp) = Spacer(Modifier.height(height))
