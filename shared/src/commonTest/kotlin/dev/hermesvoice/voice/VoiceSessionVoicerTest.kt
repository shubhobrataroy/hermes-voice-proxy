package dev.hermesvoice.voice

import dev.hermesvoice.chat.AgentActivity
import dev.hermesvoice.chat.AgentToolStarted
import dev.hermesvoice.testing.FakeCompanionModel
import dev.hermesvoice.testing.FakeHermesApi
import dev.hermesvoice.testing.FakeTts
import dev.hermesvoice.testing.ReplyFeed
import dev.hermesvoice.testing.ScriptedStt
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private fun TestScope.passTime(duration: Duration) {
    advanceTimeBy(duration)
    runCurrent()
}

class VoiceSessionOnDeviceModelTest {
    private class Rig(test: TestScope) {
        val stt = ScriptedStt()
        val tts = FakeTts()
        val script = ReplyFeed()
        val model = FakeCompanionModel { script.flow }
        lateinit var reply: ReplyFeed
        val session = VoiceSession(
            stt = stt,
            tts = tts,
            send = {
                reply = ReplyFeed()
                reply.flow
            },
            cancelSend = {},
            scope = test.backgroundScope,
            options = { VoiceSessionOptions(handsFree = false) },
            voicer = ReplyVoicer(
                companion = { model },
                profile = { VoiceProfile(languages = setOf("en")) },
            ),
            timeSource = test.testScheduler.timeSource,
        )
        val state: VoiceSessionState get() = session.state.value
    }

    @Test
    fun nothingIsSaidUntilHermesHasFinishedThenTheScript() = runTest {
        val r = Rig(this)
        r.session.talkPressed()
        r.stt.hear("Why did it fail?")
        runCurrent()

        r.reply.add("## Result\n- The login test failed. ")
        r.reply.add("See `auth.dart`.\n")
        runCurrent()
        assertTrue(r.tts.spoken.isEmpty())
        assertEquals(VoicePhase.thinking, r.state.phase)
        assertTrue(r.model.requests.isEmpty())

        r.reply.close()
        runCurrent()
        assertEquals(1, r.model.requests.size)
        assertEquals(VoicePhase.thinking, r.state.phase)
        assertEquals("Putting it into words", r.state.thinking.headline)

        r.script.add("The login test failed. ")
        runCurrent()
        assertEquals(listOf("The login test failed."), r.tts.spoken)
        assertEquals(VoicePhase.speaking, r.state.phase)

        r.script.add("The details are on the screen.")
        r.script.close()
        runCurrent()
        r.tts.finishSentence()
        runCurrent()
        assertEquals("The details are on the screen.", r.tts.spoken.last())
        r.tts.finishSentence()
        runCurrent()
        assertEquals(VoicePhase.idle, r.state.phase)
        // The screen still shows what Hermes wrote.
        assertTrue(r.state.lastReplyText.contains("## Result"))
    }

    @Test
    fun interruptingWhileTheScriptIsWrittenStopsTheModel() = runTest {
        val r = Rig(this)
        r.session.talkPressed()
        r.stt.hear("Why did it fail?")
        runCurrent()
        r.reply.add("- One.\n- Two.")
        r.reply.close()
        runCurrent()
        assertEquals(1, r.model.requests.size)

        r.session.interrupt()
        runCurrent()
        assertEquals(VoicePhase.listening, r.state.phase)
        assertFalse(r.script.listening)
        assertTrue(r.model.cancels > 0)

        r.script.add("Late sentence.")
        runCurrent()
        assertTrue(r.tts.spoken.isEmpty())
    }
}

class VoiceSessionNarrationTest {
    private class Rig(val test: TestScope, narrate: Boolean = true) {
        val stt = ScriptedStt()
        val tts = FakeTts()
        val activity = MutableSharedFlow<AgentActivity>(extraBufferCapacity = 64)
        lateinit var reply: ReplyFeed
        val session = VoiceSession(
            stt = stt,
            tts = tts,
            send = {
                reply = ReplyFeed()
                reply.flow
            },
            cancelSend = {},
            scope = test.backgroundScope,
            options = { VoiceSessionOptions(handsFree = true, narrate = narrate) },
            activity = activity,
            timeSource = test.testScheduler.timeSource,
        )
        val state: VoiceSessionState get() = session.state.value

        suspend fun ask() {
            session.start()
            test.runCurrent()
            stt.hear("what is the date")
            test.runCurrent()
            assertEquals(VoicePhase.thinking, state.phase)
        }
    }

