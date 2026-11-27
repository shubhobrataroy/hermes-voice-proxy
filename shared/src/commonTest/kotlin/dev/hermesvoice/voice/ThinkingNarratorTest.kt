package dev.hermesvoice.voice

import dev.hermesvoice.chat.AgentReasoning
import dev.hermesvoice.chat.AgentStatusNote
import dev.hermesvoice.chat.AgentToolFinished
import dev.hermesvoice.chat.AgentToolStarted
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Moves virtual time forward and runs everything that became due, like fakeAsync's elapse. */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun TestScope.elapse(duration: Duration) {
    advanceTimeBy(duration)
    runCurrent()
}

@OptIn(ExperimentalCoroutinesApi::class)
class ThinkingNarratorTest {
    private val lines = mutableListOf<String>()
    private val views = mutableListOf<ThinkingView>()

    private fun TestScope.build() = ThinkingNarrator(
        onLine = { lines.add(it) },
        onView = { views.add(it) },
        scope = backgroundScope,
        random = Random(7),
        timeSource = testScheduler.timeSource,
    )

    @Test
    fun aQuickAnswerHearsNothing() = runTest {
        val n = build()
        n.start()
        elapse(2.seconds)
        n.stop()
        elapse(2.minutes)
        assertTrue(lines.isEmpty())
    }

    @Test
    fun withNoEventsAnOpenerThenVariedHoldingLinesSpacedOut() = runTest {
        val n = build()
        n.start()
        val times = mutableListOf<Int>()
        var said = 0
        var s = 0
        while (s < 120) {
            elapse(1.seconds)
            if (lines.size > said) {
                said = lines.size
                times.add(s + 1)
                // Each line takes a second to say.
                elapse(1.seconds)
                s++
                n.lineFinished()
            }
            s++
        }
        assertEquals(3, times.first()) // after 2.5 s
        assertTrue(lines.size in 4..8, "lines: ${lines.size}")
        // No line twice in a row, and the gaps grow.
        for (i in 1 until lines.size) {
            assertNotEquals(lines[i - 1], lines[i])
        }
        val gaps = (1 until times.size).map { times[it] - times[it - 1] }
        assertTrue(gaps.first() >= 12)
        assertTrue(gaps.last() > gaps.first())
    }

    @Test
    fun noLineIsOfferedWhileOneIsStillBeingSpoken() = runTest {
        val n = build()
        n.start()
        elapse(3.seconds)
        assertEquals(1, lines.size)
        elapse(5.minutes) // never finished
        assertEquals(1, lines.size)
    }

    @Test
    fun aToolStartIsNamedFromTheRealEvent() = runTest {
        val n = build()
        n.start()
        elapse(1.seconds)
        n.onActivity(AgentToolStarted(tool = "terminal", label = "date"))
        assertEquals("Running a command", views.last().headline)
        assertEquals("Running a command: date", views.last().steps.single().text)
        elapse(2.seconds)
        assertEquals(listOf("Running a command."), lines)
    }

    @Test
    fun aBurstOfToolsIsNotReadOutOneByOne() = runTest {
        val n = build()
        n.start()
        elapse(3.seconds)
        assertEquals(1, lines.size) // opener
        n.lineFinished()
        for (t in listOf("web_search", "read_file", "terminal", "web_search")) {
            n.onActivity(AgentToolStarted(tool = t))
            elapse(500.milliseconds)
            n.onActivity(AgentToolFinished(tool = t))
            elapse(500.milliseconds)
        }
        // 4 s in: the 7 s gap has not passed, so nothing more was said.
        assertEquals(1, lines.size)
        elapse(4.seconds)
        // Then only the most recent activity is mentioned.
        assertEquals(2, lines.size)
        assertEquals("Searching the web.", lines.last())
        assertEquals(4, views.last().steps.size)
        assertTrue(views.last().steps.all { it.done })
    }

    @Test
    fun theSameToolAgainDoesNotRepeatItsLine() = runTest {
        val n = build()
        n.start()
        n.onActivity(AgentToolStarted(tool = "terminal"))
        elapse(3.seconds)
        assertEquals(listOf("Running a command."), lines)
        n.lineFinished()
        n.onActivity(AgentToolStarted(tool = "terminal"))
        elapse(8.seconds)
        assertEquals(2, lines.size)
        assertNotEquals("Running a command.", lines.last())
    }

    @Test
    fun stopIsImmediateAndClearsTheScreen() = runTest {
        val n = build()
        n.start()
        n.onActivity(AgentToolStarted(tool = "terminal"))
        n.stop()
        assertTrue(views.last().isEmpty)
        elapse(1.minutes)
        assertTrue(lines.isEmpty())
        n.onActivity(AgentToolStarted(tool = "x"))
        assertTrue(views.last().isEmpty)
    }

    @Test
    fun speakFalseUpdatesTheScreenButSaysNothing() = runTest {
        val n = build()
        n.start(speak = false)
        n.onActivity(AgentToolStarted(tool = "web_search", label = "x"))
        elapse(1.minutes)
        assertTrue(lines.isEmpty())
        assertEquals("Searching the web", views.last().headline)
    }

    @Test
    fun reasoningAndStatusNotesReachTheScreenOnly() = runTest {
        val n = build()
        n.start()
        n.onActivity(AgentReasoning("The user wants the date. "))
        n.onActivity(AgentReasoning("I should run a command."))
        assertTrue(views.last().reasoning.contains("I should run a command."))
        n.onActivity(AgentStatusNote("Waiting for the provider"))
        assertEquals("Waiting for the provider", views.last().headline)
    }

    @Test
    fun describeToolGivesSpeakableNames() {
        assertEquals("Running a command", describeTool("terminal"))
        assertEquals("Searching the web", describeTool("web_search"))
        assertEquals("Reading a web page", describeTool("browser_navigate"))
        assertEquals("Reading a file", describeTool("read_file"))
        assertEquals("Handing part of it to a helper", describeTool("delegate_task"))
        assertEquals("Using home assistant", describeTool("home_assistant"))
    }
}
