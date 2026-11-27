package dev.hermesvoice.voice.engines

import dev.hermesvoice.testing.FakeTts
import dev.hermesvoice.testing.LangTts
import dev.hermesvoice.testing.PrefetchTts
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LanguageRoutingTextToSpeechTest {
    @Test
    fun aSentenceTheChosenVoiceCannotReadGoesToThePhoneVoiceInItsOwnLanguage() = runTest {
        val neural = LangTts(setOf("en"))
        val phone = LangTts(setOf("en", "bn", "hi"))
        val tts = LanguageRoutingTextToSpeech(primary = neural, fallback = phone)
        assertEquals(setOf("en", "bn", "hi"), tts.languages)

        tts.speak("It will rain.", "en-US")
        tts.speak("আজ বৃষ্টি হবে।", "en-US")
        assertEquals(listOf("It will rain."), neural.spoken)
        assertEquals(listOf<String?>("en-US"), neural.locales)
        assertEquals(listOf("আজ বৃষ্টি হবে।"), phone.spoken)
        assertEquals(listOf<String?>("bn"), phone.locales)
    }

    @Test
    fun withOneVoiceTheSentenceLanguageStillWins() = runTest {
        val phone = LangTts(setOf("en", "bn"))
        val tts = LanguageRoutingTextToSpeech(primary = phone, fallback = phone)
        tts.speak("আজ বৃষ্টি হবে।", "en-US")
        tts.speak("Bonjour.", null)
        assertEquals(listOf<String?>("bn", null), phone.locales)
    }

    @Test
    fun aVoiceThatDoesNotSayWhatItReadsGetsEverything() = runTest {
        val plain = FakeTts()
        val tts = LanguageRoutingTextToSpeech(primary = plain, fallback = LangTts(setOf("bn")))
        assertTrue(tts.languages.isEmpty())
        backgroundScope.launch { tts.speak("আজ বৃষ্টি হবে।") }
        runCurrent()
        assertEquals(listOf("আজ বৃষ্টি হবে।"), plain.spoken)
    }

    @Test
    fun prefetchAndStopReachAVoiceThatPrefetchesAndStopsMidSentence() = runTest {
        val voice = PrefetchTts()
        val tts = LanguageRoutingTextToSpeech(primary = voice, fallback = LangTts(setOf("en", "bn")))
        tts.prefetch("Next sentence.")
        tts.stop()
        assertEquals(listOf("Next sentence."), voice.prefetched)
        assertEquals(1, voice.stops)
    }
}
