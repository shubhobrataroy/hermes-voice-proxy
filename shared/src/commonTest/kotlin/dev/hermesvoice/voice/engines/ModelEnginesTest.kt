package dev.hermesvoice.voice.engines

import dev.hermesvoice.testing.FakePlayer
import dev.hermesvoice.testing.FakeSynth
import dev.hermesvoice.testing.PlayedClip
import dev.hermesvoice.testing.settle
import dev.hermesvoice.voice.SpeechEngineException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class ModelEnginesTest {
    private class Rig(scope: TestScope) {
        val synth = FakeSynth()
        val player = FakePlayer()
        val tts = NeuralTextToSpeech(
            id = "piper",
            label = "Piper",
            synthesizer = synth,
            player = player,
            scope = scope,
            timeSource = scope.testScheduler.timeSource,
        )
    }

    // NeuralTextToSpeech

    @Test
    fun speakLoadsSynthesizesAndPlaysAndCompletesWhenThePlayerFinishes() = runTest {
        val r = Rig(this)
        var completed = false
        val done = launch {
            r.tts.speak("Hello there.")
            completed = true
        }
        settle()

        assertEquals(1, r.synth.loadCount)
        assertEquals(listOf("Hello there."), r.synth.texts)
        assertEquals(1, r.player.plays.size)
        assertEquals(PlayedClip(100, 22050), r.player.plays.single())
        assertFalse(completed)

        r.player.finish()
        done.join()
        assertTrue(completed)
    }

    @Test
    fun blankTextDoesNothing() = runTest {
        val r = Rig(this)
        r.tts.speak("   ")
        assertEquals(0, r.synth.loadCount)
        assertTrue(r.synth.texts.isEmpty())
        assertTrue(r.player.plays.isEmpty())
    }

    @Test
    fun stopDuringPlaybackCompletesThePendingSpeakAndStopsThePlayer() = runTest {
        val r = Rig(this)
        val done = launch { r.tts.speak("Long sentence.") }
        settle()
        assertEquals(1, r.player.plays.size)

        r.tts.stop()
        done.join()
        assertTrue(done.isCompleted)
        assertEquals(1, r.player.stopCount)
    }

    @Test
    fun stopWhileSynthesisIsRunningNothingIsPlayedAndSpeakCompletes() = runTest {
        val r = Rig(this)
        val hold = CompletableDeferred<Unit>()
        r.synth.hold = hold
        val done = launch { r.tts.speak("Still synthesizing.") }
        settle()
        assertEquals(listOf("Still synthesizing."), r.synth.texts)

        r.tts.stop()
        hold.complete(Unit)
        done.join()
        assertTrue(done.isCompleted)
        assertTrue(r.player.plays.isEmpty())
    }

    @Test
    fun aSynthesizerFailureSurfacesAsSpeechEngineException() = runTest {
        val r = Rig(this)
        r.synth.synthError = IllegalStateException("bad phonemes")
        assertFailsWith<SpeechEngineException> { r.tts.speak("Hi.") }
        assertTrue(r.player.plays.isEmpty())
    }

    @Test
    fun aLoadFailureFromPrepareSurfacesAsSpeechEngineException() = runTest {
        val r = Rig(this)
        r.synth.loadError = IllegalStateException("missing model file")
        assertFailsWith<SpeechEngineException> { r.tts.prepare() }
    }

    @Test
    fun aPlayerFailureSurfacesAsSpeechEngineException() = runTest {
        val r = Rig(this)
        r.player.playError = IllegalStateException("audio track closed")
        assertFailsWith<SpeechEngineException> { r.tts.speak("Hi.") }
    }

    // GemmaTranscriber.languagesFor

    @Test
    fun noLocaleMeansBanglaAndEnglish() {
        assertEquals(listOf("bn", "en"), GemmaTranscriber.languagesFor(null))
    }

    @Test
    fun englishAloneIsEnglishOnly() {
        assertEquals(listOf("en"), GemmaTranscriber.languagesFor("en-US"))
    }

    @Test
    fun banglaPairsWithEnglish() {
        assertEquals(listOf("bn", "en"), GemmaTranscriber.languagesFor("bn-BD"))
    }

    @Test
    fun aSupportedLanguagePairsWithEnglish() {
        assertEquals(listOf("hi", "en"), GemmaTranscriber.languagesFor("hi"))
    }

    @Test
    fun anUnsupportedLanguageFallsBackToBanglaAndEnglish() {
        assertEquals(listOf("bn", "en"), GemmaTranscriber.languagesFor("sw-KE"))
    }

    // Behaviour beyond the original cases: prefetch is used by the next speak.

    @Test
    fun aPrefetchedSentenceIsNotSynthesizedAgain() = runTest {
        val r = Rig(this)
        r.tts.prefetch("Next one.")
        settle()
        assertEquals(listOf("Next one."), r.synth.texts)

        val done = launch { r.tts.speak("Next one.") }
        settle()
        assertEquals(listOf("Next one."), r.synth.texts)
        assertEquals(1, r.player.plays.size)
        r.player.finish()
        done.join()
    }

    // Working ahead, and a head start for a slow voice.

    /** A voice that takes [secondsPerSentence] to make each one-second sentence, [next] slower. */
    private fun slowRig(scope: TestScope, secondsPerSentence: Double, next: String = "", nextSeconds: Double = 0.0): Rig {
        val r = Rig(scope)
        r.synth.samples = 22050
        r.synth.delayMs = { text ->
            ((if (text == next) nextSeconds else secondsPerSentence) * 1000).toLong()
        }
        return r
    }

    @Test
    fun aFastVoiceStartsAtOnceEvenWhileTheNextSentenceIsBeingMade() = runTest {
        val r = slowRig(this, secondsPerSentence = 0.2, next = "Two.", nextSeconds = 2.0)
        val done = launch { r.tts.speak("One.") }
        r.tts.prefetch("Two.")
        advanceTimeBy(201)
        assertEquals(1, r.player.plays.size)
        r.player.finish()
        done.join()
    }

    @Test
    fun aSlowVoiceStartingFromSilenceWaitsForTheNextSentence() = runTest {
        val r = slowRig(this, secondsPerSentence = 1.0, next = "Two.", nextSeconds = 2.5)
        val done = launch { r.tts.speak("One.") }
        r.tts.prefetch("Two.")
        // "One." is ready after a second, but "Two." is not: hold "One." back.
        advanceTimeBy(1_100)
        assertTrue(r.player.plays.isEmpty())
        advanceTimeBy(1_500)
        assertEquals(1, r.player.plays.size)
        r.player.finish()
        done.join()

        // The next sentence follows at once, made while "One." waited and played.
        val second = launch { r.tts.speak("Two.") }
        runCurrent()
        assertEquals(2, r.player.plays.size)
        assertEquals(listOf("One.", "Two."), r.synth.texts)
        r.player.finish()
        second.join()
    }

    @Test
    fun theHeadStartIsCapped() = runTest {
        val r = slowRig(this, secondsPerSentence = 1.0, next = "Two.", nextSeconds = 30.0)
        val done = launch { r.tts.speak("One.") }
        r.tts.prefetch("Two.")
        advanceTimeBy(3_900)
        assertTrue(r.player.plays.isEmpty())
        advanceTimeBy(200)
        assertEquals(1, r.player.plays.size)
        r.tts.stop()
        done.join()
    }

    @Test
    fun aSlowVoiceMidSpeechDoesNotWaitAgain() = runTest {
        val r = slowRig(this, secondsPerSentence = 1.0, next = "Three.", nextSeconds = 5.0)
        r.tts.prefetch("Two.")
        val first = launch { r.tts.speak("One.") }
        advanceTimeBy(1_100)
        assertEquals(1, r.player.plays.size)
        r.player.finish()
        first.join()

        // "Two." continues the speech: it plays without waiting for "Three.".
        val second = launch { r.tts.speak("Two.") }
        r.tts.prefetch("Three.")
        runCurrent()
        assertEquals(2, r.player.plays.size)
        r.tts.stop()
        second.join()
    }

    @Test
    fun stopEndsAHeadStartAtOnce() = runTest {
        val r = slowRig(this, secondsPerSentence = 1.0, next = "Two.", nextSeconds = 30.0)
        var finished = false
        val done = launch {
            r.tts.speak("One.")
            finished = true
        }
        r.tts.prefetch("Two.")
        advanceTimeBy(1_500)
        r.tts.stop()
        runCurrent()
        assertTrue(finished)
        assertTrue(r.player.plays.isEmpty())
        done.join()
    }

    @Test
    fun itWorksTwoSentencesAheadAndDropsOnesThatWereSkipped() = runTest {
        val r = Rig(this)
        assertEquals(2, r.tts.lookAhead)
        r.tts.prefetch("Two.")
        r.tts.prefetch("Three.")
        runCurrent()
        assertEquals(listOf("Two.", "Three."), r.synth.texts)

        // "Two." was never spoken; "Three." uses what was made ahead.
        val done = launch { r.tts.speak("Three.") }
        runCurrent()
        assertEquals(listOf("Two.", "Three."), r.synth.texts)
        assertEquals(1, r.player.plays.size)
        r.player.finish()
        done.join()

        // A later "Two." is made again: the skipped one was dropped.
        val again = launch { r.tts.speak("Two.") }
        runCurrent()
        assertEquals(listOf("Two.", "Three.", "Two."), r.synth.texts)
        r.player.finish()
        again.join()
    }
}