    @Test
    fun speaksAHoldingLineWhileThinkingThenTheReply() = runTest {
        val r = Rig(this)
        r.ask()
        passTime(3.seconds)
        assertEquals(1, r.tts.spoken.size)
        assertEquals(r.tts.spoken.single(), r.state.holdingLine)
        assertEquals(VoicePhase.thinking, r.state.phase)
        // The microphone is closed while holding lines play, so they cannot
        // be heard as the user's words.
        assertEquals(null, r.stt.current)
        r.tts.finishSentence()
        runCurrent()
        assertEquals("", r.state.holdingLine)

        r.reply.add("It is Thursday. ")
        r.reply.add("Anything else?")
        runCurrent()
        assertEquals(VoicePhase.speaking, r.state.phase)
        assertEquals("It is Thursday.", r.tts.spoken.last())
        assertTrue(r.state.thinking.isEmpty)
        // No more holding lines once the answer has started.
        val count = r.tts.spoken.size
        passTime(40.seconds)
        assertEquals(count, r.tts.spoken.size)
    }

    @Test
    fun aHoldingLineIsCutOffTheMomentTheReplyStarts() = runTest {
        val r = Rig(this)
        r.ask()
        passTime(3.seconds)
        assertTrue(r.tts.isSpeaking) // mid holding line
        val stops = r.tts.stopCount
        r.reply.add("Here you go. ")
        r.reply.add("Done.")
        runCurrent()
        assertEquals(stops + 1, r.tts.stopCount)
        assertEquals("", r.state.holdingLine)
        assertEquals("Here you go.", r.tts.spoken.last())
        assertEquals(VoicePhase.speaking, r.state.phase)
    }

    @Test
    fun tappingToInterruptSilencesTheHoldingLineAtOnce() = runTest {
        val r = Rig(this)
        r.ask()
        passTime(3.seconds)
        assertTrue(r.tts.isSpeaking)
        backgroundScope.launch { r.session.talkPressed() }
        runCurrent()
        // (That the session then listens is covered in VoiceSessionTest.)
        assertFalse(r.tts.isSpeaking)
        assertEquals("", r.state.holdingLine)
        val count = r.tts.spoken.size
        passTime(1.minutes)
        assertEquals(count, r.tts.spoken.size)
    }

    @Test
    fun realToolEventsShowOnScreenAndAreSpoken() = runTest {
        val r = Rig(this)
        r.ask()
        r.activity.tryEmit(AgentToolStarted(tool = "terminal", label = "date"))
        runCurrent()
        assertEquals("Running a command", r.state.thinking.headline)
        passTime(3.seconds)
        assertEquals(listOf("Running a command."), r.tts.spoken)
    }

    @Test
    fun switchedOffSilentButTheScreenStillShowsActivity() = runTest {
        val r = Rig(this, narrate = false)
        r.ask()
        r.activity.tryEmit(AgentToolStarted(tool = "web_search"))
        runCurrent()
        passTime(1.minutes)
        assertTrue(r.tts.spoken.isEmpty())
        assertEquals("Searching the web", r.state.thinking.headline)
    }

    @Test
    fun aFailedTurnStopsTheNarration() = runTest {
        val r = Rig(this)
        r.ask()
        passTime(3.seconds)
        r.reply.fail(SpeechEngineException("boom"))
        runCurrent()
        assertEquals(VoicePhase.idle, r.state.phase)
        assertFalse(r.tts.isSpeaking)
        val count = r.tts.spoken.size
        passTime(1.minutes)
        assertEquals(count, r.tts.spoken.size)
    }
}

class VoiceSessionLocalAnswerTest {
    @Test
    fun sessionSpeaksTheLocalAnswerAndNeverCallsHermes() = runTest {
        val stt = ScriptedStt()
        val tts = FakeTts()
        val sent = mutableListOf<String>()
        val api = FakeHermesApi()
        val session = VoiceSession(
            stt = stt,
            tts = tts,
            send = {
                sent.add(it)
                emptyFlow()
            },
            cancelSend = {},
            scope = backgroundScope,
            options = { VoiceSessionOptions(handsFree = false) },
            localAnswer = LocalAnswers(api = { api }, random = Random(1)).let { answers ->
                { text: String -> answers.match(text) }
            },
            timeSource = testScheduler.timeSource,
        )
        session.talkPressed()
        stt.hear("can you hear me")
        runCurrent()
        assertTrue(sent.isEmpty())
        assertEquals(1, tts.spoken.size)
        assertEquals(tts.spoken.single(), session.state.value.lastReplyText)
        tts.finishSentence()
        runCurrent()
        assertEquals(VoicePhase.idle, session.state.value.phase)
        session.dispose()
    }
}
