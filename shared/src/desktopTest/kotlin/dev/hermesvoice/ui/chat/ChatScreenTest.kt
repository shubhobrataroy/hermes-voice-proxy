package dev.hermesvoice.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.hermesvoice.chat.ChatMessage
import dev.hermesvoice.chat.ConversationController
import dev.hermesvoice.chat.ConversationState
import dev.hermesvoice.chat.MessageOrigin
import dev.hermesvoice.chat.MessageRole
import dev.hermesvoice.chat.MessageStatus
import dev.hermesvoice.chat.a2ui.ReplyComponent
import dev.hermesvoice.chat.a2ui.ReplySurface
import dev.hermesvoice.testing.FakeHermesApi
import dev.hermesvoice.testing.InMemoryConversationStore
import dev.hermesvoice.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * A real [ConversationController] over [FakeHermesApi]. The controller runs on an unconfined
 * scope so its state reaches the UI as soon as the test drives the fake server.
 */
@OptIn(ExperimentalTestApi::class)
private class Harness(initial: ConversationState = ConversationState()) {
    val api = FakeHermesApi()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val controller = ConversationController(
        initial = initial,
        api = { api },
        store = InMemoryConversationStore(),
        scope = scope,
    )

    val played = mutableListOf<String>()
    val choices = mutableListOf<Pair<String, String>>()
    var voiceOpened = 0
    var replayingMessageId by mutableStateOf<String?>(null)
    var stopSpeakingCalls = 0

    fun ComposeUiTest.show() {
        setContent {
            AppTheme {
                Box(Modifier.size(390.dp, 844.dp)) {
                    ChatScreen(
                        conversation = controller,
                        onPlayAgain = { message ->
                            played += message.text
                            replayingMessageId = message.id
                        },
                        replayingMessageId = replayingMessageId,
                        onStopSpeaking = {
                            stopSpeakingCalls++
                            replayingMessageId = null
                        },
                        onOpenVoice = { voiceOpened++ },
                        onChoice = { messageId, componentId -> choices += messageId to componentId },
                        activeEndpoint = "http://test",
                    )
                }
            }
        }
        waitForIdle()
    }

    fun close() {
        controller.dispose()
        scope.cancel()
    }
}

private fun message(
    id: String,
    role: MessageRole,
    text: String,
    origin: MessageOrigin = MessageOrigin.typed,
    status: MessageStatus = MessageStatus.complete,
    error: String? = null,
) = ChatMessage(
    id = id,
    role = role,
    text = text,
    createdAt = Clock.System.now(),
    origin = origin,
    status = status,
    error = error,
)

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.count(text: String): Int =
    onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().size

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.countTag(tag: String): Int =
    onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size

@OptIn(ExperimentalTestApi::class)
class ChatScreenTest {
    private fun withHarness(
        initial: ConversationState = ConversationState(),
        block: ComposeUiTest.(Harness) -> Unit,
    ) = runComposeUiTest {
        val h = Harness(initial)
        try {
            with(h) { show() }
            block(h)
        } finally {
            h.close()
        }
    }

    @Test
    fun composerClearsWhenProfileBindingChanges() = runComposeUiTest {
        val harness = Harness()
        var route by mutableStateOf("")
        var serverId by mutableStateOf("home")
        setContent {
            AppTheme {
                ChatScreen(
                    harness.controller,
                    onPlayAgain = null,
                    profileServerId = serverId,
                    profileRoute = route,
                )
            }
        }
        onNodeWithTag("chat-input").performTextInput("Private draft")
        route = "coding"
        waitForIdle()
        onNodeWithTag("chat-input").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        onNodeWithTag("chat-input").performTextInput("Another draft")
        serverId = "office"
        waitForIdle()
        onNodeWithTag("chat-input").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        harness.close()
    }

