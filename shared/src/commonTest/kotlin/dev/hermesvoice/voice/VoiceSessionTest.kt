package dev.hermesvoice.voice

import dev.hermesvoice.chat.ConversationController
import dev.hermesvoice.chat.ConversationState
import dev.hermesvoice.chat.MessageOrigin
import dev.hermesvoice.chat.a2ui.ReplyComponent
import dev.hermesvoice.chat.a2ui.ReplySurface
import dev.hermesvoice.testing.FakeHermesApi
import dev.hermesvoice.testing.InMemoryConversationStore
import dev.hermesvoice.testing.FakeCompanionModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import dev.hermesvoice.testing.FakePrefetchTts
import dev.hermesvoice.testing.FakeTts
import dev.hermesvoice.testing.ReplyFeed
import dev.hermesvoice.testing.ScriptedStt
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The session with its engines faked, on the test's virtual clock. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class SessionRig(
    private val test: TestScope,
    var handsFree: Boolean = true,
    val tts: FakeTts = FakeTts(),
) {
    val stt = ScriptedStt()
    val sent = mutableListOf<String>()
    var cancelSendCount = 0
    lateinit var reply: ReplyFeed
    val phases = mutableListOf<VoicePhase>()
    val logs = mutableListOf<String>()

    val session = VoiceSession(
        stt = stt,
        tts = tts,
        send = { text ->
            sent.add(text)
            reply = ReplyFeed()
            reply.flow
        },
        cancelSend = { cancelSendCount++ },
        scope = test.backgroundScope,
        options = { VoiceSessionOptions(handsFree = handsFree, locale = "en-US") },
        describeError = { "ERR: $it" },
        timeSource = test.testScheduler.timeSource,
        log = { logs.add(it) },
    )

    init {
        test.backgroundScope.launch(UnconfinedTestDispatcher(test.testScheduler)) {
            session.state.collect { s ->
                if (phases.isEmpty() || phases.last() != s.phase) phases.add(s.phase)
            }
        }
    }

    val state: VoiceSessionState get() = session.state.value

    /** Lets every queued coroutine run, without moving the clock. */
    fun settle() = test.runCurrent()
}

class VoiceSessionTest {
    @Test
    fun aRecognizerThatIsStillLoadingDoesNotShowAsListening() = runTest {
        val r = SessionRig(this)
        val prepared = CompletableDeferred<Boolean>()
        r.stt.pendingPreparation = prepared
        backgroundScope.launch { r.session.talkPressed() }
        r.settle()

        assertTrue(r.state.active)
        assertEquals(VoicePhase.preparing, r.state.phase)
        assertEquals(0, r.stt.listenCount)

        prepared.complete(true)
        r.settle()
        assertEquals(VoicePhase.listening, r.state.phase)
        assertEquals(1, r.stt.listenCount)
    }

    @Test
    fun cancellingWhileTheRecognizerLoadsPreventsTheMicrophoneFromOpening() = runTest {
        val r = SessionRig(this)
        val prepared = CompletableDeferred<Boolean>()
        r.stt.pendingPreparation = prepared
        backgroundScope.launch { r.session.talkPressed() }
        r.settle()

        r.session.talkPressed()
        assertEquals(VoicePhase.idle, r.state.phase)
        prepared.complete(true)
        r.settle()
        assertEquals(VoicePhase.idle, r.state.phase)
        assertEquals(0, r.stt.listenCount)
    }

    @Test
    fun decodedCardsNeverReachSpeechOrCompanionRewrite() = runTest {
        for (rewrite in listOf(false, true)) {
            val api = FakeHermesApi()
            val controller = ConversationController(ConversationState(), { api }, InMemoryConversationStore(), backgroundScope)
            val stt = ScriptedStt()
            val tts = FakeTts()
            val model = FakeCompanionModel { flowOf("Two openings tomorrow.") }
            val session = VoiceSession(
                stt = stt, tts = tts,
                send = { controller.send(it, MessageOrigin.spoken) },
                cancelSend = { controller.cancel() },
                scope = backgroundScope,
                options = { VoiceSessionOptions(handsFree = false) },
                voicer = if (rewrite) ReplyVoicer(companion = { model }, profile = { VoiceProfile(languages = setOf("en")) }) else ReplyVoicer(),
                timeSource = testScheduler.timeSource,
            )
            val surface = ReplySurface("times", "2:30 PM", listOf(
                ReplyComponent.Column("root", listOf("label")),
                ReplyComponent.Text("label", "2:30 PM"),
            ), ReplySurface.DISPLAY_CATALOG)
            session.talkPressed()
            stt.hear("Openings?")
            runCurrent()
            api.last.open("session")
            val reply = "Two openings tomorrow.\n```a2ui\n${surface.encode()}\n```\n"
            reply.chunked(2).forEach { api.last.delta(it) }
            api.last.done()
            runCurrent()
            assertEquals(listOf("Two openings tomorrow."), tts.spoken)
            if (rewrite) {
                assertEquals(1, model.requests.size)
                assertTrue(model.requests.single().prompt.contains("Two openings tomorrow."))
                assertFalse(model.requests.single().prompt.contains("a2ui"))
                assertFalse(model.requests.single().prompt.contains("2:30 PM"))
            }
            assertNotNull(controller.state.value.messages.last().surface)
            session.end()
            controller.dispose()
        }
    }

