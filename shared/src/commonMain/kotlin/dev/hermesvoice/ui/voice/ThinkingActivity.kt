package dev.hermesvoice.ui.voice

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppText
import dev.hermesvoice.voice.ThinkingView

/** Compact "what is the agent doing" block shown while Hermes is thinking. */
@Composable
fun ThinkingActivity(view: ThinkingView, holdingLine: String, modifier: Modifier = Modifier) {
    val steps = if (view.steps.size > 4) view.steps.subList(view.steps.size - 4, view.steps.size) else view.steps
    Column(modifier = modifier.fillMaxWidth().testTag("thinking-activity")) {
        for (step in steps) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                    if (step.done) {
                        AppIconView(
                            icon = AppIcons.check(),
                            size = 14.dp,
                            color = AppColors.amber,
                            modifier = Modifier.testTag("thinking-step-check"),
                        )
                    } else {
                        CircularProgressIndicator(
                            modifier = Modifier.size(10.dp).testTag("thinking-step-spinner"),
                            color = AppColors.amber,
                            strokeWidth = 1.5.dp,
                            trackColor = AppColors.transparent,
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = step.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = AppText.body.copy(
                        fontSize = 13.sp,
                        color = if (step.done) AppColors.muted else AppColors.text,
                    ),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (view.reasoning.isNotEmpty()) {
            Text(
                text = view.reasoning,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = AppText.caption.copy(
                    lineHeight = (12 * 1.4f).sp,
                    fontStyle = FontStyle.Italic,
                ),
                modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
            )
        }
        if (holdingLine.isNotEmpty()) {
            Row(
                modifier = Modifier.padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val speaker = remember { volumeUp() }
                AppIconView(icon = speaker, size = 14.dp, color = AppColors.muted)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "“$holdingLine”",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = AppText.bodyMuted.copy(fontSize = 13.sp),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** The filled "volume up" glyph; the design's icon set has no speaker. */
private fun volumeUp(): ImageVector = ImageVector.Builder(
    name = "volume_up",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).addPath(
    pathData = addPathNodes(
        "M3 9v6h4l5 5V4L7 9H3zm13.5 3c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 " +
            "2.5-4.02zM14 3.23v2.06c2.89.86 5 3.54 5 6.71s-2.11 5.85-5 6.71v2.06c4.01-.91 " +
            "7-4.49 7-8.77s-2.99-7.86-7-8.77z",
    ),
    fill = SolidColor(AppColors.text),
).build()
