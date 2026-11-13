package dev.hermesvoice.ui.voice

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hermesvoice.connection.ConnectionStatus
import dev.hermesvoice.connection.ServerConnectionState
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.CircleIconButton
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppText
import dev.hermesvoice.voice.ActiveVoiceRoute
import dev.hermesvoice.voice.VoicePhase
import dev.hermesvoice.voice.VoiceSessionState
import kotlinx.coroutines.delay
import kotlin.math.min

/**
 * What the Voice screen can ask for. The orchestrator wires these to the voice session
 * controller and to navigation.
 *
 * @property onTalk the big amber button (start talking, done talking, interrupt).
 * @property onToggleMute the mute button.
 * @property onEnd the end-session button; only enabled while a session is active.
 * @property onOpenConnection the host chip in the header (opens the Connect screen).
 * @property onOpenTranscript the transcript button in the header (opens Chat).
 */
class VoiceScreenActions(
    val onTalk: () -> Unit,
    val onToggleMute: () -> Unit,
    val onEnd: () -> Unit,
    val onOpenConnection: () -> Unit,
    val onOpenTranscript: () -> Unit,
)

/** The Voice session screen (content only; the shell provides nav and safe area). */
@Composable
fun VoiceScreen(
    session: VoiceSessionState,
    route: ActiveVoiceRoute,
    connection: ServerConnectionState,
    actions: VoiceScreenActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize().background(AppColors.background)) {
        Header(
            connection = connection,
            onOpenConnection = actions.onOpenConnection,
            onOpenTranscript = actions.onOpenTranscript,
            modifier = Modifier.padding(start = 20.dp, top = 20.dp, end = 20.dp),
        )
        RouteCard(
            route = route,
            modifier = Modifier.padding(start = 20.dp, top = 16.dp, end = 20.dp),
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Middle(
                session = session,
                modifier = Modifier.padding(horizontal = 20.dp).scaleDownToFit(),
            )
        }
        Controls(
            session = session,
            actions = actions,
            modifier = Modifier.padding(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 18.dp),
        )
    }
}

/**
 * Lays the content out at the full available width with unlimited height, then scales it
 * down (never up) to fit, centred, like Flutter's `FittedBox(fit: BoxFit.scaleDown)`.
 */
private fun Modifier.scaleDownToFit(): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val placeable = measurable.measure(
        Constraints(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = Constraints.Infinity),
    )
    val boxHeight = if (constraints.hasBoundedHeight) constraints.maxHeight else placeable.height
    val scale = if (placeable.width == 0 || placeable.height == 0) {
        1f
    } else {
        min(1f, min(width.toFloat() / placeable.width, boxHeight.toFloat() / placeable.height))
    }
    layout(width, boxHeight) {
        placeable.placeWithLayer((width - placeable.width) / 2, (boxHeight - placeable.height) / 2) {
            scaleX = scale
            scaleY = scale
        }
    }
}

// ------------------------------------------------------------------- header

@Composable
private fun Header(
    connection: ServerConnectionState,
    onOpenConnection: () -> Unit,
    onOpenTranscript: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (dot, word) = when (connection.status) {
        ConnectionStatus.connected -> AppColors.amber to "Connected"
        ConnectionStatus.checking -> AppColors.muted to "Connecting…"
        ConnectionStatus.disconnected -> AppColors.danger to "Not connected"
        ConnectionStatus.failed -> AppColors.danger to "Connection failed"
    }
    val host = connection.hostLabel.ifEmpty { "No server" }

    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            val shape = RoundedCornerShape(22.dp)
            Row(
                modifier = Modifier
                    .testTag("voice-connection-chip")
                    .heightIn(min = 44.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "Connection: $host, $word. Open connection settings"
                    }
                    .background(AppColors.surface, shape)
                    .border(AppSizes.borderWidth, AppColors.line, shape)
                    .clickable(
                        role = Role.Button,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onOpenConnection,
                    )
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.size(8.dp).background(dot, CircleShape))
                Spacer(Modifier.width(10.dp))
                Text(
                    text = host,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = AppText.mono(13.sp),
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = word,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = AppText.caption,
                    modifier = Modifier.widthIn(max = 110.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        CircleIconButton(
            icon = AppIcons.chat(),
            semanticLabel = "Open transcript",
            onPressed = onOpenTranscript,
            modifier = Modifier.testTag("voice-open-transcript"),
        )
    }
}

// ------------------------------------------------------------------- middle

@Composable
private fun Middle(session: VoiceSessionState, modifier: Modifier = Modifier) {
    val phase = session.phase
    val thinkingView = session.thinking
    val (label, hint) = when (phase) {
        VoicePhase.listening -> "Listening" to "Speak naturally. Pause when you are done."
        VoicePhase.thinking ->
            (thinkingView.headline.ifEmpty { "Thinking" }) to "Hermes is working on it."
        VoicePhase.speaking -> "Speaking" to "Tap the mic to interrupt."
        VoicePhase.idle ->
            if (session.muted) {
                "Microphone muted" to "Tap the mic to unmute and talk."
            } else {
                "Ready" to "Tap the mic to talk."
            }
    }
    val userText =
        if (phase == VoicePhase.listening && session.partialTranscript.isNotEmpty()) {
            session.partialTranscript
        } else {
            session.lastUserText
        }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            VoiceOrb(phase = phase, level = session.level)
        }
        Spacer(Modifier.size(18.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = label,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = AppText.h1,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.size(4.dp))
            if (phase == VoicePhase.thinking) {
                ThinkingHint(base = hint)
            } else {
                HintText(hint)
            }
        }
        Spacer(Modifier.size(18.dp))
        if (phase == VoicePhase.thinking) {
            ThinkingActivity(
                view = thinkingView,
                holdingLine = session.holdingLine,
                modifier = Modifier.padding(bottom = 14.dp),
            )
        }
        if (userText.isNotEmpty()) {
            TranscriptLine(name = "You", nameColor = AppColors.text, text = userText)
        }
        if (userText.isNotEmpty() && (session.error != null || session.lastReplyText.isNotEmpty())) {
            Spacer(Modifier.size(8.dp))
        }
        if (session.error != null) {
            Text(
                text = session.error,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                style = lineStyle(AppColors.danger),
                modifier = Modifier.testTag("voice-error"),
            )
        } else if (session.lastReplyText.isNotEmpty()) {
            TranscriptLine(name = "Hermes", nameColor = AppColors.amber, text = session.lastReplyText)
        }
    }
}

