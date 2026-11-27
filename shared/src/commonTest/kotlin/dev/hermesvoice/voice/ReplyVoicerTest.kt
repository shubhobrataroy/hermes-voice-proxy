package dev.hermesvoice.voice

import dev.hermesvoice.chat.AgentToolStarted
import dev.hermesvoice.testing.FakeCompanionModel
import dev.hermesvoice.voice.companion.CompanionException
import dev.hermesvoice.voice.companion.CompanionModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val BANGLA = "আজ ঢাকায় বৃষ্টি হবে। তাপমাত্রা তিরিশ ডিগ্রি।"

private fun voicer(
    model: CompanionModel? = null,
    languages: Set<String> = setOf("en"),
    preferred: String? = null,
    tokenGap: Duration = 20.seconds,
) = ReplyVoicer(
    companion = { model },
    profile = { VoiceProfile(languages = languages, preferred = preferred) },
    tokenGap = tokenGap,
)

private fun assertContains(haystack: String?, needle: String) {
    assertTrue(
        haystack != null && haystack.contains(needle),
        "expected <$haystack> to contain <$needle>",
    )
}

class DetectLanguageTest {
    @Test
    fun tellsScriptsApart() {
        assertEquals("bn", detectLanguage(BANGLA)?.code)
        assertEquals("en", detectLanguage("It will rain today.")?.code)
        assertEquals("ja", detectLanguage("今日は雨が降ります。")?.code)
        assertEquals("zh", detectLanguage("今天会下雨。")?.code)
        assertEquals("ru", detectLanguage("Сегодня будет дождь.")?.code)
    }

    @Test
    fun aQuotedForeignWordDoesNotChangeTheLanguage() {
        assertEquals("en", detectLanguage("The Bangla word for water is পানি.")?.code)
    }

    @Test
    fun aFewLatinWordsInsideBanglaStayBangla() {
        assertEquals("bn", detectLanguage("আমার Wi-Fi রাউটার কাজ করছে না।")?.code)
    }

    @Test
    fun latinTextTakesTheFallbackLanguage() {
        assertEquals("fr", detectLanguage("Il pleut.", latinFallback = "fr")?.code)
    }

    @Test
    fun numbersAndPunctuationHaveNoLanguage() {
        assertNull(detectLanguage("42, 17.5!"))
    }
}

class VoiceCanReadTest {
    @Test
    fun anEnglishVoiceReadsLatinScriptsAndNothingElse() {
        assertTrue(voiceCanRead(spokenLanguage("en"), setOf("en")))
        assertTrue(voiceCanRead(spokenLanguage("fr"), setOf("en")))
        assertFalse(voiceCanRead(spokenLanguage("bn"), setOf("en")))
        assertFalse(voiceCanRead(spokenLanguage("ja"), setOf("en")))
    }

    @Test
    fun anUnknownVoiceIsAssumedToReadAnything() {
        assertTrue(voiceCanRead(spokenLanguage("bn"), emptySet()))
    }

    @Test
    fun languagesSharingAScriptCoverEachOther() {
        assertTrue(voiceCanRead(spokenLanguage("ur"), setOf("ar")))
        assertFalse(voiceCanRead(spokenLanguage("en"), setOf("bn")))
    }
}

class SpokenScriptBuilderTest {
    @Test
    fun aCodeBlockSplitAcrossDeltasBecomesOneMention() {
        val b = SpokenScriptBuilder()
        val out = b.add("Run this:\n``") +
            b.add("`bash\nrm -rf build && make all.\necho done.\n`") +
            b.add("``\nThen restart. And again:\n```\nmake\n```\nDone.") +
            b.flush()
        assertEquals(
            listOf(
                "Run this:",
                "There is a code sample on the screen.",
                "Then restart.",
                "And again:",
                "Done.",
            ),
            out,
        )
    }

    @Test
    fun aTableBecomesOneMention() {
        val b = SpokenScriptBuilder()
        val out = b.add("Here are the totals.\n| a | b |\n|---|---|\n| 1 | 2 |\n") +
            b.add("That is all.") +
            b.flush()
        assertEquals(
            listOf(
                "Here are the totals.",
                "There is a table on the screen.",
                "That is all.",
            ),
            out,
        )
    }

    @Test
    fun inlineCodeKeepsItsWords() {
        val b = SpokenScriptBuilder()
        assertEquals(
            listOf("Use flutter test here."),
            b.add("Use `flutter test` here.") + b.flush(),
        )
    }

    @Test
    fun sentencesTheVoiceCannotReadAreHeldBackAndReported() {
        val b = SpokenScriptBuilder(voiceLanguages = { setOf("en") })
        val out = b.add("Here is the forecast. $BANGLA") + b.flush()
        assertEquals(listOf("Here is the forecast."), out)
        assertEquals("bn", b.unread?.code)
        assertContains(b.notice(), "Part of the reply is in Bangla")
    }

