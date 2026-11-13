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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.voice.VoicePhase
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

private val listeningShape = listOf(18f, 34f, 52f, 28f, 64f, 40f, 56f, 24f, 14f)
private val speakingShape = listOf(30f, 58f, 42f, 70f, 36f, 62f, 48f, 26f, 40f)
private const val RestHeight = 8f
private const val BarCount = 9

/** One bar rises at a time, 150 ms each. */
private const val ThinkingLoopMillis = 150 * 9
private const val SpeakingLoopMillis = 1600

/** Flutter's Curves.easeOut, used for the bars' height and colour changes. */
private val EaseOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
private const val BarAnimationMillis = 120

/**
 * The 216dp ring around a 168dp disc with nine animated bars.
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
        VoicePhase.idle, VoicePhase.listening -> OrbFace(phase, level, 0f, modifier)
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
    VoicePhase.idle -> List(BarCount) { RestHeight }
}

@Composable
private fun OrbFace(phase: VoicePhase, level: Double, progress: Float, modifier: Modifier) {
    val barColor by animateColorAsState(
        targetValue = when (phase) {
            VoicePhase.listening, VoicePhase.thinking -> AppColors.amber
            VoicePhase.speaking -> AppColors.text
            VoicePhase.idle -> AppColors.muted
        },
        animationSpec = tween(BarAnimationMillis, easing = EaseOut),
        label = "voice-orb-bar-color",
    )
    val targets = barHeights(phase, level, progress)
    val heights = targets.map { target ->
        animateFloatAsState(
            targetValue = target,
            animationSpec = tween(BarAnimationMillis, easing = EaseOut),
            label = "voice-orb-bar",
        ).value
    }
    val ringColor = if (phase == VoicePhase.listening) AppColors.amber else AppColors.line

    Box(
        modifier = modifier
            .size(216.dp)
            .clearAndSetSemantics { }
            .drawBehind {
                val hairline = 1.dp.toPx()
                val center = Offset(size.width / 2f, size.height / 2f)
                // Borders sit inside the box, as a decoration border does.
                drawCircle(
                    color = ringColor,
                    radius = size.width / 2f - hairline / 2f,
                    center = center,
                    style = Stroke(hairline),
                )
                val discRadius = 84.dp.toPx()
                drawCircle(AppColors.surface, radius = discRadius, center = center)
                drawCircle(
                    color = AppColors.line,
                    radius = discRadius - hairline / 2f,
                    center = center,
                    style = Stroke(hairline),
                )
                val barWidth = 5.dp.toPx()
                val gap = 6.dp.toPx()
                val rowWidth = BarCount * barWidth + (BarCount - 1) * gap
                val left = center.x - rowWidth / 2f
                for (i in 0 until BarCount) {
                    val h = heights[i].dp.toPx()
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(left + i * (barWidth + gap), center.y - h / 2f),
                        size = Size(barWidth, h),
                        cornerRadius = CornerRadius(3.dp.toPx()),
                    )
                }
            },
    )
}
