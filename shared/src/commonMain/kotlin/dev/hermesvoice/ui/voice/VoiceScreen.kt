package dev.hermesvoice.ui.voice

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import dev.hermesvoice.ui.components.AppCard
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.CircleIconButton
import dev.hermesvoice.ui.components.cardShadow
import dev.hermesvoice.ui.theme.AppBrushes
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppRadius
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
 * @property onTalk the big round button (start talking, done talking, interrupt).
 * @property onToggleMute the mute button.
 * @property onEnd the end-session button; only enabled while a session is active.
 * @property onOpenConnection opens Servers when no profile is selected.
 * @property onOpenProfiles opens the profile switcher when a profile is selected.
 * @property onOpenTranscript the transcript button in the header (opens Chat).
 */
class VoiceScreenActions(
    val onTalk: () -> Unit,
    val onToggleMute: () -> Unit,
    val onEnd: () -> Unit,
    val onOpenConnection: () -> Unit,
    val onOpenTranscript: () -> Unit,
    val onOpenProfiles: (() -> Unit)? = null,
)

/** The Voice session screen (content only; the shell provides nav and safe area). */
@Composable
fun VoiceScreen(
    session: VoiceSessionState,
    route: ActiveVoiceRoute,
    connection: ServerConnectionState,
    actions: VoiceScreenActions,
    modifier: Modifier = Modifier,
    profileLabel: String? = null,
    profileName: String? = null,
    serverName: String? = null,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val header: @Composable (Modifier) -> Unit = { m ->
            Header(
                connection = connection,
                profileLabel = profileLabel,
                profileName = profileName,
                serverName = serverName,
                onOpenConnection = actions.onOpenConnection,
                onOpenProfiles = actions.onOpenProfiles,
                onOpenTranscript = actions.onOpenTranscript,
                modifier = m,
            )
        }
        if (maxHeight < WIDE_MAX_HEIGHT && maxWidth >= WIDE_MIN_WIDTH) {
            // A phone on its side: stacked, the orb and status would be scaled down to a
            // speck between the cards and the controls. Side by side they keep their size.
            Row(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    Middle(
                        session = session,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).scaleDownToFit(),
                    )
                }
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        header(Modifier.padding(top = 12.dp, end = 20.dp))
                        RouteCard(
                            route = route,
                            phase = session.phase,
                            modifier = Modifier.padding(top = 10.dp, end = 20.dp),
                        )
                    }
                    Controls(
                        session = session,
                        actions = actions,
                        modifier = Modifier.padding(top = 6.dp, end = 20.dp, bottom = 6.dp),
                    )
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                header(Modifier.padding(start = 20.dp, top = 16.dp, end = 20.dp))
                RouteCard(
                    route = route,
                    phase = session.phase,
                    modifier = Modifier.padding(start = 20.dp, top = 12.dp, end = 20.dp),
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
                    modifier = Modifier.padding(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 6.dp),
                )
            }
        }
    }
}

/** Below this height (and at least [WIDE_MIN_WIDTH] wide) the screen lays out side by side. */
private val WIDE_MAX_HEIGHT = 480.dp
private val WIDE_MIN_WIDTH = 560.dp