    @Test
    fun nothingIsReportedWhenEverythingWasRead() {
        val b = SpokenScriptBuilder(voiceLanguages = { setOf("en") })
        b.add("All good.")
        b.flush()
        assertNull(b.notice())
    }
}

class ReplyVoicerScriptTest {
    @Test
    fun withoutAModelTheReplyIsReadAsWritten() = runTest {
        val v = voicer()
        assertFalse(v.rewrites)
        assertEquals(
            listOf("Hello.", "All set."),
            v.script(userText = "hi", reply = "Hello. **All** set.").toList(),
        )
    }

    @Test
    fun withoutAModelAnUnreadableReplyIsReportedNotRead() = runTest {
        val out = voicer().script(userText = "weather", reply = BANGLA).toList()
        assertEquals(1, out.size)
        assertContains(out.single(), "The reply is in Bangla")
        assertContains(out.single(), "on the screen")
    }

    @Test
    fun aShortPlainReplyAlsoGoesThroughTheModelForTone() = runTest {
        val model = FakeCompanionModel { listOf("Sure, ", "it's ten past four.").asFlow() }
        val logs = mutableListOf<String>()
        val out = ReplyVoicer(companion = { model }, log = { logs.add(it) })
            .script(userText = "time?", reply = "It is ten past four.").toList()
        assertEquals(listOf("Sure, it's ten past four."), out)
        assertEquals(1, model.requests.size)
        assertContains(model.requests.single().system, "warm, caring friend")
        assertContains(logs.single(), "rewrite completed")
        assertTrue(logs.none { "ten past four" in it })
    }

    @Test
    fun aReplyWrittenForTheScreenIsRewrittenByTheModel() = runTest {
        val model = FakeCompanionModel {
            listOf(
                "The build ",
                "failed in the login test. ",
                "The fix is on the screen.",
            ).asFlow()
        }
        val out = voicer(model = model)
            .script(
                userText = "why did the build fail?",
                reply = "## Result\n- `login_test.dart` failed\n\n```dart\nfix();\n```",
            )
            .toList()
        assertEquals(
            listOf("The build failed in the login test.", "The fix is on the screen."),
            out,
        )
        val request = model.requests.single()
        assertContains(request.system, "Write the script in English.")
        assertContains(request.system, "warm, caring friend")
        assertContains(request.prompt, "why did the build fail?")
        assertContains(request.prompt, "login_test.dart")
    }

    @Test
    fun anUnreadableReplyIsTranslatedIntoALanguageTheVoiceSpeaks() = runTest {
        val model = FakeCompanionModel { flowOf("It will rain in Dhaka today, around thirty.") }
        val out = voicer(model = model)
            .script(userText = "আজ আবহাওয়া কেমন?", reply = BANGLA)
            .toList()
        assertEquals(listOf("It will rain in Dhaka today, around thirty."), out)
        val system = model.requests.single().system!!
        assertContains(system, "in English only")
        assertContains(system, "translate")
    }

    @Test
    fun theSpokenLanguageIsTheTargetWhenTheVoiceReadsIt() = runTest {
        val model = FakeCompanionModel { flowOf("Il pleut à Dhaka.") }
        voicer(model = model, languages = setOf("fr", "en"), preferred = "fr-FR")
            .script(userText = "météo", reply = BANGLA)
            .toList()
        assertContains(model.requests.single().system, "in French only")
    }

    @Test
    fun aScriptTheVoiceCannotReadIsDroppedForTheNotice() = runTest {
        // The model ignored the instruction and answered in Bangla again.
        val model = FakeCompanionModel { flowOf(BANGLA) }
        val out = voicer(model = model).script(userText = "weather", reply = BANGLA).toList()
        assertContains(out.single(), "The reply is in Bangla")
    }

    @Test
    fun aFailingModelFallsBackToTheReplyAsWritten() = runTest {
        val model = FakeCompanionModel { flow { throw CompanionException("out of memory") } }
        val out = voicer(model = model)
            .script(userText = "list", reply = "- One.\n- Two.")
            .toList()
        assertEquals(listOf("One.", "Two."), out)
    }

    @Test
    fun aModelThatCannotLoadFallsBackToo() = runTest {
        val model = FakeCompanionModel().also { it.ready = false }
        val out = voicer(model = model)
            .script(userText = "list", reply = "- One.\n- Two.")
            .toList()
        assertEquals(listOf("One.", "Two."), out)
        assertTrue(model.requests.isEmpty())
    }

