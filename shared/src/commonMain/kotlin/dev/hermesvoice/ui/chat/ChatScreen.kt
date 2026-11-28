package dev.hermesvoice.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hermesvoice.chat.ChatMessage
import dev.hermesvoice.chat.ConversationController
import dev.hermesvoice.chat.ConversationState
import dev.hermesvoice.chat.MessageOrigin
import dev.hermesvoice.chat.MessageRole
import dev.hermesvoice.chat.MessageStatus
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.CircleIconButton
import dev.hermesvoice.ui.components.cardShadow
import dev.hermesvoice.ui.theme.AppAlpha
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppIconStroke
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppSpacing
import dev.hermesvoice.ui.theme.AppText
import dev.hermesvoice.ui.theme.AppTypeScale
import kotlin.time.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The text conversation with Hermes: transcript plus composer. The app shell provides the
 * safe area and the bottom navigation.
 *
 * @param replayingMessageId the reply whose playback can currently be stopped.
 * @param onPlayAgain speaks a reply once; when null the "Play again" action is not offered.
 * @param onStopSpeaking ends the speech that is playing.
 * @param onOpenVoice the mic button of the composer (switches to the Voice tab).
 * @param clock source of the wall-clock time for the "Working" elapsed counter.
 */
@Composable
fun ChatScreen(
    conversation: ConversationController,
    onPlayAgain: ((ChatMessage) -> Unit)?,
    modifier: Modifier = Modifier,
    replayingMessageId: String? = null,
    onStopSpeaking: () -> Unit = {},
    onOpenVoice: () -> Unit = {},
    clock: Clock = Clock.System,
    profileLabel: String? = null,
    onOpenProfiles: () -> Unit = {},
    legacyConversation: ConversationState? = null,
    profileServerId: String? = null,
    profileRoute: String = "",
    profileName: String? = null,
    onChoice: (String, String) -> Unit = conversation::selectReplyChoice,
    choicesAvailable: Boolean = true,
    activeEndpoint: String? = null,
) {
    val state by conversation.state.collectAsState()
    val agentName = profileName ?: "Hermes"
    val scope = rememberCoroutineScope()
    var showLegacy by remember { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxSize()) {
        Header(
            state = state,
            profileLabel = profileLabel,
            onOpenProfiles = onOpenProfiles,
            onNewConversation = if (state.messages.isEmpty()) {
                null
            } else {
                { scope.launch { conversation.newConversation() } }
            },
        )
        if (legacyConversation != null) {
            TextButton(
                onClick = { showLegacy = true },
                modifier = Modifier.testTag("chat-legacy-history"),
            ) { Text("View earlier unassigned history") }
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (state.messages.isEmpty()) {
                EmptyState(agentName)
            } else {
                MessageList(
                    messages = state.messages,
                    agentName = agentName,
                    sessionId = state.sessionId,
                    activeEndpoint = activeEndpoint,
                    busy = state.busy || !choicesAvailable,
                    onChoice = onChoice,
                    replayingMessageId = replayingMessageId,
                    clock = clock,
                    onPlay = onPlayAgain,
                    onStopSpeaking = onStopSpeaking,
                    onCancel = { scope.launch { conversation.cancel() } },
                    // The turn starts immediately and its state is what the list shows, so the
                    // returned reply stream is not collected.
                    onRetry = { conversation.retryLast() },
                )
            }
        }
        Composer(
            serverId = profileServerId,
            route = profileRoute,
            agentName = agentName,
            onSend = { text -> conversation.send(text) },
            onVoice = onOpenVoice,
        )
    }
    if (showLegacy && legacyConversation != null) {
        AlertDialog(
            onDismissRequest = { showLegacy = false },
            title = { Text("Earlier history") },
            text = {
                LazyColumn {
                    item {
                        Text("This history is read-only because its server is unknown.", style = AppText.caption)
                    }
                    itemsIndexed(legacyConversation.messages) { _, message ->
                        Text("${message.role.name}: ${message.text}", modifier = Modifier.padding(vertical = 8.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showLegacy = false }) { Text("Close") } },
        )
    }
}

// ------------------------------------------------------------------- header

@Composable
private fun Header(state: ConversationState, onNewConversation: (() -> Unit)?, profileLabel: String?, onOpenProfiles: () -> Unit) {
    val subtitle = subtitleOf(state)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = AppSpacing.screen, top = 20.dp, end = AppSpacing.screen, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = state.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = AppText.screenTitle.copy(fontSize = 24.sp, letterSpacing = (-0.3).sp, lineHeight = 30.sp),
                modifier = Modifier.semantics { heading() }.testTag("chat-title"),
            )
            Spacer(Modifier.height(2.dp))
            Text(text = subtitle, style = AppText.caption, modifier = Modifier.testTag("chat-subtitle"))
            if (profileLabel != null) {
                Row(
                    modifier = Modifier
                        .testTag("chat-profile")
                        .semantics(mergeDescendants = true) { contentDescription = "Profile: $profileLabel. Choose profile" }
                        .clip(CircleShape)
                        .background(AppColors.accentSoft)
                        .clickable(role = Role.Button, onClickLabel = "Choose profile", onClick = onOpenProfiles)
                        .heightIn(min = AppSizes.minTouchTarget)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = profileLabel,
                        style = AppText.tag.copy(color = AppColors.onAccentSoft),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    AppIconView(AppIcons.chevronDown(), color = AppColors.onAccentSoft, size = 14.dp)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        CircleIconButton(
            icon = AppIcons.plus(),
            semanticLabel = "New conversation",
            onPressed = onNewConversation,
            raised = true,
            modifier = Modifier
                .testTag("chat-new-conversation")
                .alpha(if (onNewConversation == null) AppAlpha.disabled else 1f),
        )
    }
}

private fun subtitleOf(state: ConversationState): String {
    val count = state.messages.count { m ->
        m.role != MessageRole.tool &&
            !(m.role == MessageRole.assistant && m.status == MessageStatus.pending && m.text.isEmpty())
    }
    if (count == 0) return "No messages yet"
    val origins = state.messages.filter { it.role == MessageRole.user }.map { it.origin }.toSet()
    val noun = if (count == 1) "message" else "messages"
    val kind = when {
        MessageOrigin.spoken in origins && origins.size > 1 -> " · voice and text"
        origins.contains(MessageOrigin.spoken) -> " · voice"
        else -> " · text"
    }
    return "$count $noun$kind"
}

@Composable
private fun EmptyState(agentName: String) {
    Box(
        modifier = Modifier.fillMaxSize().padding(horizontal = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Ask $agentName anything. Type below or tap the mic to talk.",
            textAlign = TextAlign.Center,
            style = AppText.bodyMuted,
        )
    }
}

// ------------------------------------------------------------- message list

/** How close to the end of the list (in px) still counts as "following" the conversation. */
private const val NearBottomPx = 120

private fun LazyListState.extentAfter(): Int {
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return 0
    if (last.index != info.totalItemsCount - 1) return Int.MAX_VALUE
    val viewportEnd = info.viewportEndOffset - info.afterContentPadding
    return (last.offset + last.size - viewportEnd).coerceAtLeast(0)
}

@Composable
private fun MessageList(
    messages: List<ChatMessage>,
    agentName: String,
    sessionId: String?,
    activeEndpoint: String?,
    busy: Boolean,
    onChoice: (String, String) -> Unit,
    replayingMessageId: String?,
    clock: Clock,
    onPlay: ((ChatMessage) -> Unit)?,
    onStopSpeaking: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) {
    val listState = rememberLazyListState()
    val retryAllowed = messages.lastOrNull { it.role == MessageRole.user }?.actionContent == null
    // Follows the newest message unless the user scrolled away from the end.
    var nearBottom by remember { mutableStateOf(true) }

    LaunchedEffect(listState) {
        snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                listState.isScrollInProgress,
            )
        }.collect { (_, _, scrolling) ->
            if (scrolling) nearBottom = listState.extentAfter() < NearBottomPx
        }
    }
    val currentMessages by rememberUpdatedState(messages)
    // The keyboard and system insets change the viewport after a reply arrives.
    // Keep following on resize only when the user was already following.
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.viewportSize.height }.collect {
            if (nearBottom && currentMessages.isNotEmpty()) {
                listState.scrollToItem(currentMessages.lastIndex)
                listState.scrollBy(1_000_000f)
            }
        }
    }
    LaunchedEffect(messages) {
        if (nearBottom && messages.isNotEmpty()) {
            listState.scrollToItem(messages.lastIndex)
            // The last item may be taller than the viewport: go to its end.
            listState.scrollBy(1_000_000f)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().testTag("chat-messages"),
        contentPadding = PaddingValues(horizontal = AppSpacing.screen, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        itemsIndexed(messages, key = { _, m -> m.id }) { i, m ->
            when (m.role) {
                MessageRole.user -> UserBubble(m)
                MessageRole.tool -> ToolRow(m.toolName ?: "tool", agentName)
                MessageRole.assistant -> AssistantMessage(
                    message = m,
                    agentName = agentName,
                    isLast = i == messages.lastIndex,
                    choicesEnabled = i == messages.lastIndex && !busy && sessionId != null &&
                        m.surfaceSessionId == sessionId && activeEndpoint != null &&
                        m.surfaceEndpoint == activeEndpoint && !m.choicesConsumed && m.status == MessageStatus.complete,
                    retryAllowed = retryAllowed,
                    onChoice = { componentId -> onChoice(m.id, componentId) },
                    speaking = m.id == replayingMessageId,
                    clock = clock,
                    onPlay = onPlay?.let { play -> { play(m) } },
                    onStopSpeaking = onStopSpeaking,
                    onCancel = onCancel,
                    onRetry = onRetry,
                )
            }
        }
    }
}

@Composable
private fun UserBubble(message: ChatMessage) {
    val spoken = message.origin == MessageOrigin.spoken
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Column(
            modifier = Modifier.widthIn(max = 280.dp),
            horizontalAlignment = Alignment.End,
        ) {
            Box(
                modifier = Modifier
                    .background(
                        AppColors.accentSoft,
                        RoundedCornerShape(
                            topStart = AppRadius.bubble,
                            topEnd = AppRadius.bubble,
                            bottomEnd = AppRadius.bubbleTail,
                            bottomStart = AppRadius.bubble,
                        ),
                    )
                    .padding(horizontal = 15.dp, vertical = 11.dp),
            ) {
                SelectionContainer {
                    Text(text = message.text, style = AppText.body)
                }
            }
            Spacer(Modifier.height(4.dp))
            if (spoken) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIconView(icon = AppIcons.mic(AppIconStroke.bold), size = 12.dp, color = AppColors.onDeviceSoft)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Spoken · transcribed on device",
                        style = AppText.caption.copy(fontSize = 12.sp, color = AppColors.onDeviceSoft),
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            } else {
                Text(text = "Typed", style = AppText.caption.copy(fontSize = 12.sp))
            }
        }
    }
}

