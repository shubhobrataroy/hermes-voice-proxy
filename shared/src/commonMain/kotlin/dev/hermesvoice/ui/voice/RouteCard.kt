package dev.hermesvoice.ui.voice

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hermesvoice.ui.components.AppCard
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.Pill
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppText
import dev.hermesvoice.voice.ActiveVoiceRoute

/**
 * Who does the speech work for this session. One line normally; a tap opens the steps and
 * the explanation. It starts open when the route needs the user's attention (text only, or a
 * route this build cannot run).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RouteCard(route: ActiveVoiceRoute, modifier: Modifier = Modifier) {
    val spec = specFor(route)
    var open by rememberSaveable(route) { mutableStateOf(route != ActiveVoiceRoute.onDevice) }
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "voice-route-chevron")

    AppCard(
        modifier = modifier.fillMaxWidth().testTag("voice-route-card"),
        padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        radius = AppRadius.cardSmall,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("voice-route-toggle")
                    .semantics(mergeDescendants = true) {
                        contentDescription = "${spec.label}. ${spec.summary}"
                        stateDescription = if (open) "Details shown" else "Details hidden"
                    }
                    .clickable(
                        role = Role.Button,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { open = !open },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(32.dp).background(spec.tint, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    AppIconView(icon = spec.icon, size = 16.dp, color = spec.color)
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = spec.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = AppText.body.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        text = spec.summary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = AppText.caption,
                    )
                }
                Spacer(Modifier.width(8.dp))
                AppIconView(
                    icon = AppIcons.chevronDown(2f),
                    size = 18.dp,
                    color = AppColors.muted,
                    modifier = Modifier.rotate(turn),
                )
            }
            AnimatedVisibility(visible = open) {
                Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        spec.steps.forEachIndexed { i, step ->
                            // The arrow travels with the step it points at, so a wrapped row
                            // never ends on a lone arrow.
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (i > 0) {
                                    AppIconView(
                                        icon = AppIcons.arrowRight(2f),
                                        size = 14.dp,
                                        color = AppColors.muted,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Pill(text = step.text, color = step.color, background = step.tint)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(text = spec.caption, style = AppText.caption)
                }
            }
            if (spec.warning != null) {
                Text(
                    text = spec.warning,
                    style = AppText.caption.copy(color = AppColors.danger),
                    modifier = Modifier.padding(bottom = 12.dp),
                )
            }
        }
    }
}

private class StepSpec(val text: String, val color: Color, val tint: Color)

private class RouteSpec(
    val label: String,
    val summary: String,
    val icon: ImageVector,
    val color: Color,
    val tint: Color,
    val steps: List<StepSpec>,
    val caption: String,
    val warning: String? = null,
)

private fun onPhone(text: String) = StepSpec(text, AppColors.onDeviceSoft, AppColors.deviceSoft)
private fun onHermes(text: String) = StepSpec(text, AppColors.onAccentSoft, AppColors.accentSoft)
private fun plain(text: String) = StepSpec(text, AppColors.text, AppColors.surface2)

private fun specFor(route: ActiveVoiceRoute): RouteSpec = when (route) {
    ActiveVoiceRoute.onDevice -> RouteSpec(
        label = "On-device voice",
        summary = "Your voice stays on this phone",
        icon = AppIcons.phone(2f),
        color = AppColors.device,
        tint = AppColors.deviceSoft,
        steps = listOf(onPhone("Phone listens"), onHermes("Hermes answers"), onPhone("Phone speaks")),
        caption = "This server has no voice model. Speech is recognised and spoken " +
            "on this phone; only text goes to Hermes.",
    )
    ActiveVoiceRoute.hermesNative -> RouteSpec(
        label = "Hermes native voice",
        summary = "The server listens and speaks",
        icon = AppIcons.spark(2f),
        color = AppColors.accent,
        tint = AppColors.accentSoft,
        steps = listOf(plain("Mic"), onHermes("Hermes voice model"), plain("Speaker")),
        caption = "Audio streams straight to the server's voice model. On-device " +
            "models stay idle.",
        warning = "Not supported by this build yet.",
    )
    ActiveVoiceRoute.textOnly -> RouteSpec(
        label = "Text only",
        summary = "Voice is off for this server",
        icon = AppIcons.chat(2f),
        color = AppColors.muted,
        tint = AppColors.surface2,
        steps = listOf(plain("Keyboard"), onHermes("Hermes answers"), plain("Text")),
        caption = "This server has no voice model and the route is set to Always " +
            "Hermes. Use the Chat tab, or change the route in Settings.",
    )
}
