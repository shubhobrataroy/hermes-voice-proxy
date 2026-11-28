package dev.hermesvoice.onboarding

import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnboardingControllerTest {
    private fun open(settings: MapSettings = MapSettings(), hasServer: Boolean = false) =
        OnboardingController.open(OnboardingStore(settings), hasServer)

    @Test
    fun aNewInstallStartsOnWelcome() {
        val c = open()
        assertEquals(OnboardingStep.welcome, c.state.value.step)
        assertFalse(c.state.value.completed)
    }

    @Test
    fun nextWalksTheStepsInOrderAndStopsAtReady() {
        val c = open()
        val seen = mutableListOf(c.state.value.step)
        repeat(OnboardingStep.count + 2) {
            c.next()
            seen += c.state.value.step
        }
        assertEquals(
            listOf("welcome", "how", "permissions", "server", "voice", "ready", "ready", "ready", "ready"),
            seen.map { it.name },
        )
        // Reaching Ready is not finishing: that is complete().
        assertFalse(c.state.value.completed)
    }

    @Test
    fun backGoesOneStepAndKeepsTheFurthestReached() {
        val c = open()
        c.goTo(OnboardingStep.server)
        c.back()
        assertEquals(OnboardingStep.permissions, c.state.value.step)
        assertEquals(OnboardingStep.server, c.state.value.furthest)
        c.goTo(OnboardingStep.welcome)
        c.back()
        assertEquals(OnboardingStep.welcome, c.state.value.step)
    }

    @Test
    fun skipFromAnyStepGoesToReadyAndCompletes() {
        for (from in OnboardingStep.entries) {
            val settings = MapSettings()
            val c = open(settings)
            c.goTo(from)
            c.skip()
            assertEquals(OnboardingStep.ready, c.state.value.step, "from $from")
            assertTrue(c.state.value.completed, "from $from")
            assertTrue(c.state.value.skipped, "from $from")
            // Saved: the next launch does not show onboarding.
            assertTrue(open(settings).state.value.completed, "from $from")
        }
    }

    @Test
    fun aKilledAppResumesAtTheFurthestStepReached() {
        val settings = MapSettings()
        val first = open(settings)
        first.next()
        first.next()
        first.next() // server
        first.back() // looking at permissions again when the process dies
        val second = open(settings)
        assertEquals(OnboardingStep.server, second.state.value.step)
        assertEquals(OnboardingStep.server, second.state.value.furthest)
        assertFalse(second.state.value.completed)
    }

    @Test
    fun completeIsRemembered() {
        val settings = MapSettings()
        open(settings).apply {
            goTo(OnboardingStep.ready)
            complete()
        }
        assertTrue(open(settings).state.value.completed)
    }

    @Test
    fun anExistingUserWithAServerSkipsOnboarding() {
        val settings = MapSettings()
        val c = open(settings, hasServer = true)
        assertTrue(c.state.value.completed)
        // Written down, so it holds even if the server is removed later.
        assertTrue(open(settings, hasServer = false).state.value.completed)
    }

    @Test
    fun aSavedRecordWinsOverTheMigration() {
        val settings = MapSettings()
        open(settings).goTo(OnboardingStep.voice)
        // A server was added part-way (Connect from Welcome); onboarding still finishes.
        val c = open(settings, hasServer = true)
        assertFalse(c.state.value.completed)
        assertEquals(OnboardingStep.voice, c.state.value.step)
    }

    @Test
    fun replayStartsAgainFromWelcome() {
        val settings = MapSettings()
        val c = open(settings, hasServer = true)
        c.replay()
        assertEquals(OnboardingStep.welcome, c.state.value.step)
        assertFalse(c.state.value.completed)
        assertFalse(open(settings).state.value.completed)
    }

    @Test
    fun aDamagedRecordIsIgnored() {
        val settings = MapSettings()
        settings.putString(OnboardingStore.STORAGE_KEY, "{not json")
        assertNull(OnboardingStore(settings).load())
        settings.putString(OnboardingStore.STORAGE_KEY, """{"completed":"yes","furthest":"nowhere"}""")
        assertEquals(OnboardingRecord(), OnboardingStore(settings).load())
    }

    @Test
    fun stepNumbersAreOneBased() {
        assertEquals(1, OnboardingStep.welcome.number)
        assertEquals(6, OnboardingStep.ready.number)
        assertEquals(6, OnboardingStep.count)
    }
}