@Composable
private fun ToolRow(name: String, agentName: String) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        Row(
            modifier = Modifier
                .background(AppColors.surface2, RoundedCornerShape(AppRadius.field))
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIconView(icon = AppIcons.check(2.2f), size = 14.dp, color = AppColors.device)
            Spacer(Modifier.width(8.dp))
            Text(text = "$agentName used a tool", style = AppText.caption)
            Spacer(Modifier.width(8.dp))
            Text(
                text = name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = AppText.mono(12.sp),
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@Composable
private fun AssistantMessage(
    message: ChatMessage,
    agentName: String,
    isLast: Boolean,
    choicesEnabled: Boolean,
    retryAllowed: Boolean,
    onChoice: (String) -> Unit,
    speaking: Boolean,
    clock: Clock,
    onPlay: (() -> Unit)?,
    onStopSpeaking: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) {
    // Models often open a reply with blank lines, which would show as empty space in the card.
    val reply = message.text.trim()
    val hasText = reply.isNotEmpty()
    val pending = message.status == MessageStatus.pending
    val shape = RoundedCornerShape(
        topStart = AppRadius.bubble,
        topEnd = AppRadius.bubble,
        bottomEnd = AppRadius.bubble,
        bottomStart = AppRadius.bubbleTail,
    )
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        Column(modifier = Modifier.widthIn(max = 310.dp)) {
            // The reply sits in a white card; what can be done with it is a pill underneath.
            Column(
                modifier = Modifier
                    .cardShadow(shape)
                    .background(AppColors.surface, shape)
                    .padding(horizontal = 16.dp, vertical = 13.dp),
            ) {
                Text(
                    text = agentName,
                    style = AppText.caption.copy(fontWeight = FontWeight.SemiBold, color = AppColors.onAccentSoft),
                )
                if (pending && !hasText) {
                    Spacer(Modifier.height(6.dp))
                    WorkingIndicator(startedAt = message.createdAt, clock = clock)
                } else {
                    if (hasText && message.surface?.summary != reply) {
                        Spacer(Modifier.height(4.dp))
                        SelectionContainer {
                            Text(
                                text = reply,
                                style = AppText.body.copy(lineHeight = AppTypeScale.body * 1.5f),
                            )
                        }
                    }
                    if (message.status == MessageStatus.complete) {
                        message.surface?.let { surface ->
                            Spacer(Modifier.height(10.dp))
                            ReplySurfaceCard(surface, choicesEnabled, onChoice)
                        }
                    }
                    when (message.status) {
                        MessageStatus.failed -> {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = message.error ?: "Something went wrong.",
                                style = AppText.caption.copy(color = AppColors.danger),
                                modifier = Modifier.testTag("chat-error"),
                            )
                        }
                        MessageStatus.cancelled -> {
                            Spacer(Modifier.height(4.dp))
                            Text(text = "Stopped", style = AppText.caption)
                        }
                        else -> Unit
                    }
                }
            }
            when (message.status) {
                MessageStatus.pending -> ActionPill(
                    tag = "chat-stop",
                    label = "Stop",
                    icon = AppIcons.stop(2.2f),
                    danger = true,
                    onTap = onCancel,
                )
                MessageStatus.complete -> if (hasText) {
                    if (speaking) {
                        ActionPill(
                            tag = "chat-stop-speaking",
                            label = "Stop",
                            icon = AppIcons.stop(2.2f),
                            danger = false,
                            onTap = onStopSpeaking,
                        )
                    } else if (onPlay != null) {
                        ActionPill(
                            tag = "chat-play-again",
                            label = "Play again",
                            icon = AppIcons.play(AppIconStroke.bold),
                            danger = false,
                            onTap = onPlay,
                        )
                    }
                }
                MessageStatus.failed -> if (isLast && retryAllowed) {
                    ActionPill(
                        tag = "chat-retry",
                        label = "Retry",
                        icon = null,
                        danger = true,
                        onTap = onRetry,
                    )
                }
                MessageStatus.cancelled -> Unit
            }
        }
    }
}