@Composable
private fun lineStyle(color: Color): TextStyle =
    AppText.body.copy(fontSize = 14.sp, lineHeight = (14 * 1.45f).sp, color = color)

@Composable
private fun HintText(text: String) {
    Text(
        text = text,
        textAlign = TextAlign.Center,
        style = AppText.body.copy(fontSize = 13.sp, color = AppColors.muted),
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * Thinking hint with an elapsed-seconds suffix after 8 s. The ticker exists only while this
 * is in the composition (the thinking phase).
 */
@Composable
private fun ThinkingHint(base: String) {
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            seconds++
        }
    }
    HintText(if (seconds >= 8) "$base $seconds s" else base)
}

private fun tail(text: String): String {
    val max = 160
    if (text.length <= max) return text
    return "…" + text.substring(text.length - max)
}

@Composable
private fun TranscriptLine(name: String, nameColor: Color, text: String) {
    val styled: AnnotatedString = buildAnnotatedString {
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = nameColor)) { append(name) }
        append("  ${tail(text)}")
    }
    Text(
        text = styled,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Start,
        style = lineStyle(AppColors.muted),
        modifier = Modifier.fillMaxWidth(),
    )
}

// ----------------------------------------------------------------- controls

@Composable
private fun Controls(
    session: VoiceSessionState,
    actions: VoiceScreenActions,
    modifier: Modifier = Modifier,
) {
    val phase = session.phase
    val busy = phase == VoicePhase.thinking || phase == VoicePhase.speaking
    val talkLabel = when (phase) {
        VoicePhase.idle -> "Start talking"
        VoicePhase.listening -> "Done talking"
        VoicePhase.thinking, VoicePhase.speaking -> "Interrupt Hermes"
    }
    val muted = session.muted
    val idle = phase == VoicePhase.idle

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundButton(
            tag = "voice-mute",
            size = 52.dp,
            label = if (muted) "Unmute microphone" else "Mute microphone",
            icon = AppIcons.micOff(),
            iconColor = if (muted) AppColors.danger else AppColors.text,
            borderColor = if (muted) AppColors.danger else AppColors.line,
            onTap = actions.onToggleMute,
        )
        Spacer(Modifier.width(28.dp))
        RoundButton(
            tag = "voice-talk",
            size = 76.dp,
            label = talkLabel,
            icon = if (busy) AppIcons.stop() else AppIcons.mic(),
            iconSize = 30.dp,
            iconColor = AppColors.onAmber,
            fill = AppColors.amber,
            borderColor = null,
            scaleOnPress = true,
            onTap = actions.onTalk,
        )
        Spacer(Modifier.width(28.dp))
        RoundButton(
            tag = "voice-end",
            size = 52.dp,
            label = "End session",
            icon = AppIcons.close(),
            iconColor = AppColors.danger,
            borderColor = AppColors.line,
            onTap = if (idle) null else actions.onEnd,
            modifier = Modifier.alpha(if (idle) 0.4f else 1f),
        )
    }
}

@Composable
private fun RoundButton(
    tag: String,
    size: Dp,
    label: String,
    icon: ImageVector,
    iconColor: Color,
    borderColor: Color?,
    onTap: (() -> Unit)?,
    modifier: Modifier = Modifier,
    iconSize: Dp = 22.dp,
    fill: Color = AppColors.surface,
    scaleOnPress: Boolean = false,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (scaleOnPress && pressed) 0.96f else 1f,
        animationSpec = tween(90),
        label = "voice-round-button-scale",
    )
    Box(
        modifier = modifier
            .testTag(tag)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                if (onTap == null) disabled()
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .size(size)
            .background(fill, CircleShape)
            .then(
                if (borderColor == null) Modifier
                else Modifier.border(AppSizes.borderWidth, borderColor, CircleShape),
            )
            .clickable(
                enabled = onTap != null,
                role = Role.Button,
                interactionSource = source,
                indication = null,
            ) { onTap?.invoke() },
        contentAlignment = Alignment.Center,
    ) {
        AppIconView(icon = icon, size = iconSize, color = iconColor)
    }
}
