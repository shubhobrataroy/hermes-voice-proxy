package dev.hermesvoice.voice

import dev.hermesvoice.hermes.HermesException
import dev.hermesvoice.hermes.HermesUnauthorized
import dev.hermesvoice.hermes.HermesUnreachable
import dev.hermesvoice.testing.FakeHermesApi
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class LocalAnswersTest {
    private fun api(error: HermesException? = null) = FakeHermesApi(healthError = error)

    private fun answers(a: FakeHermesApi?) = LocalAnswers(api = { a }, random = Random(1))

    private fun assertMatches(pattern: String, actual: String, reason: String) {
        assertTrue(Regex(pattern).containsMatchIn(actual), "$reason: '$actual' does not match $pattern")
    }

    @Test
    fun hearingChecksAreAnsweredWithoutHermes() = runTest {
        val l = answers(api())
        for (q in listOf(
            "Can you hear me?",
            "am I audible",
            "Is the mic working",
            "testing one two three",
            "Do you hear me, Hermes?",
        )) {
            val a = l.match(q)
            assertNotNull(a, q)
            assertMatches("hear|Loud", a(), q)
        }
    }

    @Test
    fun serverStatusQuestionsCheckHealth() = runTest {
        val online = answers(api()).match("Is Hermes online?")!!()
        assertTrue("online" in online || "up" in online, online)
        assertTrue("can't reach" in answers(api(HermesUnreachable())).match("is the server up")!!())
        assertTrue("isn't set up" in answers(null).match("are you connected")!!())
        assertTrue("key" in answers(api(HermesUnauthorized())).match("is hermes online")!!())
    }

    @Test
    fun bengaliAndHindiQuestionsAreAnsweredInTheSameLanguage() = runTest {
        val l = answers(api())
        for (q in listOf(
            "তোমার কথা কি শোনা যাচ্ছে না",
            "আমার কথা শোনা যাচ্ছে?",
            "আমাকে শুনতে পাচ্ছ?",
            "আওয়াজ আসছে?",
        )) {
            val a = l.match(q)
            assertNotNull(a, q)
            assertTrue("শ" in a(), q)
        }
        for (q in listOf(
            "क्या आप मुझे सुन पा रहे हैं?",
            "मेरी आवाज़ आ रही है?",
        )) {
            val a = l.match(q)
            assertNotNull(a, q)
            assertMatches("सुन|आवाज़", a(), q)
        }
        assertTrue("হার্মিস" in l.match("হার্মিস কি অনলাইন আছে?")!!())
        assertTrue("हर्मीस" in l.match("सर्वर चल रहा है?")!!())
        assertTrue("পারছি না" in answers(api(HermesUnreachable())).match("সার্ভার চালু আছে?")!!())
    }

    @Test
    fun bengaliRequestsThatAreNotQuickQuestionsGoToHermes() {
        val l = answers(api())
        assertNull(l.match("আজকের আবহাওয়া কেমন"))
        assertNull(l.match("একটা গান শোনাও"))
    }

    @Test
    fun realRequestsThatMentionTheWordsGoToHermes() {
        val l = answers(api())
        assertNull(
            l.match(
                "Can you hear the difference between these two " +
                    "songs and tell me which is louder",
            ),
        )
        assertNull(l.match("Write a script that checks whether the server is up"))
        assertNull(l.match("what is the weather"))
        assertNull(l.match(""))
    }
}