/**
 * Small pill button under a reply, with an optional leading icon. The pill is 32dp high in a
 * 44dp tap area. [danger] tints it for actions that stop or retry something.
 */
@Composable
private fun ActionPill(
    tag: String,
    label: String,
    icon: ImageVector?,
    danger: Boolean,
    onTap: () -> Unit,
) {
    val color = if (danger) AppColors.onDangerSoft else AppColors.text
    Box(
        modifier = Modifier
            .testTag(tag)
            .semantics(mergeDescendants = true) { contentDescription = label }
            .clickable(
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            )
            .heightIn(min = AppSizes.actionPillTapHeight)
            .widthIn(min = AppSizes.actionPillTapHeight),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier
                .height(AppSizes.actionPillHeight)
                .background(if (danger) AppColors.dangerSoft else AppColors.surface, CircleShape)
                .then(
                    if (danger) Modifier else Modifier.border(AppSizes.borderWidth, AppColors.line, CircleShape),
                )
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                AppIconView(icon = icon, size = 13.dp, color = color)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = label,
                style = AppText.caption.copy(
                    color = color,
                    fontWeight = if (danger) FontWeight.SemiBold else FontWeight.Medium,
                ),
            )
        }
    }
}

private val WorkingCycle = listOf(
    AppColors.accent,
    AppColors.accent.copy(alpha = AppAlpha.dotMid),
    AppColors.accent.copy(alpha = AppAlpha.dotFaint),
)

