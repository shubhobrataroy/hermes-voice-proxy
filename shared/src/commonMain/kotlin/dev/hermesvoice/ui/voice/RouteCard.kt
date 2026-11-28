package dev.hermesvoice.ui.voice

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hermesvoice.ui.components.AppCard
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppText
import dev.hermesvoice.voice.ActiveVoiceRoute
import dev.hermesvoice.voice.VoicePhase

/**
 * Who does the speech work for this session. One line normally; a tap opens a three-step
 * route (listen, answer, speak) that follows [phase]: the step under way is filled and haloed,
 * finished steps carry a check, the next one is dashed. It starts open when the route needs
 * the user's attention (text only, or a route this build cannot run).
 */
@Composable
fun RouteCard(
    route: ActiveVoiceRoute,
    modifier: Modifier = Modifier,
    phase: VoicePhase = VoicePhase.idle,
) {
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
                Column(modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 10.dp)) {
                    RouteStepper(spec = spec, states = stepStates(phase))
                    // The on-device route explains itself through the stepper; the others
                    // keep their sentence, since it says what to do.
                    if (route != ActiveVoiceRoute.onDevice) {
                        Spacer(Modifier.height(10.dp))
                        Text(text = spec.caption, style = AppText.caption)
                    }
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

/** Where a route step stands in the current turn. */
internal enum class StepState { idle, done, active, next }

/** Listening is step 1, Hermes working step 2, speaking step 3; idle shows the route at rest. */
internal fun stepStates(phase: VoicePhase): List<StepState> {
    val at = when (phase) {
        VoicePhase.idle, VoicePhase.preparing -> return List(3) { StepState.idle }
        VoicePhase.listening -> 0
        VoicePhase.thinking -> 1
        VoicePhase.speaking -> 2
    }
    return List(3) { i ->
        when {
            i < at -> StepState.done
            i == at -> StepState.active
            else -> StepState.next
        }
    }
}

private val STEPPER_RADIUS = 14.dp
private val STEP_TOP_PAD = 10.dp
private val STEP_LABEL_GAP = 8.dp
private val STEP_DOT = 40.dp
private val STEP_BORDER = 1.5.dp
private val STEP_HALO_INNER = 5.dp
private val STEP_HALO_OUTER = 10.dp
private val STEP_BADGE = 16.dp
private val CONNECTOR = 2.dp
private val CONNECTOR_DASH = 5.dp

/** Height of the overline line box, so the connector runs through the dots' centres. */
private val OVERLINE_LINE = 13.dp

private const val HALO_INNER_ALPHA = 0.18f
private const val HALO_OUTER_ALPHA = 0.08f

@Composable
private fun RouteStepper(spec: RouteSpec, states: List<StepState>) {
    val columns = spec.steps
    val centreY = STEP_TOP_PAD + OVERLINE_LINE + STEP_LABEL_GAP + STEP_DOT / 2
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(STEPPER_RADIUS))
            .semantics(mergeDescendants = true) {
                contentDescription = "Voice route: " + columns.indices.joinToString(", ") { i ->
                    "${columns[i].title}${stateWord(states[i])}"
                } + ". " + spec.caption
            }
            .testTag("voice-route-stepper")
            .drawBehind {
                val third = size.width / 3
                columns.forEachIndexed { i, step ->
                    drawRect(
                        color = step.owner.wash,
                        topLeft = Offset(third * i, 0f),
                        size = androidx.compose.ui.geometry.Size(third, size.height),
                    )
                }
                // Dashed seams either side of the Hermes column.
                columns.forEachIndexed { i, step ->
                    if (i > 0 && (step.owner != columns[i - 1].owner)) {
                        dashedLine(
                            Offset(third * i, 0f),
                            Offset(third * i, size.height),
                            AppColors.lineDashed,
                            1.dp.toPx(),
                        )
                    }
                }
                val y = centreY.toPx()
                for (i in 0 until columns.size - 1) {
                    val from = Offset(third * i + third / 2, y)
                    val to = Offset(third * (i + 1) + third / 2, y)
                    val reached = states[i + 1] != StepState.next
                    if (reached) {
                        drawLine(
                            brush = Brush.horizontalGradient(
                                listOf(columns[i].owner.strong, columns[i + 1].owner.strong),
                                startX = from.x,
                                endX = to.x,
                            ),
                            start = from,
                            end = to,
                            strokeWidth = CONNECTOR.toPx(),
                        )
                    } else {
                        dashedLine(from, to, AppColors.routeDashed, CONNECTOR.toPx())
                    }
                }
            },
    ) {
        Row(Modifier.fillMaxWidth()) {
            columns.forEachIndexed { i, step ->
                StepColumn(step, states[i], Modifier.weight(1f))
            }
        }
        // "text" chips where the words cross from one side to the other.
        for (i in 1 until columns.size) {
            TextChip(
                fraction = i / columns.size.toFloat(),
                modifier = Modifier.offset(y = centreY - TEXT_CHIP_HEIGHT / 2),
            )
        }
    }
}

private fun stateWord(state: StepState) = when (state) {
    StepState.idle -> ""
    StepState.done -> "done"
    StepState.active -> "in progress"
    StepState.next -> "next"
}.let { if (it.isEmpty()) it else ", $it" }

private fun DrawScope.dashedLine(from: Offset, to: Offset, color: Color, width: Float) {
    drawLine(
        color = color,
        start = from,
        end = to,
        strokeWidth = width,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(CONNECTOR_DASH.toPx(), CONNECTOR_DASH.toPx())),
    )
}

