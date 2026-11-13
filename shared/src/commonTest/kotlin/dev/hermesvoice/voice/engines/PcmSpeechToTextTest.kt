package dev.hermesvoice.voice.engines

import dev.hermesvoice.testing.FakeMic
import dev.hermesvoice.testing.FakeTranscriber
import dev.hermesvoice.testing.settle
import dev.hermesvoice.testing.tone
import dev.hermesvoice.voice.SpeechEngineException
import dev.hermesvoice.voice.SttEvent
import dev.hermesvoice.voice.SttFinal
import dev.hermesvoice.voice.SttLevel
import dev.hermesvoice.voice.SttPartial
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

class PcmSpeechToTextTest {
    private val quiet = 40.0
    private val loud = 6000.0

    /** One listen, collected in the background. */
    private class Listen(val job: Job, val events: MutableList<SttEvent>, var error: Throwable? = null)

    private fun TestScope.listen(engine: PcmSpeechToText): Listen {
        val events = mutableListOf<SttEvent>()
        lateinit var result: Listen
        val job = launch {
            try {
                engine.listen().collect { events.add(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                result.error = e
            }
        }
        result = Listen(job, events)
        return result
    }

    @Test
    fun capturesATurnTranscribesItAndReleasesTheMic() = runTest {
        val mic = FakeMic()
        val tr = FakeTranscriber()
        val engine = PcmSpeechToText(mic = mic, transcriber = tr)
        val l = listen(engine)
        settle()
        mic.add(tone(400, quiet))
        mic.add(tone(700, loud))
        mic.add(tone(1600, quiet))
        l.job.join()
        assertEquals("hello world", (l.events.last() as SttFinal).text)
        assertEquals(1, l.events.filterIsInstance<SttFinal>().size)
        assertTrue(l.events.filterIsInstance<SttLevel>().isNotEmpty())
        assertTrue(mic.cancelled)
        // Speech plus pre-roll and the trailing silence, but not everything.
        assertTrue(tr.received!!.size > 700 * 32)
    }

    @Test
    fun aNaturalPauseDoesNotCutTheSpeakerOff() = runTest {
        val mic = FakeMic()
        val tr = FakeTranscriber().apply { results.addAll(listOf("book a table", "for two")) }
        val engine = PcmSpeechToText(mic = mic, transcriber = tr)
        val l = listen(engine)
        settle()
        mic.add(tone(300, quiet))
        mic.add(tone(600, loud))
        // Long enough to close the phrase, too short to end the turn.
        mic.add(tone(1000, quiet))
        settle()
        assertTrue(l.events.filterIsInstance<SttFinal>().isEmpty())
        assertEquals("book a table", l.events.filterIsInstance<SttPartial>().last().text)
        mic.add(tone(600, loud))
        mic.add(tone(1600, quiet))
        l.job.join()
        assertEquals(2, tr.calls)
        assertEquals("book a table for two", (l.events.last() as SttFinal).text)
        assertEquals(1, l.events.filterIsInstance<SttFinal>().size)
    }

    @Test
    fun aClickOrKnockNeverBecomesATurn() = runTest {
        val mic = FakeMic()
        val tr = FakeTranscriber()
        val engine = PcmSpeechToText(mic = mic, transcriber = tr)
        val l = listen(engine)
        settle()
        mic.add(tone(500, quiet))
        mic.add(tone(100, loud)) // blip
        mic.add(tone(3000, quiet))
        mic.add(tone(120, loud)) // another
        mic.add(tone(3000, quiet))
        settle()
        assertEquals(0, tr.calls)
        assertTrue(l.events.filterIsInstance<SttFinal>().isEmpty())
        assertFalse(mic.cancelled)
        // The microphone is still open, and real speech still works.
        mic.add(tone(700, loud))
        mic.add(tone(1600, quiet))
        l.job.join()
        assertEquals("hello world", (l.events.last() as SttFinal).text)
    }

    @Test
    fun aNoiseTheModelHearsNoWordsInIsNotATurn() = runTest {
        val mic = FakeMic()
        val tr = FakeTranscriber().apply {
            results.addAll(listOf("[BLANK_AUDIO]", "(coughing)", "what time is it"))
        }
        val engine = PcmSpeechToText(mic = mic, transcriber = tr)
        val l = listen(engine)
        settle()
        mic.add(tone(400, loud)) // a cough: loud and long enough to transcribe
        mic.add(tone(2500, quiet))
        settle()
        mic.add(tone(400, loud))
        mic.add(tone(2500, quiet))
        settle()
        assertEquals(2, tr.calls)
        assertTrue(l.events.filterIsInstance<SttFinal>().isEmpty())
        assertTrue(l.events.filterIsInstance<SttPartial>().isEmpty())
        mic.add(tone(800, loud))
        mic.add(tone(1600, quiet))
        l.job.join()
        assertEquals("what time is it", (l.events.last() as SttFinal).text)
    }

    @Test
    fun steadyBackgroundHumDoesNotHoldTheTurnOpen() = runTest {
        val mic = FakeMic()
        val tr = FakeTranscriber().apply { fallback = "[noise]" }
        val engine = PcmSpeechToText(
            mic = mic,
            transcriber = tr,
            turn = TurnConfig(noSpeechTimeout = 5.minutes),
        )
        val l = listen(engine)
        settle()
        val hum = 900.0 // Louder than the fixed threshold.
        repeat(60) { mic.add(tone(1000, hum)) }
        settle()
        assertTrue(l.events.filterIsInstance<SttFinal>().isEmpty())
        tr.fallback = "hello world"
        mic.add(tone(800, loud))
        mic.add(tone(1600, hum))
        l.job.join()
        assertEquals("hello world", (l.events.last() as SttFinal).text)
    }

    @Test
    fun nobodySpeakingYieldsAnEmptyFinalAfterTheTimeout() = runTest {
        val mic = FakeMic()
        val tr = FakeTranscriber()
        val engine = PcmSpeechToText(
            mic = mic,
            transcriber = tr,
            turn = TurnConfig(noSpeechTimeout = 1.seconds),
        )
        val l = listen(engine)
        settle()
        mic.add(tone(1200, quiet))
        l.job.join()
        assertEquals("", (l.events.last() as SttFinal).text)
        assertNull(tr.received)
        assertTrue(mic.cancelled)
    }

    @Test
    fun stopFinalisesEarlyWithWhatWasHeard() = runTest {
        val mic = FakeMic()
        val tr = FakeTranscriber()
        val engine = PcmSpeechToText(mic = mic, transcriber = tr)
        val l = listen(engine)
        settle()
        mic.add(tone(300, quiet))
        mic.add(tone(600, loud))
        settle()
        engine.stop()
        l.job.join()
        assertEquals("hello world", (l.events.last() as SttFinal).text)
    }

    @Test
    fun cancelClosesTheStreamWithoutAFinal() = runTest {
        val mic = FakeMic()
        val engine = PcmSpeechToText(mic = mic, transcriber = FakeTranscriber())
        val l = listen(engine)
        settle()
        engine.cancel()
        l.job.join()
        assertTrue(l.events.filterIsInstance<SttFinal>().isEmpty())
        assertNull(l.error)
        assertTrue(mic.cancelled)
    }

    @Test
    fun aTranscriberFailureIsReportedAsAStreamError() = runTest {
        val mic = FakeMic()
        val tr = FakeTranscriber().apply { failure = IllegalStateException("boom") }
        val engine = PcmSpeechToText(mic = mic, transcriber = tr)
        val l = listen(engine)
        settle()
        mic.add(tone(700, loud))
        mic.add(tone(900, quiet))
        l.job.join()
        assertIs<SpeechEngineException>(l.error)
        assertTrue(mic.cancelled)
    }

    @Test
    fun cleanTranscriptDropsAnnotationsAndWordlessOutput() {
        assertEquals("", cleanTranscript(" [BLANK_AUDIO] "))
        assertEquals("", cleanTranscript("(door closes)"))
        assertEquals("", cleanTranscript("..."))
        assertEquals("Hello there.", cleanTranscript("Hello [laughs]  there."))
        assertEquals("আজ আবহাওয়া কেমন", cleanTranscript("আজ আবহাওয়া কেমন"))
    }

    @Test
    fun aSecondListenEndsTheFirstWithoutAFinal() = runTest {
        val mic = FakeMic()
        val engine = PcmSpeechToText(mic = mic, transcriber = FakeTranscriber())
        val first = listen(engine)
        settle()
        val second = listen(engine)
        settle()
        assertTrue(first.job.isCompleted)
        assertTrue(first.events.filterIsInstance<SttFinal>().isEmpty())
        assertFalse(second.job.isCompleted)
        engine.cancel()
        second.job.join()
    }
}