/** Three cycling dots plus "Working…" and, after 5 seconds, the elapsed time. */
@Composable
private fun WorkingIndicator(startedAt: kotlin.time.Instant, clock: Clock) {
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(400)
            step++
        }
    }
    val elapsed = (clock.now() - startedAt).inWholeSeconds
    val label = if (elapsed >= 5) "Working… $elapsed s" else "Working…"
    Row(
        modifier = Modifier
            .height(24.dp)
            .semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Polite
                contentDescription = label
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until 3) {
            if (i > 0) Spacer(Modifier.width(5.dp))
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(WorkingCycle[(i + step) % 3], CircleShape),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(text = label, style = AppText.body.copy(fontSize = 14.sp, color = AppColors.muted))
    }
}

// ----------------------------------------------------------------- composer

private val composerHeight = 52.dp

@Composable
private fun Composer(serverId: String?, route: String, agentName: String, onSend: (String) -> Unit, onVoice: () -> Unit) {
    var text by remember(serverId, route) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val hasText = text.trim().isNotEmpty()

    fun send() {
        val value = text.trim()
        if (value.isEmpty()) return
        onSend(value)
        text = ""
        focus.requestFocus()
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = AppSpacing.screen, top = 10.dp, end = AppSpacing.screen, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        val shape = RoundedCornerShape(composerHeight / 2)
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier
                .weight(1f)
                .focusRequester(focus)
                .testTag("chat-input"),
            minLines = 1,
            maxLines = 4,
            textStyle = AppText.body,
            cursorBrush = SolidColor(AppColors.accent),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Send,
            ),
            keyboardActions = KeyboardActions(onSend = { send() }),
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = composerHeight)
                        .cardShadow(shape)
                        .background(AppColors.surface, shape)
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (text.isEmpty()) {
                        Text(text = "Message $agentName", style = AppText.inputHint)
                    }
                    inner()
                }
            },
        )
        Spacer(Modifier.width(10.dp))
        if (hasText) {
            CircleIconButton(
                icon = AppIcons.send(),
                semanticLabel = "Send message",
                size = composerHeight,
                background = AppColors.primary,
                iconColor = AppColors.onPrimary,
                onPressed = { send() },
                modifier = Modifier.testTag("chat-send"),
            )
        } else {
            CircleIconButton(
                icon = AppIcons.mic(),
                semanticLabel = "Switch to voice",
                size = composerHeight,
                background = AppColors.primary,
                iconColor = AppColors.onPrimary,
                onPressed = onVoice,
                modifier = Modifier.testTag("chat-voice"),
            )
        }
    }
}
