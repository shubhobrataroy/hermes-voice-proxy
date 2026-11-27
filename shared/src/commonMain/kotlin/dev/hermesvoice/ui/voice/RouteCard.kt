package dev.hermesvoice.ui.voice

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hermesvoice.ui.components.AppCard
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.SectionLabel
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppText
import dev.hermesvoice.voice.ActiveVoiceRoute

/** "VOICE ROUTE" card: who does the speech work for this session. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RouteCard(route: ActiveVoiceRoute, modifier: Modifier = Modifier) {
    val spec = specFor(route)
    AppCard(
        modifier = modifier.fillMaxWidth().testTag("voice-route-card"),
        padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionLabel("Voice route")
                Spacer(Modifier.width(8.dp))
                Text(
                    text = spec.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = AppText.caption.copy(fontWeight = FontWeight.SemiBold, color = spec.labelColor),
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                spec.chips.forEachIndexed { i, chip ->
                    if (i > 0) {
                        AppIconView(
                            icon = AppIcons.arrowRight(2f),
                            size = 14.dp,
                            color = AppColors.muted,
                        )
                    }
                    Chip(chip)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(text = spec.caption, style = captionStyle(AppColors.muted))
            if (spec.warning != null) {
                Spacer(Modifier.height(4.dp))
                Text(text = spec.warning, style = captionStyle(AppColors.danger))
            }
        }
    }
}

@Composable
private fun captionStyle(color: Color) =
    AppText.caption.copy(lineHeight = (12 * 1.45f).sp, color = color)

private class ChipSpec(val text: String, val color: Color)

private class RouteSpec(
    val label: String,
    val labelColor: Color,
    val chips: List<ChipSpec>,
    val caption: String,
    val warning: String? = null,
)

private fun specFor(route: ActiveVoiceRoute): RouteSpec = when (route) {
    ActiveVoiceRoute.onDevice -> RouteSpec(
        label = "On-device voice",
        labelColor = AppColors.teal,
        chips = listOf(
            ChipSpec("ASR", AppColors.teal),
            ChipSpec("Hermes agent", AppColors.amber),
            ChipSpec("TTS", AppColors.teal),
        ),
        caption = "This server has no voice model. Speech is recognised and spoken " +
            "on this phone; only text goes to Hermes.",
    )
    ActiveVoiceRoute.hermesNative -> RouteSpec(
        label = "Hermes native voice",
        labelColor = AppColors.amber,
        chips = listOf(
            ChipSpec("Mic", AppColors.text),
            ChipSpec("Hermes voice model", AppColors.amber),
            ChipSpec("Speaker", AppColors.text),
        ),
        caption = "Audio streams straight to the server's voice model. On-device " +
            "models stay idle.",
        warning = "Not supported by this build yet.",
    )
    ActiveVoiceRoute.textOnly -> RouteSpec(
        label = "Text only",
        labelColor = AppColors.muted,
        chips = listOf(
            ChipSpec("Keyboard", AppColors.text),
            ChipSpec("Hermes agent", AppColors.amber),
            ChipSpec("Text", AppColors.text),
        ),
        caption = "This server has no voice model and the route is set to Always " +
            "Hermes. Use the Chat tab, or change the route in Settings.",
    )
}

@Composable
private fun Chip(spec: ChipSpec) {
    val bordered = spec.color != AppColors.text
    Text(
        text = spec.text,
        style = AppText.caption.copy(fontWeight = FontWeight.Medium, color = spec.color),
        modifier = Modifier
            .border(
                AppSizes.borderWidth,
                if (bordered) spec.color else AppColors.line,
                RoundedCornerShape(8.dp),
            )
            .padding(horizontal = 9.dp, vertical = 6.dp),
    )
}