    @Test
    fun aModelThatGoesQuietIsAbandoned() = runTest {
        val model = FakeCompanionModel { flow { awaitCancellation() } }
        val out = mutableListOf<String>()
        var done = false
        backgroundScope.launch {
            voicer(model = model, tokenGap = 5.seconds)
                .script(userText = "list", reply = "- One.\n- Two.")
                .collect { out.add(it) }
            done = true
        }
        elapse(4.seconds)
        assertTrue(out.isEmpty())
        elapse(2.seconds)
        assertEquals(listOf("One.", "Two."), out)
        assertTrue(done)
        assertEquals(1, model.cancels)
    }

    @Test
    fun aVeryLongReplyIsShortenedBeforeTheModelSeesIt() = runTest {
        val model = FakeCompanionModel { flowOf("Short version.") }
        val long = List(4000) { "word" }.joinToString(" ")
        ReplyVoicer(companion = { model }, maxReplyChars = 1000)
            .script(userText = "q", reply = "START $long END")
            .toList()
        val prompt = model.requests.single().prompt
        assertTrue(prompt.length < 2000)
        assertContains(prompt, "START")
        assertContains(prompt, "END")
    }
}

class ReplyVoicerProgressLineTest {
    private val context = ProgressContext(
        userText = "Is the site up?",
        steps = listOf("Running a command: curl example.com"),
        elapsed = 9.seconds,
        previousLine = "One moment.",
    )

    @Test
    fun returnsOneTidySentenceFromTheModel() = runTest {
        val model = FakeCompanionModel {
            listOf("\"I am checking ", "the site now\"\nextra").asFlow()
        }
        assertEquals("I am checking the site now.", voicer(model = model).progressLine(context))
        val request = model.requests.single()
        assertContains(request.prompt, "Is the site up?")
        assertContains(request.prompt, "curl example.com")
        assertContains(request.prompt, "One moment.")
    }

    @Test
    fun isNullWithoutAModelOrWithoutAnythingToReport() = runTest {
        assertNull(voicer().progressLine(context))
        val model = FakeCompanionModel { flowOf("Working.") }
        assertNull(voicer(model = model).progressLine(ProgressContext(userText = "hi")))
        assertTrue(model.requests.isEmpty())
    }

    @Test
    fun aLineTheVoiceCannotReadIsDropped() = runTest {
        val model = FakeCompanionModel { flowOf("আমি দেখছি।") }
        assertNull(voicer(model = model).progressLine(context))
    }

    @Test
    fun aSlowModelIsCancelled() = runTest {
        val model = FakeCompanionModel { flow { awaitCancellation() } }
        var line: String? = "unset"
        backgroundScope.launch { line = voicer(model = model).progressLine(context) }
        elapse(7.seconds)
        assertNull(line)
        assertEquals(1, model.cancels)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ThinkingNarratorWithComposerTest {
    private val lines = mutableListOf<String>()

    private fun TestScope.build(compose: LineComposer) = ThinkingNarrator(
        onLine = { lines.add(it) },
        onView = {},
        scope = backgroundScope,
        random = Random(3),
        compose = compose,
        timeSource = testScheduler.timeSource,
    )

    @Test
    fun theFirstLineIsStockLaterOnesAreComposed() = runTest {
        val asked = mutableListOf<NarrationSnapshot>()
        val n = build { s ->
            asked.add(s)
            "I am reading the server logs."
        }
        n.start()
        elapse(3.seconds)
        assertEquals(1, lines.size)
        assertTrue(asked.isEmpty())
        n.lineFinished()

        n.onActivity(AgentToolStarted(tool = "terminal", label = "tail"))
        elapse(8.seconds)
        assertEquals("I am reading the server logs.", lines.last())
        assertEquals(listOf("Running a command: tail"), asked.single().steps)
        assertEquals(lines.first(), asked.single().previousLine)
        n.stop()
    }

    @Test
    fun aSlowComposerGivesWayToTheStockLine() = runTest {
        val n = build { CompletableDeferred<String?>().await() }
        n.start()
        elapse(3.seconds)
        n.lineFinished()
        n.onActivity(AgentToolStarted(tool = "web_search"))
        elapse(8.seconds)
        assertEquals(1, lines.size)
        elapse(6.seconds)
        assertEquals("Searching the web.", lines.last())
        n.stop()
    }

    @Test
    fun aComposedLineForATurnThatEndedIsDropped() = runTest {
        val pending = CompletableDeferred<String?>()
        val n = build { pending.await() }
        n.start()
        elapse(3.seconds)
        n.lineFinished()
        n.onActivity(AgentToolStarted(tool = "web_search"))
        elapse(8.seconds)
        n.stop()
        pending.complete("Too late.")
        elapse(Duration.ZERO)
        assertEquals(1, lines.size)
    }
}
