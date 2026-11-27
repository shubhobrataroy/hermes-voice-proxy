package dev.hermesvoice.voice

import dev.hermesvoice.hermes.HermesApi
import dev.hermesvoice.hermes.HermesUnauthorized
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/*
 * Questions that test the waters ("can you hear me?", "is Hermes online?")
 * are answered on the phone, without a round trip to the agent.
 *
 * [LocalAnswers.match] is synchronous and cheap, so an ordinary utterance
 * costs nothing; a match returns the work of producing the spoken answer.
 */

/** Produces the sentence to speak. */
typealias LocalAnswer = suspend () -> String

/** Returns the local answer for an utterance, or null to send it to Hermes. */
typealias LocalAnswerFor = (String) -> LocalAnswer?

class LocalAnswers(
    private val api: () -> HermesApi?,
    val healthTimeout: Duration = 4.seconds,
    private val random: Random = Random.Default,
) {
    /**
     * The local answer for [text], or null when it is not one of the quick
     * questions. The answer is in the language of the question.
     */
    fun match(text: String): LocalAnswer? {
        val t = normalise(text)
        if (t.isEmpty() || t.split(' ').size > MAX_WORDS) return null
        val lang = langOf(t)
        if (hermesOnline.getValue(lang).containsMatchIn(t)) return { hermesStatus(lang) }
        if (hearing.getValue(lang).containsMatchIn(t)) return { hearYou(lang) }
        return null
    }

    private fun pick(options: List<String>): String = options[random.nextInt(options.size)]

    /**
     * The question was heard and transcribed, so the microphone works; and
     * if the user hears this answer, the speaker works too.
     */
    private fun hearYou(lang: Lang): String = pick(
        when (lang) {
            Lang.en -> listOf(
                "Yes, I can hear you loud and clear.",
                "I hear you just fine. Go ahead.",
                "Loud and clear! What can I do for you?",
            )
            Lang.bn -> listOf(
                "হ্যাঁ, আমি তোমার কথা একদম পরিষ্কার শুনতে পাচ্ছি।",
                "হ্যাঁ, সব ঠিকঠাক শোনা যাচ্ছে। বলো, কী করতে পারি?",
            )
            Lang.hi -> listOf(
                "हाँ, मैं आपको बिल्कुल साफ़ सुन पा रहा हूँ।",
                "हाँ, आवाज़ एकदम ठीक आ रही है। बताइए, क्या करूँ?",
            )
        },
    )

    private suspend fun hermesStatus(lang: Lang): String {
        val api = api() ?: return say(lang, Status.notSetUp)
        return try {
            withTimeout(healthTimeout) { api.health() }
            say(lang, Status.online)
        } catch (e: HermesUnauthorized) {
            say(lang, Status.badKey)
        } catch (e: TimeoutCancellationException) {
            say(lang, Status.unreachable)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            say(lang, Status.unreachable)
        }
    }

    private fun say(lang: Lang, status: Status): String = when (lang) {
        Lang.en -> when (status) {
            Status.online -> pick(
                listOf(
                    "Yes, Hermes is online and ready.",
                    "Good news, Hermes is up and responding.",
                ),
            )
            Status.notSetUp ->
                "Hmm, Hermes isn't set up yet. Add the server on the Connect screen " +
                    "and I can reach it."
            Status.badKey ->
                "Hermes is there, but it rejected the key. Check it on the Connect " +
                    "screen."
            Status.unreachable ->
                "I can't reach Hermes right now. Check that the server is running " +
                    "and that your network is up."
        }
        Lang.bn -> when (status) {
            Status.online -> pick(
                listOf(
                    "হ্যাঁ, হার্মিস অনলাইনে আছে, সব ঠিকঠাক।",
                    "ভালো খবর, হার্মিস চালু আছে আর সাড়া দিচ্ছে।",
                ),
            )
            Status.notSetUp ->
                "হুম, হার্মিস এখনও সেট আপ করা হয়নি। কানেক্ট স্ক্রিনে সার্ভারটা যোগ করো।"
            Status.badKey -> "হার্মিস চালু আছে, কিন্তু কী-টা মেনে নিচ্ছে না। কানেক্ট স্ক্রিনে একবার দেখে নাও।"
            Status.unreachable -> "দুঃখিত, এই মুহূর্তে হার্মিসের সাথে যোগাযোগ করতে পারছি না। সার্ভার আর নেটওয়ার্কটা একবার দেখে নাও।"
        }
        Lang.hi -> when (status) {
            Status.online -> pick(
                listOf(
                    "हाँ, हर्मीस ऑनलाइन है और तैयार है।",
                    "अच्छी ख़बर, हर्मीस चालू है और जवाब दे रहा है।",
                ),
            )
            Status.notSetUp ->
                "हम्म, हर्मीस अभी सेट अप नहीं है। कनेक्ट स्क्रीन पर सर्वर जोड़िए।"
            Status.badKey -> "हर्मीस चालू है, पर उसने की को स्वीकार नहीं किया। कनेक्ट स्क्रीन पर देख लीजिए।"
            Status.unreachable -> "माफ़ कीजिए, अभी हर्मीस से संपर्क नहीं हो पा रहा। सर्वर और नेटवर्क एक बार देख लीजिए।"
        }
    }

    private enum class Lang { en, bn, hi }

    private enum class Status { online, notSetUp, badKey, unreachable }

    private companion object {
        /** Longer requests are real requests that merely mention these words. */
        const val MAX_WORDS = 9

        /**
         * Recognisers write য় or ज़ either as one character or as a letter plus
         * a nukta; patterns and text are both brought to the two-character form.
         */
        fun decompose(text: String): String = text
            .replace("ড়", "ড়")
            .replace("ঢ়", "ঢ়")
            .replace("য়", "য়")
            .replace("क़", "क़")
            .replace("ख़", "ख़")
            .replace("ग़", "ग़")
            .replace("ज़", "ज़")
            .replace("ड़", "ड़")
            .replace("ढ़", "ढ़")
            .replace("फ़", "फ़")

        fun re(pattern: String): Regex = Regex(decompose(pattern))

        // The English `\b` is spelled as an explicit ASCII word boundary, so it
        // behaves the same on every platform. The Bengali and Hindi patterns
        // match on whole phrases instead.
        private const val B = """(?:(?<![A-Za-z0-9_])(?=[A-Za-z0-9_])|(?<=[A-Za-z0-9_])(?![A-Za-z0-9_]))"""

        val hearing: Map<Lang, Regex> = mapOf(
            Lang.en to Regex(
                B + """(can|could|do|did) you (even )?hear (me|us)""" + B +
                    "|" + B + """am i (audible|clear|loud enough|coming through|being heard)""" + B +
                    "|" + B + """is (this|my|the) (mic|microphone|audio|sound) (on|working|ok|okay)""" + B +
                    "|" + B + """(mic|microphone|audio|sound) check""" + B +
                    "|" + B + """can you hear""" + B +
                    """|^(testing|test)( (one|1))?( (two|2))?( (three|3))?$""",
            ),
            // "আমার কথা শোনা যাচ্ছে?", "শুনতে পাচ্ছ?", "আওয়াজ আসছে?", "মাইক চলছে?"
            Lang.bn to re(
                """শুনতে পা(চ্ছ|চ্ছো|চ্ছেন|চ্ছিস|চ্ছে)""" +
                    """|শোনা যা(চ্ছে|য়)""" +
                    """|(আওয়াজ|গলা|শব্দ) (কি )?(আসছে|যাচ্ছে|পৌঁছাচ্ছে)""" +
                    """|মাইক (কি )?(কাজ করছে|চলছে|ঠিক আছে)""" +
                    """|^(টেস্টিং|টেস্ট|হ্যালো)( (টেস্টিং|ওয়ান|টু|থ্রি|এক|দুই|তিন))*$""",
            ),
            // "क्या आप मुझे सुन पा रहे हैं?", "मेरी आवाज़ आ रही है?"
            Lang.hi to re(
                """सुन (पा )?(रहे|रही|रहा)""" +
                    """|सुनाई (दे|पड़) (रहा|रही|रहे)""" +
                    """|आवा(ज़|ज) (आ|जा|पहुँच|पहुंच) (रही|रहा)""" +
                    """|माइक (काम कर रहा|चल रहा|ठीक)""" +
                    """|^(टेस्टिंग|टेस्ट|हैलो)( (टेस्टिंग|वन|टू|थ्री|एक|दो|तीन))*$""",
            ),
        )

        val hermesOnline: Map<Lang, Regex> = mapOf(
            Lang.en to Regex(
                B + """(is|are) (hermes|the hermes server|the server|the agent|you) """ +
                    """(still )?(online|up|running|connected|reachable|available|alive|working)""" + B +
                    "|" + B + """(hermes|server) (status|online|up|reachable)""" + B +
                    "|" + B + """(are you|is hermes|is anyone) there""" + B +
                    "|" + B + """can you reach (hermes|the server)""" + B,
            ),
            // "হার্মিস অনলাইন আছে?", "সার্ভার চালু?", "হার্মিসের সাথে কানেক্টেড?"
            Lang.bn to re(
                """(হার্মিস|হারমিস|হার্মেস|হারমেস|সার্ভার)\S* (কি )?""" +
                    """(অনলাইন|চালু|চলছে|কাজ করছে|আছে|কানেক্টেড|সংযুক্ত)""" +
                    """|(অনলাইন|কানেক্টেড|সংযুক্ত) (আছ|আছো|আছেন|আছে)""" +
                    """|(হার্মিস|হারমিস|হার্মেস|সার্ভার)\S* (সাথে|সঙ্গে) (কানেক্ট|যোগাযোগ|সংযোগ)""",
            ),
            // "हर्मीस ऑनलाइन है?", "सर्वर चल रहा है?"
            Lang.hi to re(
                """(हर्मीस|हर्मिस|हर्मेस|सर्वर) (क्या )?""" +
                    """(ऑनलाइन|चालू|चल रहा|काम कर रहा|कनेक्टेड|उपलब्ध)""" +
                    """|(ऑनलाइन|कनेक्टेड) (हो|हैं|है)""" +
                    """|(हर्मीस|हर्मिस|हर्मेस|सर्वर) से (कनेक्ट|जुड़)""",
            ),
        )

        val bengaliBlock = Regex("[ঀ-৿]")
        val devanagariBlock = Regex("[ऀ-ॿ]")
        val nonWord = Regex("""[^\p{L}\p{M}\p{N}' ]""")
        val spaces = Regex("""[\s   -     　﻿]+""")

        fun langOf(text: String): Lang = when {
            bengaliBlock.containsMatchIn(text) -> Lang.bn
            devanagariBlock.containsMatchIn(text) -> Lang.hi
            else -> Lang.en
        }

        // Keeps marks (\p{M}): Bengali and Hindi vowel signs are marks, and
        // dropping them breaks every word.
        fun normalise(text: String): String = decompose(text)
            .lowercase()
            .replace(nonWord, " ")
            .replace(spaces, " ")
            .trim()
    }
}