    @Test
    fun recognizerClosingWithoutFinalLetsTheUserStartAgain() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        r.stt.current!!.close()
        r.settle()

        assertEquals(VoicePhase.idle, r.state.phase)
        assertNotNull(r.state.error)
        assertTrue(r.logs.any { "stt closed_without_final" in it })
        r.session.talkPressed()
        assertEquals(2, r.stt.listenCount)
        assertEquals(VoicePhase.listening, r.state.phase)
    }

    @Test
    fun startsIdle() = runTest {
        val r = SessionRig(this)
        assertEquals(VoicePhase.idle, r.state.phase)
        assertFalse(r.state.active)
    }

    @Test
    fun fullTurnListeningThinkingSpeakingListeningHandsFree() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        assertEquals(VoicePhase.listening, r.state.phase)
        assertEquals("en-US", r.stt.lastLocale)

        r.stt.current!!.trySend(SttLevel(0.5))
        r.stt.current!!.trySend(SttPartial("what is"))
        r.settle()
        assertEquals(0.5, r.state.level)
        assertEquals("what is", r.state.partialTranscript)

        r.stt.hear("What is open?")
        r.settle()
        assertEquals(VoicePhase.thinking, r.state.phase)
        assertEquals(listOf("What is open?"), r.sent)
        assertEquals("What is open?", r.state.lastUserText)
        assertEquals("", r.state.partialTranscript)

        // A partial sentence does not start speech yet.
        r.reply.add("Two items are")
        r.settle()
        assertEquals(VoicePhase.thinking, r.state.phase)
        assertTrue(r.tts.spoken.isEmpty())

        r.reply.add(" open. The first is the")
        r.settle()
        assertEquals(VoicePhase.speaking, r.state.phase)
        assertEquals(listOf("Two items are open."), r.tts.spoken)

        r.reply.add(" changelog.")
        r.reply.close()
        r.settle()
        // Still on the first sentence; second is queued.
        assertEquals(listOf("Two items are open."), r.tts.spoken)

        r.tts.finishSentence()
        r.settle()
        assertEquals(listOf("Two items are open.", "The first is the changelog."), r.tts.spoken)
        assertEquals(VoicePhase.speaking, r.state.phase)

        r.tts.finishSentence()
        r.settle()
        assertEquals(VoicePhase.listening, r.state.phase)
        assertEquals(2, r.stt.listenCount)
        assertEquals("Two items are open. The first is the changelog.", r.state.lastReplyText)
        assertTrue(r.logs.any { "hermes first_text" in it })
        assertTrue(r.logs.any { "tts finished" in it })
        assertTrue(r.logs.none { "What is open?" in it || "changelog" in it })
        assertEquals(
            listOf(
                VoicePhase.idle,
                VoicePhase.preparing,
                VoicePhase.listening,
                VoicePhase.thinking,
                VoicePhase.speaking,
                VoicePhase.preparing,
                VoicePhase.listening,
            ),
            r.phases,
        )
    }

    @Test
    fun replyDeliveredAsOneBigChunkIsSpokenSentenceBySentence() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        r.stt.hear("hi")
        r.settle()
        r.reply.add("First sentence. Second sentence! Third one?")
        r.reply.close()
        r.settle()
        assertEquals(listOf("First sentence."), r.tts.spoken)
        r.tts.finishSentence()
        r.settle()
        r.tts.finishSentence()
        r.settle()
        assertEquals(listOf("First sentence.", "Second sentence!", "Third one?"), r.tts.spoken)
        assertEquals(VoicePhase.speaking, r.state.phase)
        r.tts.finishSentence()
        r.settle()
        assertEquals(VoicePhase.listening, r.state.phase)
    }

    @Test
    fun speechPausesWhileTheStreamIsSlowThenResumes() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        r.stt.hear("hi")
        r.settle()
        r.reply.add("One. ")
        r.settle()
        r.tts.finishSentence()
        r.settle()
        // Queue drained but the reply is not finished: stay in speaking.
        assertEquals(VoicePhase.speaking, r.state.phase)
        assertFalse(r.tts.isSpeaking)
        r.reply.add("Two.")
        r.reply.close()
        r.settle()
        assertEquals(listOf("One.", "Two."), r.tts.spoken)
        r.tts.finishSentence()
        r.settle()
        assertEquals(VoicePhase.listening, r.state.phase)
    }

    @Test
    fun aSentenceThatArrivesWhileOneIsPlayingIsPrefetchedAtOnce() = runTest {
        val tts = FakePrefetchTts()
        val r = SessionRig(this, tts = tts)
        r.session.talkPressed()
        r.stt.hear("hi")
        r.settle()
        r.reply.add("One. ")
        r.settle()
        assertEquals(listOf("One."), tts.spoken)
        // Nothing queued behind it yet, so nothing to prepare.
        assertTrue(tts.prefetched.isEmpty())

        // Hermes writes the next sentence while the first one plays: it is
        // prepared now, not when the first one ends.
        r.reply.add("Two. ")
        r.settle()
        assertEquals(listOf("Two."), tts.prefetched)

        // A third sentence waits behind the second; it is prepared once the
        // second starts playing, so one sentence is made ahead at a time.
        r.reply.add("Three.")
        r.reply.close()
        r.settle()
        assertEquals(listOf("Two."), tts.prefetched)
        tts.finishSentence()
        r.settle()
        assertEquals(listOf("One.", "Two."), tts.spoken)
        assertEquals(listOf("Two.", "Three."), tts.prefetched)
        tts.finishSentence()
        r.settle()
        tts.finishSentence()
        r.settle()
        assertEquals(listOf("One.", "Two.", "Three."), tts.spoken)
        assertEquals(VoicePhase.listening, r.state.phase)
    }

    @Test
    fun aVoiceThatWorksTwoAheadIsGivenTheNextTwoSentences() = runTest {
        val tts = FakePrefetchTts(lookAhead = 2)
        val r = SessionRig(this, tts = tts)
        r.session.talkPressed()
        r.stt.hear("hi")
        r.settle()
        r.reply.add("One. ")
        r.settle()
        r.reply.add("Two. Three. Four.")
        r.reply.close()
        r.settle()
        assertEquals(listOf("Two.", "Three."), tts.prefetched)
        tts.finishSentence()
        r.settle()
        assertEquals(listOf("One.", "Two."), tts.spoken)
        assertEquals(listOf("Two.", "Three.", "Three.", "Four."), tts.prefetched)
    }

    @Test
    fun aSentenceQueuedAfterSpeechCaughtUpIsSpokenNotPrefetched() = runTest {
        val tts = FakePrefetchTts()
        val r = SessionRig(this, tts = tts)
        r.session.talkPressed()
        r.stt.hear("hi")
        r.settle()
        r.reply.add("One. ")
        r.settle()
        tts.finishSentence()
        r.settle()
        r.reply.add("Two.")
        r.reply.close()
        r.settle()
        assertEquals(listOf("One.", "Two."), tts.spoken)
        assertTrue(tts.prefetched.isEmpty())
    }

    @Test
    fun aReplyIsSpokenWhileTheInterruptedVoiceHasNotReturnedYet() = runTest {
        // Like Kokoro interrupted while it is still making a sentence: the old
        // call returns only when that work is done.
        val busy = CompletableDeferred<Unit>()
        val tts = object : FakeTts() {
            override suspend fun speak(text: String, locale: String?) {
                if (text == "Old.") {
                    spoken.add(text)
                    busy.await()
                } else {
                    super.speak(text, locale)
                }
            }
        }
        val r = SessionRig(this, handsFree = false, tts = tts)
        r.session.talkPressed()
        r.stt.hear("hi")
        r.settle()
        r.reply.add("Old. ")
        r.settle()
        r.session.interrupt()
        r.stt.hear("again")
        r.settle()
        r.reply.add("New. ")
        r.settle()
        assertEquals(listOf("Old.", "New."), tts.spoken)

        // The old call returning must not disturb the new turn.
        busy.complete(Unit)
        r.settle()
        r.reply.add("More.")
        r.reply.close()
        r.settle()
        assertEquals(listOf("Old.", "New."), tts.spoken)
        tts.finishSentence()
        r.settle()
        assertEquals(listOf("Old.", "New.", "More."), tts.spoken)
        tts.finishSentence()
        r.settle()
        assertEquals(VoicePhase.idle, r.state.phase)
    }

    @Test
    fun withoutHandsFreeTheTurnEndsIdle() = runTest {
        val r = SessionRig(this, handsFree = false)
        r.session.talkPressed()
        r.stt.hear("hi")
        r.settle()
        r.reply.add("Done.")
        r.reply.close()
        r.settle()
        r.tts.finishSentence()
        r.settle()
        assertEquals(VoicePhase.idle, r.state.phase)
        assertEquals(1, r.stt.listenCount)
    }

    @Test
    fun talkButtonWhileListeningFinishesTheUtterance() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        r.session.talkPressed()
        r.settle()
        assertEquals(1, r.stt.stopCount)
        assertEquals(VoicePhase.thinking, r.state.phase)
        assertEquals(listOf("stopped early"), r.sent)
    }

    @Test
    fun interruptWhileThinkingCancelsTheRequestAndListens() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        r.stt.hear("long question")
        r.settle()
        assertEquals(VoicePhase.thinking, r.state.phase)

        r.session.talkPressed()
        r.settle()
        assertEquals(1, r.cancelSendCount)
        assertFalse(r.reply.listening)
        assertEquals(VoicePhase.listening, r.state.phase)
        assertEquals(2, r.stt.listenCount)
    }

    @Test
    fun interruptWhileSpeakingStopsSpeechDropsTheQueueAndListens() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        r.stt.hear("hi")
        r.settle()
        r.reply.add("One. Two. Three. ")
        r.settle()
        assertEquals(VoicePhase.speaking, r.state.phase)
        assertEquals(listOf("One."), r.tts.spoken)

        r.session.talkPressed()
        r.settle()
        assertTrue(r.tts.stopCount >= 1)
        assertEquals(1, r.cancelSendCount)
        assertEquals(VoicePhase.listening, r.state.phase)
        // Nothing else from the interrupted reply is spoken.
        assertEquals(listOf("One."), r.tts.spoken)

        // The old reply stream is dead: late deltas are ignored.
        assertFalse(r.reply.listening)
    }

    @Test
    fun aNewTurnAfterAnInterruptWorksNormally() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        r.stt.hear("first")
        r.settle()
        r.session.interrupt()
        r.stt.hear("second")
        r.settle()
        assertEquals(listOf("first", "second"), r.sent)
        r.reply.add("Answer.")
        r.reply.close()
        r.settle()
        assertEquals(listOf("Answer."), r.tts.spoken)
    }

    @Test
    fun silenceReopensTheMicABoundedNumberOfTimesThenIdles() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        r.stt.hear("")
        r.settle()
        assertEquals(VoicePhase.listening, r.state.phase)
        r.stt.hear("  ")
        r.settle()
        assertEquals(VoicePhase.listening, r.state.phase)
        r.stt.hear("")
        r.settle()
        assertEquals(VoicePhase.idle, r.state.phase)
        assertEquals(3, r.stt.listenCount)
        assertTrue(r.sent.isEmpty())
    }

    @Test
    fun silenceWithoutHandsFreeGoesIdleImmediately() = runTest {
        val r = SessionRig(this, handsFree = false)
        r.session.talkPressed()
        r.stt.hear("")
        r.settle()
        assertEquals(VoicePhase.idle, r.state.phase)
    }

    @Test
    fun hermesErrorEndsIdleWithAMessageAndStopsSpeech() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        r.stt.hear("hi")
        r.settle()
        r.reply.add("Partial sentence. ")
        r.settle()
        r.reply.fail(IllegalStateException("boom"))
        r.settle()
        assertEquals(VoicePhase.idle, r.state.phase)
        assertTrue(r.state.error!!.contains("boom"))
        assertTrue(r.tts.stopCount >= 1)
        // Error is cleared by the next turn.
        r.session.talkPressed()
        assertNull(r.state.error)
    }

    @Test
    fun speechRecognitionErrorEndsIdleWithAMessage() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        r.stt.current!!.close(SpeechEngineException("mic denied"))
        r.settle()
        assertEquals(VoicePhase.idle, r.state.phase)
        assertTrue(r.state.error!!.contains("mic denied"))
    }

    @Test
    fun unavailableRecogniserReportsAnError() = runTest {
        val r = SessionRig(this)
        r.stt.available = false
        r.session.talkPressed()
        r.settle()
        assertEquals(VoicePhase.idle, r.state.phase)
        assertNotNull(r.state.error)
        assertEquals(0, r.stt.listenCount)
    }

    @Test
    fun textToSpeechFailureCancelsTheTurn() = runTest {
        val r = SessionRig(this)
        r.tts.failWith = SpeechEngineException("no voice")
        r.session.talkPressed()
        r.stt.hear("hi")
        r.settle()
        r.reply.add("Hello there. ")
        r.settle()
        assertEquals(VoicePhase.idle, r.state.phase)
        assertTrue(r.state.error!!.contains("no voice"))
        assertEquals(1, r.cancelSendCount)
    }

    @Test
    fun emptyReplyGoesBackToListening() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        r.stt.hear("hi")
        r.settle()
        r.reply.close()
        r.settle()
        assertTrue(r.tts.spoken.isEmpty())
        assertEquals(VoicePhase.listening, r.state.phase)
    }

    @Test
    fun markdownIsNotReadAloud() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        r.stt.hear("hi")
        r.settle()
        r.reply.add("**Done.** See `main.dart`.")
        r.reply.close()
        r.settle()
        assertEquals("Done.", r.tts.spoken.first())
    }

    @Test
    fun muteWhileListeningStopsTheMicReplyDoesNotReopenIt() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        r.session.setMuted(true)
        assertEquals(VoicePhase.idle, r.state.phase)
        assertTrue(r.state.muted)
        assertTrue(r.stt.cancelCount >= 1)

        // Talk button un-mutes and listens.
        r.session.talkPressed()
        assertFalse(r.state.muted)
        assertEquals(VoicePhase.listening, r.state.phase)

        r.stt.hear("hi")
        r.settle()
        r.session.setMuted(true)
        assertEquals(VoicePhase.thinking, r.state.phase)
        r.reply.add("Ok.")
        r.reply.close()
        r.settle()
        r.tts.finishSentence()
        r.settle()
        assertEquals(VoicePhase.idle, r.state.phase)
    }

    @Test
    fun endStopsEverythingFromAnyPhase() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        r.stt.hear("hi")
        r.settle()
        r.reply.add("Talking now. More. ")
        r.settle()
        r.session.end()
        assertEquals(VoicePhase.idle, r.state.phase)
        assertEquals(1, r.cancelSendCount)
        assertFalse(r.tts.isSpeaking)
        r.settle()
        assertEquals(VoicePhase.idle, r.state.phase)
        assertEquals(listOf("Talking now."), r.tts.spoken)
    }

    @Test
    fun speakOnceSpeaksAndReturnsToIdle() = runTest {
        val r = SessionRig(this)
        val done = backgroundScope.launch { r.session.speakOnce("Hello. World.") }
        r.settle()
        assertEquals(VoicePhase.speaking, r.state.phase)
        r.tts.finishSentence()
        r.settle()
        r.tts.finishSentence()
        r.settle()
        assertTrue(done.isCompleted)
        assertEquals(listOf("Hello.", "World."), r.tts.spoken)
        assertEquals(VoicePhase.idle, r.state.phase)
    }

    @Test
    fun switchingReplayTransfersPlaybackUntilStopped() = runTest {
        val r = SessionRig(this)
        backgroundScope.launch { r.session.speakOnce("First. More.", messageId = "first") }
        r.settle()
        assertEquals("first", r.state.replayingMessageId)

        backgroundScope.launch { r.session.speakOnce("Second.", messageId = "second") }
        r.settle()
        assertEquals("second", r.state.replayingMessageId)
        assertEquals(listOf("First.", "Second."), r.tts.spoken)

        r.session.end()
        r.settle()
        assertNull(r.state.replayingMessageId)
        assertEquals(VoicePhase.idle, r.state.phase)
    }

    @Test
    fun staleRecogniserResultsAfterEndAreIgnored() = runTest {
        val r = SessionRig(this)
        r.session.talkPressed()
        val old = r.stt.current!!
        r.session.end()
        old.trySend(SttFinal("ghost"))
        r.settle()
        assertTrue(r.sent.isEmpty())
        assertEquals(VoicePhase.idle, r.state.phase)
    }
}
