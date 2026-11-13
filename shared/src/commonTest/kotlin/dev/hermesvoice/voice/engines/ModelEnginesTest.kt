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
}