/**
 * Lays the content out at the full available width with unlimited height, then scales it
 * down (never up) to fit, centred.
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
    profileLabel: String?,
    profileName: String?,
    serverName: String?,
    onOpenConnection: () -> Unit,
    onOpenProfiles: (() -> Unit)?,
    onOpenTranscript: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (dot, word) = when (connection.status) {
        ConnectionStatus.connected -> AppColors.device to "Connected"
        ConnectionStatus.checking -> AppColors.muted to "Connecting…"
        ConnectionStatus.disconnected -> AppColors.danger to "Not connected"
        ConnectionStatus.failed -> AppColors.danger to "Connection failed"
    }
    val host = profileLabel ?: connection.hostLabel.ifEmpty { "No server" }
    val picker = onOpenProfiles.takeIf { profileName != null }

    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            val shape = CircleShape
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voice-connection-chip")
                    .heightIn(min = 44.dp)
                    .semantics(mergeDescendants = true) {
                        val action = if (picker == null) "Open servers" else "Choose profile"
                        contentDescription = "Connection: $host, $word. $action"
                    }
                    .cardShadow(shape, elevation = 4.dp)
                    .background(AppColors.surface, shape)
                    .clip(shape)
                    .clickable(
                        role = Role.Button,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = picker ?: onOpenConnection,
                    )
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.size(8.dp).background(dot, CircleShape))
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
                    Text(
                        text = profileName ?: host,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = if (picker == null) AppText.mono(13.sp) else AppText.title,
                        modifier = Modifier.testTag("voice-profile-name"),
                    )
                    if (profileName != null && serverName != null) {
                        Text(
                            text = serverName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = AppText.caption,
                            modifier = Modifier.testTag("voice-server-name"),
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = word,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = AppText.caption,
                    modifier = Modifier.widthIn(max = 110.dp),
                )
                if (picker != null) {
                    Spacer(Modifier.width(8.dp))
                    AppIconView(AppIcons.chevronDown(), color = AppColors.muted, size = 15.dp)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        CircleIconButton(
            icon = AppIcons.chat(),
            semanticLabel = "Open transcript",
            onPressed = onOpenTranscript,
            raised = true,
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
        VoicePhase.preparing -> "Loading recogniser…" to "Wait for Listening before speaking."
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

    val reply = session.lastReplyText.trim()
    val hasReply = session.error != null || reply.isNotEmpty()
    val thinking = phase == VoicePhase.thinking
    val hasThinking = thinking &&
        (thinkingView.steps.isNotEmpty() || thinkingView.reasoning.isNotEmpty() || session.holdingLine.isNotEmpty())

    Column(modifier = modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            VoiceOrb(phase = phase, level = session.level)
        }
        Spacer(Modifier.size(6.dp))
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
                modifier = Modifier.fillMaxWidth().testTag("voice-status"),
            )
            Spacer(Modifier.size(6.dp))
            if (thinking) {
                ThinkingHint(base = hint)
            } else if (phase == VoicePhase.preparing) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = AppColors.device, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    HintText(hint, Modifier.weight(1f, fill = false))
                }
            } else {
                HintText(hint)
            }
        }
        // What was just said, in one card: the agent's steps, the user's words, the reply.
        if (hasThinking || userText.isNotEmpty() || hasReply) {
            Spacer(Modifier.size(18.dp))
            AppCard(modifier = Modifier.fillMaxWidth(), radius = AppRadius.cardSmall) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (thinking) {
                        // Always composed while thinking, so its tag exists even before the
                        // first step arrives.
                        ThinkingActivity(view = thinkingView, holdingLine = session.holdingLine)
                        if (hasThinking && (userText.isNotEmpty() || hasReply)) {
                            // A hairline between what the agent is doing and what was said.
                            Box(
                                Modifier
                                    .padding(vertical = 10.dp)
                                    .fillMaxWidth()
                                    .height(AppSizes.borderWidth)
                                    .background(AppColors.line),
                            )
                        }
                    }
                    if (userText.isNotEmpty()) {
                        TranscriptLine(name = "You", nameColor = AppColors.text, text = userText)
                    }
                    if (userText.isNotEmpty() && hasReply) {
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
                    } else if (reply.isNotEmpty()) {
                        TranscriptLine(name = "Hermes", nameColor = AppColors.accent, text = reply)
                    }
                }
            }
        } else if (thinking) {
            ThinkingActivity(view = thinkingView, holdingLine = session.holdingLine)
        }
    }
}

@Composable
private fun lineStyle(color: Color): TextStyle =
    AppText.body.copy(fontSize = 14.sp, lineHeight = (14 * 1.45f).sp, color = color)

@Composable
private fun HintText(text: String, modifier: Modifier = Modifier.fillMaxWidth()) {
    Text(
        text = text,
        textAlign = TextAlign.Center,
        style = AppText.bodyMuted,
        modifier = modifier,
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
    val busy = phase == VoicePhase.preparing || phase == VoicePhase.thinking || phase == VoicePhase.speaking
    val talkLabel = when (phase) {
        VoicePhase.idle -> "Start talking"
        VoicePhase.preparing -> "Cancel loading recogniser"
        VoicePhase.listening -> "Done talking"
        VoicePhase.thinking, VoicePhase.speaking -> "Interrupt Hermes"
    }
    val muted = session.muted
    val idle = phase == VoicePhase.idle

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.Bottom,
    ) {
        RoundButton(
            tag = "voice-mute",
            size = 56.dp,
            label = if (muted) "Unmute microphone" else "Mute microphone",
            caption = if (muted) "Unmute" else "Mute",
            icon = AppIcons.micOff(),
            iconColor = if (muted) AppColors.danger else AppColors.text,
            fill = SolidColor(if (muted) AppColors.dangerSoft else AppColors.surface),
            onTap = actions.onToggleMute,
        )
        Spacer(Modifier.width(24.dp))
        RoundButton(
            tag = "voice-talk",
            size = 80.dp,
            label = talkLabel,
            caption = when (phase) {
                VoicePhase.idle -> "Tap to talk"
                VoicePhase.preparing -> "Cancel"
                VoicePhase.listening -> "Done"
                VoicePhase.thinking, VoicePhase.speaking -> "Interrupt"
            },
            icon = if (busy) AppIcons.stop(2.2f) else AppIcons.mic(),
            iconSize = 32.dp,
            iconColor = AppColors.onPrimary,
            // The button turns to the accent gradient while the microphone is live.
            fill = if (phase == VoicePhase.listening) AppBrushes.accent else SolidColor(AppColors.primary),
            scaleOnPress = true,
            emphasised = true,
            onTap = actions.onTalk,
        )
        Spacer(Modifier.width(24.dp))
        RoundButton(
            tag = "voice-end",
            size = 56.dp,
            label = "End session",
            caption = "End",
            icon = AppIcons.close(),
            iconColor = AppColors.danger,
            fill = SolidColor(AppColors.surface),
            onTap = if (idle) null else actions.onEnd,
            modifier = Modifier.alpha(if (idle) 0.4f else 1f),
        )
    }
}

/** A round button with a short visible caption under it. [label] is what a screen reader says. */
@Composable
private fun RoundButton(
    tag: String,
    size: Dp,
    label: String,
    caption: String,
    icon: ImageVector,
    iconColor: Color,
    fill: Brush,
    onTap: (() -> Unit)?,
    modifier: Modifier = Modifier,
    iconSize: Dp = 22.dp,
    scaleOnPress: Boolean = false,
    emphasised: Boolean = false,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (scaleOnPress && pressed) 0.96f else 1f,
        animationSpec = tween(90),
        label = "voice-round-button-scale",
    )
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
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
                .cardShadow(CircleShape, elevation = if (emphasised) 10.dp else 4.dp)
                .background(fill, CircleShape)
                .clip(CircleShape)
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
        Spacer(Modifier.size(6.dp))
        // The button already carries the spoken label.
        Text(
            text = caption,
            maxLines = 1,
            style = AppText.caption.copy(
                fontWeight = if (emphasised) FontWeight.SemiBold else FontWeight.Medium,
                color = if (emphasised) AppColors.text else AppColors.muted,
            ),
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}
