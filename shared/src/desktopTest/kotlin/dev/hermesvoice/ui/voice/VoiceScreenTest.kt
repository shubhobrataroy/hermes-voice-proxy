package dev.hermesvoice.ui.voice

import kotlin.test.assertTrue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.hermesvoice.connection.ConnectionStatus
import dev.hermesvoice.connection.ServerConnectionState
import dev.hermesvoice.ui.theme.AppTheme
import dev.hermesvoice.voice.ActiveVoiceRoute
import dev.hermesvoice.voice.ActivityStep
import dev.hermesvoice.voice.ThinkingView
import dev.hermesvoice.voice.VoicePhase
import dev.hermesvoice.voice.VoiceSessionState
import kotlin.test.Test
import kotlin.test.assertEquals

/** Counts the calls the screen made. */
private class Recorder {
    var talk = 0
    var mute = 0
    var end = 0
    var connection = 0
    var transcript = 0

    val actions = VoiceScreenActions(
        onTalk = { talk++ },
        onToggleMute = { mute++ },
        onEnd = { end++ },
        onOpenConnection = { connection++ },
        onOpenTranscript = { transcript++ },
    )
}

private val connectedHost = ServerConnectionState(
    status = ConnectionStatus.connected,
    serverUrl = "http://192.168.20.166:8642",
)

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.showScreen(
    state: VoiceSessionState,
    route: ActiveVoiceRoute = ActiveVoiceRoute.onDevice,
    connection: ServerConnectionState = connectedHost,
    recorder: Recorder = Recorder(),
): Recorder {
    setContent {
        AppTheme {
            // 360x640, a small phone.
            Box(Modifier.size(360.dp, 640.dp)) {
                VoiceScreen(
                    session = state,
                    route = route,
                    connection = connection,
                    actions = recorder.actions,
                )
            }
        }
    }
    waitForIdle()
    return recorder
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.assertText(text: String) {
    onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.assertNoText(text: String, substring: Boolean = false) {
    assertEquals(0, onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().size, "found '$text'")
}

@OptIn(ExperimentalTestApi::class)
class VoiceScreenTest {
    /** A phone on its side (about 800x330 once the bottom bar is taken off). */
    @Test
    fun statusStaysReadableWhenThePhoneIsOnItsSide() = runComposeUiTest {
        val recorder = Recorder()
        setContent {
            AppTheme {
                Box(Modifier.size(800.dp, 330.dp)) {
                    VoiceScreen(VoiceSessionState(), ActiveVoiceRoute.onDevice, connectedHost, recorder.actions)
                }
            }
        }
        waitForIdle()
        val status = onNodeWithTag("voice-status", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val talk = onNodeWithTag("voice-talk", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        // Stacked, the status was scaled down to a few pixels between the cards and the controls.
        assertTrue(status.height >= 24f * density.density, "status is ${status.height}px tall")
        // Side by side: the status sits left of the controls, and the talk button is still on screen.
        assertTrue(status.right <= talk.left + 1f, "status ${status.right} overlaps talk ${talk.left}")
        onNodeWithTag("voice-talk").assertIsDisplayed().performClick()
        assertEquals(1, recorder.talk)
    }

    @Test
    fun longServerNameDoesNotHideProfileOrConnectionStatus() = runComposeUiTest {
        val recorder = Recorder()
        setContent {
            AppTheme {
                Box(Modifier.size(360.dp, 640.dp)) {
                    VoiceScreen(
                        VoiceSessionState(),
                        ActiveVoiceRoute.onDevice,
                        connectedHost,
                        recorder.actions,
                        profileLabel = "192.168.50.115:8642 \u00b7 Coding",
                        profileName = "Coding",
                        serverName = "192.168.50.115:8642",
                    )
                }
            }
        }
        onNodeWithTag("voice-profile-name", useUnmergedTree = true).assertTextEquals("Coding")
        onNodeWithTag("voice-server-name", useUnmergedTree = true).assertTextEquals("192.168.50.115:8642")
        onNodeWithTag("voice-connection-chip").assertContentDescriptionEquals(
            "Connection: 192.168.50.115:8642 \u00b7 Coding, Connected. Open servers",
        )
        assertText("Connected")
    }

    @Test
    fun profileChipShowsSelectionAndOpensPicker() = runComposeUiTest {
        val recorder = Recorder()
        setContent { AppTheme { Box(Modifier.size(360.dp, 640.dp)) {
            VoiceScreen(VoiceSessionState(), ActiveVoiceRoute.onDevice, connectedHost, recorder.actions, profileLabel = "Home lab · Coding")
        } } }
        onNodeWithTag("voice-connection-chip").assertContentDescriptionEquals("Connection: Home lab · Coding, Connected. Open servers").performClick()
        assertEquals(1, recorder.connection)
    }

    @Test
    fun idleShowsReady() = runComposeUiTest {
        showScreen(VoiceSessionState())
        assertText("Ready")
        assertText("Tap the mic to talk.")
        assertText("192.168.20.166:8642")
        assertText("Connected")
    }

    @Test
    fun mutedIdleShowsMutedLabel() = runComposeUiTest {
        showScreen(VoiceSessionState(muted = true))
        assertText("Microphone muted")
        assertText("Tap the mic to unmute and talk.")
    }

    @Test
    fun preparingShowsLoadingAndACancelButton() = runComposeUiTest {
        val recorder = showScreen(VoiceSessionState(phase = VoicePhase.preparing))
        assertText("Loading recogniser…")
        assertNoText("Listening")
        onNodeWithTag("voice-talk").assertContentDescriptionEquals("Cancel loading recogniser").performClick()
        assertEquals(1, recorder.talk)
    }

    @Test
    fun listeningShowsPartialTranscriptAndOnDeviceRoute() = runComposeUiTest {
        showScreen(
            VoiceSessionState(
                phase = VoicePhase.listening,
                level = 0.6,
                partialTranscript = "what is still open",
            ),
        )
        assertText("Listening")
        assertText("Speak naturally. Pause when you are done.")
        assertEquals(
            1,
            onAllNodesWithText("what is still open", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
        // The on-device route is one line until it is opened.
        assertText("On-device voice")
        assertText("Your voice stays on this phone")
        assertNoText("Listens")
    }

    @Test
    fun onDeviceRouteCardOpensAndClosesOnTap() = runComposeUiTest {
        showScreen(VoiceSessionState())
        assertNoText("Listens")
        assertTrue(onAllNodesWithTag("voice-route-stepper").isEmpty())

        onNodeWithTag("voice-route-toggle").performClick()
        waitForIdle()
        assertText("Listens")
        assertText("Answers")
        assertText("Speaks")
        // Who does each step, and that only text goes to Hermes, is read out as one line.
        val said = routeDescription()
        assertTrue("Only text goes to Hermes" in said, said)

        onNodeWithTag("voice-route-toggle").performClick()
        waitForIdle()
        assertNoText("Listens")
    }

    @Test
    fun routeStepperFollowsTheTurn() = runComposeUiTest {
        showScreen(VoiceSessionState(phase = VoicePhase.thinking))
        onNodeWithTag("voice-route-toggle").performClick()
        waitForIdle()
        val said = routeDescription()
        assertTrue("Listens, done" in said, said)
        assertTrue("Answers, in progress" in said, said)
        assertTrue("Speaks, next" in said, said)
    }

    @Test
    fun thinkingShowsThinkingAndElapsedTimeAfter8Seconds() = runComposeUiTest {
        mainClock.autoAdvance = false
        showScreen(VoiceSessionState(phase = VoicePhase.thinking, lastUserText = "hello"))
        assertText("Thinking")
        assertText("Hermes is working on it.")
        mainClock.advanceTimeBy(9_000)
        waitForIdle()
        assertEquals(
            1,
            onAllNodesWithText("Hermes is working on it. 9 s", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
    }

    @Test
    fun speakingShowsSpeakingAndTheReply() = runComposeUiTest {
        mainClock.autoAdvance = false
        showScreen(
            VoiceSessionState(
                phase = VoicePhase.speaking,
                lastUserText = "hello",
                lastReplyText = "Two items are open.",
            ),
        )
        assertText("Speaking")
        assertEquals(
            1,
            onAllNodesWithText("Two items are open.", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
        // The orb animates without trouble for a while.
        mainClock.advanceTimeBy(700)
        waitForIdle()
        assertText("Speaking")
    }

    @Test
    fun errorTextIsShownInsteadOfTheReply() = runComposeUiTest {
        showScreen(
            VoiceSessionState(
                lastUserText = "hello",
                lastReplyText = "partial reply",
                error = "The server did not answer in time.",
            ),
        )
        assertText("The server did not answer in time.")
        assertNoText("partial reply", substring = true)
    }

    @Test
    fun longTextKeepsOnlyItsTail() = runComposeUiTest {
        val long = "a".repeat(300) + "END"
        showScreen(VoiceSessionState(lastReplyText = long))
        assertEquals(1, onAllNodesWithText("…", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(1, onAllNodesWithText("END", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun talkButtonCallsTalk() = runComposeUiTest {
        val rec = showScreen(VoiceSessionState())
        onNodeWithTag("voice-talk").performClick()
        assertEquals(1, rec.talk)
    }

    @Test
    fun muteButtonCallsToggleMute() = runComposeUiTest {
        val rec = showScreen(VoiceSessionState())
        onNodeWithTag("voice-mute").performClick()
        assertEquals(1, rec.mute)
    }

    @Test
    fun endIsDisabledWhenIdle() = runComposeUiTest {
        val rec = showScreen(VoiceSessionState())
        onNodeWithTag("voice-end").assertIsNotEnabled()
        onNodeWithTag("voice-end").performClick()
        assertEquals(0, rec.end)
    }

    @Test
    fun endWorksWhenActive() = runComposeUiTest {
        mainClock.autoAdvance = false
        val rec = showScreen(VoiceSessionState(phase = VoicePhase.speaking))
        onNodeWithTag("voice-end").performClick()
        assertEquals(1, rec.end)
    }

    @Test
    fun textOnlyRouteShowsTextOnly() = runComposeUiTest {
        showScreen(VoiceSessionState(), route = ActiveVoiceRoute.textOnly)
        // A route that needs attention starts open.
        assertText("Text only")
        assertText("Voice is off for this server")
        assertText("Keyboard")
        assertText("Answers")
    }

    @Test
    fun nativeRouteShowsUnsupportedNote() = runComposeUiTest {
        showScreen(VoiceSessionState(), route = ActiveVoiceRoute.hermesNative)
        assertText("Hermes native voice")
        assertText("Not supported by this build yet.")
    }

    @Test
    fun noOverflowAt360x640WithLongHostAndLongText() = runComposeUiTest {
        mainClock.autoAdvance = false
        showScreen(
            VoiceSessionState(
                phase = VoicePhase.speaking,
                lastUserText = "word ".repeat(80),
                lastReplyText = "reply ".repeat(80),
            ),
            route = ActiveVoiceRoute.textOnly,
            connection = ServerConnectionState(
                status = ConnectionStatus.failed,
                serverUrl = "http://" + "very-long-host-name.".repeat(6) + "example.com:8642",
            ),
        )
        mainClock.advanceTimeBy(500)
        waitForIdle()
        assertScreenFitsAndControlsVisible()
    }

    // The header buttons and the chip hand back to navigation.
    @Test
    fun headerChipAndTranscriptButtonCallTheirActions() = runComposeUiTest {
        val rec = showScreen(VoiceSessionState())
        onNodeWithTag("voice-connection-chip").performClick()
        onNodeWithTag("voice-open-transcript").performClick()
        assertEquals(1, rec.connection)
        assertEquals(1, rec.transcript)
    }

    @Test
    fun headerShowsNoServerAndConnectionWords() = runComposeUiTest {
        showScreen(VoiceSessionState(), connection = ServerConnectionState())
        assertText("No server")
        assertText("Not connected")
    }

    @Test
    fun talkButtonLabelFollowsThePhase() = runComposeUiTest {
        mainClock.autoAdvance = false
        showScreen(VoiceSessionState(phase = VoicePhase.listening))
        onNodeWithTag("voice-talk").assertContentDescriptionEquals("Done talking")
    }

    @Test
    fun thinkingActivityShowsHeadlineStepsReasoningAndHoldingLine() = runComposeUiTest {
        mainClock.autoAdvance = false
        showScreen(
            VoiceSessionState(
                phase = VoicePhase.thinking,
                holdingLine = "Still working on it.",
                thinking = ThinkingView(
                    headline = "Running a command",
                    steps = listOf(
                        ActivityStep(text = "Searched the web", done = true),
                        ActivityStep(text = "ls -la /tmp"),
                    ),
                    reasoning = "I should list the files first.",
                ),
            ),
        )
        onNodeWithTag("thinking-activity").assertExists()
        assertText("Running a command")
        assertText("Searched the web")
        assertText("ls -la /tmp")
        assertText("I should list the files first.")
        assertText("“Still working on it.”")
    }

    @Test
    fun emptyThinkingViewShowsPlainThinkingAndNoSteps() = runComposeUiTest {
        mainClock.autoAdvance = false
        showScreen(VoiceSessionState(phase = VoicePhase.thinking))
        assertText("Thinking")
        assertEquals(0, onAllNodesWithTag("thinking-step-check").size)
        assertEquals(0, onAllNodesWithTag("thinking-step-spinner").size)
    }

    @Test
    fun thinkingActivityIsAbsentWhileListening() = runComposeUiTest {
        showScreen(
            VoiceSessionState(
                phase = VoicePhase.listening,
                thinking = ThinkingView(headline = "Running a command"),
            ),
        )
        assertEquals(0, onAllNodesWithTag("thinking-activity").size)
        assertNoText("Running a command")
    }

    @Test
    fun noOverflowAt360x640WithLongThinkingContent() = runComposeUiTest {
        mainClock.autoAdvance = false
        val long = "a very long step description ".repeat(6)
        showScreen(
            VoiceSessionState(
                phase = VoicePhase.thinking,
                lastUserText = "word ".repeat(80),
                holdingLine = long,
                thinking = ThinkingView(
                    headline = "Running a rather long command headline ".repeat(3),
                    steps = List(4) { i -> ActivityStep(text = "$i $long", done = i < 3) },
                    reasoning = "thinking about things ".repeat(40),
                ),
            ),
        )
        mainClock.advanceTimeBy(500)
        waitForIdle()
        assertScreenFitsAndControlsVisible()
    }

    private fun ComposeUiTest.assertScreenFitsAndControlsVisible() {
        // The middle block is scaled down to fit, so the controls stay on screen.
        onNodeWithTag("voice-talk").assertIsDisplayed()
        onNodeWithTag("voice-end").assertIsDisplayed()
        onNodeWithTag("voice-mute").assertIsDisplayed()
    }

    private fun ComposeUiTest.onAllNodesWithTag(tag: String) =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.routeDescription(): String =
    onNodeWithTag("voice-route-stepper").fetchSemanticsNode()
        .config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString(" ")