    @Test
    fun unassignedHistoryIsReadableWithoutEnteringCurrentConversation() = runComposeUiTest {
        val harness = Harness()
        val old = message("legacy", MessageRole.user, "Old message")
        setContent { AppTheme { Box(Modifier.size(390.dp, 844.dp)) {
            ChatScreen(harness.controller, onPlayAgain = null, legacyConversation = ConversationState(messages = listOf(old)))
        } } }
        onNodeWithTag("chat-legacy-history").performClick()
        onNodeWithText("user: Old message").assertExists()
        assertTrue(harness.controller.state.value.messages.isEmpty())
        harness.close()
    }

    @Test
    fun profileControlShowsSelectionAndOpensPicker() = runComposeUiTest {
        val harness = Harness()
        var opened = 0
        setContent { AppTheme { Box(Modifier.size(390.dp, 844.dp)) {
            ChatScreen(harness.controller, onPlayAgain = null, profileLabel = "Home lab · Coding", onOpenProfiles = { opened++ })
        } } }
        onNodeWithTag("chat-profile").performClick()
        assertEquals(1, opened)
        harness.close()
    }

    @Test
    fun emptyState() = withHarness { _ ->
        assertEquals(1, count("Ask Hermes anything. Type below or tap the mic to talk."))
        assertEquals(1, count("No messages yet"))
        assertEquals(1, count("New conversation"))
        assertEquals(1, countTag("chat-voice"))
        assertEquals(0, countTag("chat-send"))
    }

    @Test
    fun micButtonSwitchesToTheVoiceRoute() = withHarness { h ->
        onNodeWithTag("chat-voice").performClick()
        assertEquals(1, h.voiceOpened)
    }

    @Test
    fun typingAndSendingShowsTheTurnThroughToPlayAgain() = withHarness { h ->
        onNodeWithTag("chat-input").performTextInput("Draft the changelog")
        waitForIdle()
        assertEquals(1, countTag("chat-send"))
        assertEquals(0, countTag("chat-voice"))

        onNodeWithTag("chat-send").performClick()
        waitForIdle()

        // Header title and the bubble.
        assertTrue(count("Draft the changelog") >= 1)
        assertEquals(1, count("Typed"))
        assertEquals(1, count("Working…"))
        assertEquals(1, count("Stop"))
        assertEquals(1, count("1 message · text"))
        // The field was cleared and the mic is back.
        assertEquals(1, countTag("chat-voice"))
        assertEquals("Draft the changelog", h.api.last.messages.last().content)

        h.api.last.open("s")
        h.api.last.tool("read_file", "started")
        h.api.last.delta("Here is the draft.")
        h.api.last.done()
        waitForIdle()

        assertEquals(0, count("Working…"))
        assertEquals(1, count("Hermes used a tool"))
        assertEquals(1, count("read_file"))
        assertEquals(1, count("Here is the draft."))
        assertEquals(1, count("Play again"))

        onNodeWithText("Play again").performClick()
        waitForIdle()
        assertEquals(listOf("Here is the draft."), h.played)
    }

    @Test
    fun keyboardSendActionSendsTheMessage() = withHarness { h ->
        onNodeWithTag("chat-input").performTextInput("ping")
        onNodeWithTag("chat-input").performImeAction()
        waitForIdle()
        assertEquals(1, h.api.turns.size)
        assertEquals(1, count("Working…"))

        h.api.last.delta("pong")
        h.api.last.done()
        waitForIdle()
        assertEquals(1, count("pong"))
    }

    @Test
    fun replyIsShownWithoutTheBlankLinesAroundIt() = withHarness { h ->
        onNodeWithTag("chat-input").performTextInput("ping")
        onNodeWithTag("chat-input").performImeAction()
        waitForIdle()

        // Only line breaks so far: still working, not an empty reply.
        h.api.last.delta("\n\n")
        waitForIdle()
        assertEquals(1, count("Working…"))

        h.api.last.delta("pong\n\nand more\n")
        h.api.last.done()
        waitForIdle()
        // Exact match: the break inside the reply stays, the ones around it go.
        assertEquals(1, count("pong\n\nand more"))
    }

