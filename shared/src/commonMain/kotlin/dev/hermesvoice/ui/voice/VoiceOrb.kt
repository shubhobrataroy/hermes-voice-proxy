package dev.hermesvoice.ui.voice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.voice.VoicePhase
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

private val listeningShape = listOf(16f, 30f, 46f, 26f, 56f, 36f, 50f, 22f, 14f)
private val speakingShape = listOf(26f, 50f, 36f, 60f, 32f, 54f, 42f, 24f, 34f)
private const val RestHeight = 8f
private const val BarCount = 9

/** One bar rises at a time, 150 ms each. */
private const val ThinkingLoopMillis = 150 * 9
private const val SpeakingLoopMillis = 1600

/** Ease-out easing, used for the bars' height and colour changes. */
private val EaseOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
private const val BarAnimationMillis = 120
private const val GlowAnimationMillis = 260

/**
 * A soft periwinkle glow around a white 144dp disc with nine animated bars. The whole orb
 * is 216dp.
 *
 * A looping animation runs only in the thinking and speaking phases.
 */
@Composable
fun VoiceOrb(phase: VoicePhase, level: Double, modifier: Modifier = Modifier) {
    when (phase) {
        VoicePhase.thinking -> key(phase) {
            OrbFace(phase, level, loopProgress(ThinkingLoopMillis), modifier)
        }
        VoicePhase.speaking -> key(phase) {
            OrbFace(phase, level, loopProgress(SpeakingLoopMillis), modifier)
        }
        VoicePhase.idle, VoicePhase.preparing, VoicePhase.listening -> OrbFace(phase, level, 0f, modifier)
    }
}

/** A value that runs 0 to 1 repeatedly with the given period. */
@Composable
private fun loopProgress(periodMillis: Int): Float {
    val transition = rememberInfiniteTransition(label = "voice-orb")
    val value by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(periodMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "voice-orb-progress",
    )
    return value
}

private fun barHeights(phase: VoicePhase, level: Double, progress: Float): List<Float> = when (phase) {
    VoicePhase.listening -> {
        val gain = 0.25f + 0.75f * level.coerceIn(0.0, 1.0).toFloat()
        listeningShape.map { RestHeight + (it - RestHeight) * gain }
    }
    VoicePhase.thinking -> {
        val active = floor(progress * BarCount).toInt() % BarCount
        List(BarCount) { i -> if (i == active) 16f else RestHeight }
    }
    VoicePhase.speaking -> List(BarCount) { i ->
        speakingShape[i] * (1f + 0.3f * sin(2f * PI.toFloat() * progress + i * 0.9f))
    }
    VoicePhase.idle, VoicePhase.preparing -> List(BarCount) { RestHeight }
}

@Composable
private fun OrbFace(phase: VoicePhase, level: Double, progress: Float, modifier: Modifier) {
    val live = phase != VoicePhase.idle && phase != VoicePhase.preparing
    val targets = barHeights(phase, level, progress)
    val heights = targets.map { target ->
        animateFloatAsState(
            targetValue = target,
            animationSpec = tween(BarAnimationMillis, easing = EaseOut),
            label = "voice-orb-bar",
        ).value
    }
    // The glow behind the disc: faint at rest, full while a turn is running, and it swells
    // with the voice while listening.
    val glowAlpha by animateFloatAsState(
        targetValue = if (live) 0.55f else 0.22f,
        animationSpec = tween(GlowAnimationMillis, easing = EaseOut),
        label = "voice-orb-glow-alpha",
    )
    val glowScale by animateFloatAsState(
        targetValue = when (phase) {
            VoicePhase.listening -> 0.96f + 0.12f * level.coerceIn(0.0, 1.0).toFloat()
        VoicePhase.idle, VoicePhase.preparing -> 1f
            VoicePhase.thinking, VoicePhase.speaking -> 1.04f
        },
        animationSpec = tween(GlowAnimationMillis, easing = EaseOut),
        label = "voice-orb-glow-scale",
    )
    val restColor by animateColorAsState(
        targetValue = if (live) AppColors.transparent else AppColors.idleBar,
        animationSpec = tween(BarAnimationMillis, easing = EaseOut),
        label = "voice-orb-rest-color",
    )

    Box(
        modifier = modifier
            .size(216.dp)
            .clearAndSetSemantics { }
            .drawBehind {
                val center = Offset(size.width / 2f, size.height / 2f)
                val glowRadius = size.width / 2f * glowScale
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to AppColors.gradientEnd.copy(alpha = glowAlpha),
                        // The disc covers the centre; this stop sits just outside its edge.
                        0.7f to AppColors.gradientStart.copy(alpha = glowAlpha * 0.6f),
                        1f to AppColors.gradientStart.copy(alpha = 0f),
                        center = center,
                        radius = glowRadius,
                    ),
                    radius = glowRadius,
                    center = center,
                )
                val discRadius = 72.dp.toPx()
                drawCircle(AppColors.surface, radius = discRadius, center = center)

                val barWidth = 5.dp.toPx()
                val gap = 6.dp.toPx()
                val rowWidth = BarCount * barWidth + (BarCount - 1) * gap
                val left = center.x - rowWidth / 2f
                val gradient = Brush.horizontalGradient(
                    colors = listOf(AppColors.gradientStart, AppColors.gradientEnd),
                    startX = left,
                    endX = left + rowWidth,
                )
                for (i in 0 until BarCount) {
                    val h = heights[i].dp.toPx()
                    val topLeft = Offset(left + i * (barWidth + gap), center.y - h / 2f)
                    val barSize = Size(barWidth, h)
                    val corner = CornerRadius(barWidth / 2f)
                    if (live) drawRoundRect(gradient, topLeft, barSize, corner)
                    else drawRoundRect(restColor, topLeft, barSize, corner)
                }
            },
    )
}
