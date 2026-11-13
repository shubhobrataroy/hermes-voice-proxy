package dev.hermesvoice.voice.audio

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Ported one-to-one from the Transcription SDK's AudioTest.kt, so the segmenter
// is held to the same behaviour as the original.
class PhraseSegmenterTest {
    private fun tone(amplitude: Int) = ShortArray(320) { i -> (if (i % 2 == 0) amplitude else -amplitude).toShort() }

    private val speech = tone(4000)
    private val silence = ShortArray(320)

    @Test
    fun silenceProducesNoPhrase() {
        val s = PhraseSegmenter()
        repeat(1000) { assertNull(s.accept(silence)) }
        assertNull(s.flush())
    }

    @Test
    fun endsAfter700MsOfSilenceKeeping200MsOfPreroll() {
        val s = PhraseSegmenter()
        repeat(10) { assertNull(s.accept(silence)) }
        repeat(20) { assertNull(s.accept(speech)) }
        repeat(34) { assertNull(s.accept(silence)) }
        assertEquals((10 + 20 + 35) * 320, s.accept(silence)!!.size)
        assertNull(s.flush())
    }

    @Test
    fun aShortPauseKeepsOnePhrase() {
        val s = PhraseSegmenter()
        repeat(10) { s.accept(speech) }
        repeat(20) { assertNull(s.accept(silence)) }
        repeat(10) { assertNull(s.accept(speech)) }
        assertEquals(40 * 320, s.flush()!!.size)
    }

    @Test
    fun continuousSpeechSplitsWithoutLosingSamples() {
        val s = PhraseSegmenter()
        val out = mutableListOf<Int>()
        repeat(850) {
            val p = s.accept(speech)
            if (p != null) out.add(p.size)
        }
        val last = s.flush()
        if (last != null) out.add(last.size)
        assertEquals(listOf(128000, 128000, 16000), out)
    }

    @Test
    fun flushEmitsTheFinalSpeechOnlyOnce() {
        val s = PhraseSegmenter()
        repeat(10) { s.accept(speech) }
        assertEquals(3200, s.flush()!!.size)
        assertNull(s.flush())
    }

    @Test
    fun speakingTracksTheOpenPhraseAndResumesOnTheNextVoice() {
        val s = PhraseSegmenter()
        repeat(10) { s.accept(silence) }
        assertFalse(s.speaking)
        repeat(10) { s.accept(speech) }
        assertTrue(s.speaking)
        var phrases = 0
        repeat(35) { if (s.accept(silence) != null) phrases++ }
        assertEquals(1, phrases)
        assertFalse(s.speaking)
        repeat(500) { assertNull(s.accept(silence)) }
        repeat(10) { s.accept(speech) }
        assertTrue(s.speaking)
        assertNotNull(s.flush())
    }

    @Test
    fun steadyBackgroundNoiseStopsCountingAsSpeech() {
        val noise = tone(600) // Above the fixed threshold.
        val s = PhraseSegmenter()
        repeat(2500) { s.accept(noise) } // 50 s of hum adapts the noise floor.
        s.flush()
        repeat(500) { assertNull(s.accept(noise)) }
        assertFalse(s.speaking)
        repeat(20) { s.accept(speech) }
        assertTrue(s.speaking)
        var phrase: ShortArray? = null
        repeat(35) { phrase = s.accept(noise) ?: phrase }
        assertNotNull(phrase)
    }

    @Test
    fun aClickShorterThanTheMinimumSpeechIsDropped() {
        val s = PhraseSegmenter(minSpeechSamples = 16000 * 200 / 1000)
        repeat(5) { s.accept(speech) } // 100 ms blip.
        var phrase: ShortArray? = null
        repeat(40) { phrase = s.accept(silence) ?: phrase }
        assertNull(phrase)
        assertFalse(s.speaking)
    }

    @Test
    fun wavContainsLittleEndianPcmAndCorrectLengths() {
        val result = wav(shortArrayOf(32767, -32768))
        assertEquals(48, result.size)
        assertEquals("RIFF", result.copyOfRange(0, 4).decodeToString())
        assertEquals("WAVE", result.copyOfRange(8, 12).decodeToString())
        assertContentEquals(byteArrayOf(4, 0, 0, 0), result.copyOfRange(40, 44))
        assertContentEquals(
            intArrayOf(255, 127, 0, 128).map { it.toByte() }.toByteArray(),
            result.copyOfRange(44, 48),
        )
    }

    @Test
    fun framerReChunksOddSizedByteChunksInto20MsFrames() {
        val framer = PcmFramer()
        val bytes = ByteArray(320 * 2 * 3 + 6)
        val frames = framer.add(bytes.copyOfRange(0, 101)) +
            framer.add(bytes.copyOfRange(101, 1500)) +
            framer.add(bytes.copyOfRange(1500, bytes.size))
        assertEquals(3, frames.size)
        assertTrue(frames.all { it.size == 320 })
    }
}