    @Test
    fun stopCancelsAPendingReply() = withHarness { h ->
        onNodeWithTag("chat-input").performTextInput("slow one")
        waitForIdle()
        onNodeWithTag("chat-send").performClick()
        waitForIdle()
        onNodeWithText("Stop").performClick()
        waitForIdle()

        assertTrue(h.api.last.cancelled)
        assertEquals(1, count("Stopped"))
        assertEquals(0, count("Working…"))
    }

    @Test
    fun spokenMessagesAreLabelledAndCountedAsVoice() = withHarness(
        ConversationState(
            messages = listOf(
                message("u", MessageRole.user, "What is open?", origin = MessageOrigin.spoken),
                message("a", MessageRole.assistant, "Two items."),
            ),
        ),
    ) { _ ->
        assertEquals(1, count("Spoken · transcribed on device"))
        assertEquals(1, count("2 messages · voice"))
        assertTrue(count("What is open?") >= 1)
        assertEquals(1, count("Play again"))
    }

    @Test
    fun onlyTheReplayedReplyShowsStop() = withHarness(
        ConversationState(
            messages = listOf(
                message("u", MessageRole.user, "Hi"),
                message("a", MessageRole.assistant, "Hello there."),
                message("b", MessageRole.assistant, "Hello there."),
            ),
        ),
    ) { h ->
        onAllNodesWithText("Play again")[0].performClick()
        waitForIdle()
        assertEquals(listOf("Hello there."), h.played)
        assertEquals("a", h.replayingMessageId)
        assertEquals(1, count("Stop"))
        assertEquals(1, count("Play again"))

        onNodeWithText("Play again").performClick()
        waitForIdle()
        assertEquals("b", h.replayingMessageId)
        assertEquals(1, count("Stop"))
        assertEquals(1, count("Play again"))

        onNodeWithText("Stop").performClick()
        waitForIdle()
        assertEquals(1, h.stopSpeakingCalls)
        assertEquals(2, count("Play again"))
    }

    @Test
    fun failedReplyShowsTheErrorAndRetry() = withHarness(
        ConversationState(
            messages = listOf(
                message("u", MessageRole.user, "Hi"),
                message(
                    "a",
                    MessageRole.assistant,
                    "",
                    status = MessageStatus.failed,
                    error = "Could not reach Hermes.",
                ),
            ),
        ),
    ) { h ->
        assertEquals(1, count("Could not reach Hermes."))
        assertEquals(1, count("Retry"))

        onNodeWithText("Retry").performClick()
        waitForIdle()
        assertEquals(1, h.api.turns.size)
        assertEquals("Hi", h.api.last.messages.last().content)
        assertEquals(0, count("Retry"))
        assertEquals(1, count("Working…"))

        h.api.last.delta("Back again.")
        h.api.last.done()
        waitForIdle()
        assertEquals(1, count("Back again."))
    }

    @Test
    fun completedCardShowsChoicesAndReplaysProse() = withHarness(
        ConversationState(
            sessionId = "session",
            messages = listOf(
                message("u", MessageRole.user, "Openings?"),
                message("a", MessageRole.assistant, "Two openings tomorrow.").copy(
                    surface = choicesSurface(), surfaceSessionId = "session", surfaceEndpoint = "http://test",
                ),
            ),
        ),
    ) { h ->
        onNodeWithText("10:00 AM").assertIsDisplayed()
        onNodeWithText("2:30 PM").assertIsDisplayed()
        onNodeWithTag("a2ui-choice-late").assertHasClickAction().performClick()
        assertEquals(listOf("a" to "late"), h.choices)
        onNodeWithText("Play again").performClick()
        assertEquals(listOf("Two openings tomorrow."), h.played)
    }

    @Test
    fun consumedAndHistoricalChoicesAreReadableButNotClickable() = withHarness(
        ConversationState(
            sessionId = "session",
            messages = listOf(
                message("a", MessageRole.assistant, "Openings.").copy(
                    surface = choicesSurface(), surfaceSessionId = "session", surfaceEndpoint = "http://test", choicesConsumed = true,
                ),
            ),
        ),
    ) { _ ->
        onNodeWithText("2:30 PM").assertIsDisplayed()
        onNodeWithTag("a2ui-choice-late").assertHasNoClickAction()
    }