@Composable
private fun StepColumn(step: StepSpec, state: StepState, modifier: Modifier) {
    Column(
        modifier = modifier.padding(start = 4.dp, top = STEP_TOP_PAD, end = 4.dp, bottom = STEP_TOP_PAD),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = step.owner.label.uppercase(),
            style = AppText.overline.copy(color = step.owner.text),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(STEP_LABEL_GAP))
        StepDot(step, state)
        Spacer(Modifier.height(6.dp))
        Text(
            text = step.title,
            style = AppText.caption.copy(color = AppColors.text, fontWeight = FontWeight.SemiBold, lineHeight = 16.sp),
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
        Text(
            text = step.caption,
            style = AppText.micro.copy(color = AppColors.routeCaption),
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

@Composable
private fun StepDot(step: StepSpec, state: StepState) {
    val strong = step.owner.strong
    Box(Modifier.size(STEP_DOT)) {
        val dot = when (state) {
            StepState.active -> Modifier
                .drawBehind {
                    val r = size.minDimension / 2
                    drawCircle(strong.copy(alpha = HALO_OUTER_ALPHA), r + STEP_HALO_OUTER.toPx())
                    drawCircle(strong.copy(alpha = HALO_INNER_ALPHA), r + STEP_HALO_INNER.toPx())
                }
                .background(strong, CircleShape)
            StepState.next -> Modifier
                .background(AppColors.surface, CircleShape)
                .drawBehind {
                    val w = STEP_BORDER.toPx()
                    drawCircle(
                        color = AppColors.disabled,
                        radius = size.minDimension / 2 - w / 2,
                        style = Stroke(
                            width = w,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
                        ),
                    )
                }
            StepState.done, StepState.idle -> Modifier
                .background(AppColors.surface, CircleShape)
                .border(STEP_BORDER, strong, CircleShape)
        }
        Box(Modifier.size(STEP_DOT).then(dot), contentAlignment = Alignment.Center) {
            AppIconView(
                icon = step.icon,
                size = 18.dp,
                color = when (state) {
                    StepState.active -> AppColors.onPrimary
                    StepState.next -> AppColors.muted
                    else -> strong
                },
            )
        }
        if (state == StepState.done) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 4.dp, y = 4.dp)
                    .size(STEP_BADGE)
                    .background(step.owner.wash, CircleShape)
                    .padding(2.dp)
                    .background(strong, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                AppIconView(icon = AppIcons.check(3.5f), size = 9.dp, color = AppColors.onPrimary)
            }
        }
    }
}

private val TEXT_CHIP_HEIGHT: Dp = 18.dp

/** A small "text →" chip centred at [fraction] of the stepper's width. */
@Composable
private fun TextChip(fraction: Float, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minWidth = 0))
                val x = (constraints.maxWidth * fraction - placeable.width / 2f).toInt()
                layout(constraints.maxWidth, placeable.height) { placeable.place(x, 0) }
            }
            .height(TEXT_CHIP_HEIGHT)
            .background(AppColors.surface, RoundedCornerShape(TEXT_CHIP_HEIGHT / 2))
            .border(1.dp, AppColors.chipLine, RoundedCornerShape(TEXT_CHIP_HEIGHT / 2))
            .padding(horizontal = 6.dp)
            .clearAndSetSemantics {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("text", style = AppText.mono(10.sp, AppColors.subtle))
        Spacer(Modifier.width(3.dp))
        AppIconView(icon = AppIcons.arrowRight(2.4f), size = 10.dp, color = AppColors.subtle)
    }
}

/** Who does a step: the phone (teal) or Hermes (indigo). */
private enum class Owner(val label: String, val strong: Color, val text: Color, val wash: Color) {
    phone("This phone", AppColors.device, AppColors.onDeviceSoft, AppColors.routePhoneWash),
    hermes("Hermes", AppColors.accent, AppColors.onAccentSoft, AppColors.routeHermesWash),
}

private class StepSpec(val owner: Owner, val title: String, val caption: String, val icon: ImageVector)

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

private fun specFor(route: ActiveVoiceRoute): RouteSpec = when (route) {
    ActiveVoiceRoute.onDevice -> RouteSpec(
        label = "On-device voice",
        summary = "Your voice stays on this phone",
        icon = AppIcons.phone(2f),
        color = AppColors.device,
        tint = AppColors.deviceSoft,
        steps = listOf(
            StepSpec(Owner.phone, "Listens", "Speech to text", AppIcons.mic(2f)),
            StepSpec(Owner.hermes, "Answers", "Text in, text out", AppIcons.server(2f)),
            StepSpec(Owner.phone, "Speaks", "Text to speech", AppIcons.speakerLoud(2f)),
        ),
        caption = "Only text goes to Hermes; this server has no voice model.",
    )
    ActiveVoiceRoute.hermesNative -> RouteSpec(
        label = "Hermes native voice",
        summary = "The server listens and speaks",
        icon = AppIcons.spark(2f),
        color = AppColors.accent,
        tint = AppColors.accentSoft,
        steps = listOf(
            StepSpec(Owner.phone, "Mic", "Sends audio", AppIcons.mic(2f)),
            StepSpec(Owner.hermes, "Voice model", "Hears and answers", AppIcons.server(2f)),
            StepSpec(Owner.phone, "Speaker", "Plays audio", AppIcons.speakerLoud(2f)),
        ),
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
        steps = listOf(
            StepSpec(Owner.phone, "You type", "Keyboard", AppIcons.chat(2f)),
            StepSpec(Owner.hermes, "Answers", "Text in, text out", AppIcons.server(2f)),
            StepSpec(Owner.phone, "You read", "On screen", AppIcons.chat(2f)),
        ),
        caption = "This server has no voice model and the route is set to Always " +
            "Hermes. Use the Chat tab, or change the route in Settings.",
    )
}