    @Test
    fun choicesFromAnotherEndpointAreNotClickable() = withHarness(
        ConversationState(sessionId = "session", messages = listOf(
            message("a", MessageRole.assistant, "Openings.").copy(
                surface = choicesSurface(), surfaceSessionId = "session", surfaceEndpoint = "http://old",
            ),
        )),
    ) { _ ->
        onNodeWithTag("a2ui-choice-late").assertHasNoClickAction()
    }

    @Test
    fun generatedSummaryIsNotRepeatedAboveCard() = withHarness(
        ConversationState(messages = listOf(
            message("a", MessageRole.assistant, "10:00 AM. 2:30 PM").copy(surface = choicesSurface()),
        )),
    ) { h ->
        assertEquals(0, count("10:00 AM. 2:30 PM"))
        onNodeWithText("10:00 AM").assertIsDisplayed()
        onNodeWithText("Play again").performClick()
        assertEquals(listOf("10:00 AM. 2:30 PM"), h.played)
    }

    @Test
    fun actionFailureDoesNotOfferGenericRetry() = withHarness(
        ConversationState(messages = listOf(
            message("u", MessageRole.user, "2:30 PM").copy(actionContent = "action"),
            message("a", MessageRole.assistant, "", status = MessageStatus.failed, error = "Request fresh choices."),
        )),
    ) { _ ->
        onNodeWithText("Request fresh choices.").assertIsDisplayed()
        assertEquals(0, countTag("chat-retry"))
    }

    @Test
    fun newConversationClearsTheTranscript() = withHarness(
        ConversationState(
            messages = listOf(
                message("u", MessageRole.user, "Hi"),
                message("a", MessageRole.assistant, "Hello."),
            ),
        ),
    ) { _ ->
        onNodeWithTag("chat-new-conversation").performClick()
        waitForIdle()
        assertEquals(1, count("Ask Hermes anything. Type below or tap the mic to talk."))
    }

    @Test
    fun resizingViewportKeepsFollowingTheEndOfACompletedCard() = runComposeUiTest {
        val h = Harness(ConversationState(messages = listOf(
            message("u", MessageRole.user, "Show schedule"),
            message("a", MessageRole.assistant, "Two openings.").copy(surface = choicesSurface()),
        )))
        var height by mutableStateOf(844.dp)
        try {
            setContent {
                AppTheme {
                    Box(Modifier.width(390.dp).height(height)) {
                        ChatScreen(conversation = h.controller, onPlayAgain = {})
                    }
                }
            }
            waitForIdle()
            height = 400.dp
            waitForIdle()
            onNodeWithText("2:30 PM").assertIsDisplayed()
        } finally {
            h.close()
        }
    }

    // The list keeps the newest message in view.
    @Test
    fun longConversationScrollsToTheNewestMessage() = withHarness(
        ConversationState(
            messages = List(40) { i ->
                if (i % 2 == 0) {
                    message("m$i", MessageRole.user, "question $i")
                } else {
                    message("m$i", MessageRole.assistant, "answer $i")
                }
            },
        ),
    ) { _ ->
        waitForIdle()
        onNodeWithText("answer 39").assertIsDisplayed()
        assertFalse(count("question 2") > 0, "an early message is scrolled out of the list")
    }
}

private fun choicesSurface() = ReplySurface(
    id = "times", summary = "10:00 AM. 2:30 PM", catalogId = ReplySurface.CHOICES_CATALOG,
    components = listOf(
        ReplyComponent.Card("root", "column"),
        ReplyComponent.Column("column", listOf("early", "late")),
        ReplyComponent.Button("early", "early-label", "select", mapOf("time" to "10:00")),
        ReplyComponent.Text("early-label", "10:00 AM"),
        ReplyComponent.Button("late", "late-label", "select", mapOf("time" to "14:30")),
        ReplyComponent.Text("late-label", "2:30 PM"),
    ),
)
