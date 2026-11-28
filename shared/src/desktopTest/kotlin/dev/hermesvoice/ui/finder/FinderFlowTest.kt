package dev.hermesvoice.ui.finder

import androidx.compose.ui.test.onAllNodesWithTag
import kotlin.test.assertTrue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.models.defaultModelCatalog
import dev.hermesvoice.models.finder.DeviceProfile
import dev.hermesvoice.nav.AppNav
import dev.hermesvoice.nav.LocalAppNavigator
import dev.hermesvoice.settings.AppSettings
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.settings.VoiceRoutePreference
import dev.hermesvoice.testing.FakeModelManager
import dev.hermesvoice.testing.MemorySettingsStore
import dev.hermesvoice.ui.models.ModelsScreen
import dev.hermesvoice.ui.theme.AppTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private class Flow(val manager: FakeModelManager, val settings: SettingsController)

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.showFinder(
    statuses: Map<String, ModelStatus> = emptyMap(),
    device: DeviceProfile = DeviceProfile("OnePlus CPH2447", 15_300_000_000L, "SM8550", "GPU + NPU"),
): Flow {
    val manager = FakeModelManager(defaultModelCatalog, statuses)
    val settings = SettingsController(AppSettings(serverUrl = "http://h"), MemorySettingsStore())
    val session = FinderSession()
    val scope = CoroutineScope(Dispatchers.Main)
    val deps = FinderDeps(
        manager = manager,
        settings = settings,
        device = device,
        freeSpace = { 90_000_000_000L },
        runsModels = true,
        recogniserTest = { _, _ -> },
        launch = { work -> scope.launch { work() } },
    )
    setContent {
        AppTheme {
            Box(Modifier.size(390.dp, 844.dp)) {
                AppNav(
                    startConnected = true,
                    connect = { _, _ -> },
                    voice = { Text("voice page") },
                    chat = { Text("chat page") },
                    models = {
                        val nav = LocalAppNavigator.current
                        Column {
                            Text("models page")
                            ModelsScreen(
                                manager = manager,
                                settings = settings,
                                freeSpace = { null },
                                recogniserTest = { _, _ -> "" },
                                onFindModel = nav.openFinder,
                            )
                        }
                    },
                    settings = { _, _ -> },
                    finder = { key, nav -> FinderRoute(key, nav, session, deps) },
                )
            }
        }
    }
    waitForIdle()
    return Flow(manager, settings)
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.tap(tag: String) {
    // The bottom buttons sit outside the scrolling part, so there is nothing to scroll for them.
    runCatching { onNodeWithTag(tag).performScrollTo() }
    waitForIdle()
    onNodeWithTag(tag).performClick()
    waitForIdle()
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.openFinder() {
    onNodeWithTag("nav-models").performClick()
    waitForIdle()
    tap("find-model")
}

@OptIn(ExperimentalTestApi::class)
class FinderFlowTest {
    @Test
    fun stepOneShowsWhatWasReadAboutThePhone() = runComposeUiTest {
        showFinder()
        openFinder()
        onNodeWithText("Let's find the right model").assertExists()
        onNodeWithTag("finder-device-name").assertTextContains("OnePlus CPH2447")
        assertHas("finder-memory", "16 GB")
        assertHas("finder-tier", "every size")
    }

    @Test
    fun backFromStepOneReturnsToModels() = runComposeUiTest {
        showFinder()
        openFinder()
        tap("finder-next")
        onNodeWithText("What will you use it for?").assertExists()
        onNodeWithContentDescription("Back to step 1").performClick()
        waitForIdle()
        onNodeWithContentDescription("Back to models").performClick()
        waitForIdle()
        onNodeWithText("models page").assertExists()
    }

    @Test
    fun banglaLeadsToGemmaAndDownloadingIt() = runComposeUiTest {
        val flow = showFinder()
        openFinder()
        tap("finder-next")
        tap("lang-bn")
        onNodeWithText("Moonshine Tiny", substring = true).assertExists()
        tap("finder-next-voice")
        // Quick is the default: Piper speaks English; nothing on the phone reads Bangla but its own voice.
        onNodeWithText("How should Hermes sound?").assertExists()
        assertHas("finder-voice-en", "Kokoro")
        assertHas("finder-voice-bn", "Only option")
        tap("finder-show-matches")
        onNodeWithText("Your best match").assertExists()
        onNodeWithText("Gemma 4 E2B").assertExists()
        onNodeWithText("Moonshine Tiny").assertExists()
        onAllNodesWithText("Not a fit · English only").assertCountEquals(2)
        assertHas("finder-choose", "Download")
        tap("finder-choose")
        // 2.6 GB is a big download: it is confirmed first.
        tap("finder-confirm-download")
        waitUntil { flow.manager.downloads.size == 2 }
        // The recogniser and the English voice picked on step 3.
        assertEquals(setOf(ModelIds.gemmaE2b, ModelIds.kokoro), flow.manager.downloads.toSet())
        assertEquals(ModelIds.gemmaE2b, flow.settings.state.value.sttModelId)
        assertEquals(ModelIds.kokoro, flow.settings.state.value.ttsModelId)
        // The journey is over: the Models tab is back.
        onNodeWithText("models page").assertExists()
        onNodeWithTag("nav-models").assertIsSelected()
    }

    @Test
    fun skipGoesStraightToTheMatches() = runComposeUiTest {
        showFinder()
        openFinder()
        onNodeWithText("Skip").performClick()
        waitForIdle()
        onNodeWithText("Your best match").assertExists()
    }

    @Test
    fun anInstalledMatchIsUsedWithoutADownloadAndOfflineSetsTheRoute() = runComposeUiTest {
        val flow = showFinder(
            statuses = mapOf(
                ModelIds.gemmaE2b to ModelStatus(phase = ModelPhase.installed),
                ModelIds.kokoro to ModelStatus(phase = ModelPhase.installed),
            ),
        )
        openFinder()
        onNodeWithContentDescription("Offline only").performScrollTo().performClick()
        waitForIdle()
        tap("finder-next")
        tap("lang-bn")
        tap("finder-next-voice")
        tap("finder-show-matches")
        onNodeWithTag("finder-choose").assertTextContains("Use Gemma 4 E2B")
        tap("finder-choose")
        waitUntil { flow.settings.state.value.sttModelId == ModelIds.gemmaE2b }
        assertEquals(VoiceRoutePreference.onDevice, flow.settings.state.value.voiceRoute)
        assertEquals(emptyList(), flow.manager.downloads)
    }

    @Test
    fun compareShowsBothAndUsesThePickedOne() = runComposeUiTest {
        val flow = showFinder()
        openFinder()
        tap("finder-next")
        // English only, no limit: Gemma, Moonshine and LFM3 all fit on this phone.
        onNodeWithText("Skip").performClick()
        waitForIdle()
        onNodeWithText("Edit").performClick()
        waitForIdle()
        onNodeWithText("No limit").performScrollTo().performClick()
        waitForIdle()
        tap("finder-next")
        tap("finder-next-voice")
        // Natural keeps the voice on Kokoro; quick with no limit would pick LFM3's.
        tap("voice-priority-natural")
        tap("finder-show-matches")
        tap("other-${ModelIds.moonshineTiny}")
        onNodeWithText("Side by side").assertExists()
        tap("compare-run")
        waitUntil { onNodeWithTag("compare-speed").let { runCatching { it.assertTextContains("Download first", substring = true) }.isSuccess } }
        tap("compare-use-other")
        waitUntil { flow.settings.state.value.sttModelId == ModelIds.moonshineTiny }
        waitUntil { flow.manager.downloads.size == 2 }
        assertEquals(setOf(ModelIds.moonshineTiny, ModelIds.kokoro), flow.manager.downloads.toSet())
    }

    @Test
    fun aRouteChangeIsAppliedWhenTheModelsAreAlreadyInUse() = runComposeUiTest {
        val flow = showFinder(
            statuses = mapOf(
                ModelIds.gemmaE2b to ModelStatus(phase = ModelPhase.installed),
                ModelIds.kokoro to ModelStatus(phase = ModelPhase.installed),
            ),
        )
        openFinder()
        tap("finder-next")
        tap("lang-bn")
        tap("finder-next-voice")
        tap("finder-show-matches")
        tap("finder-choose")
        waitUntil { flow.settings.state.value.ttsModelId == ModelIds.kokoro }
        openFinder()
        onNodeWithContentDescription("Offline only").performScrollTo().performClick()
        waitForIdle()
        tap("finder-next")
        tap("finder-next-voice")
        tap("finder-show-matches")
        onNodeWithTag("finder-choose").assertTextContains("Use Gemma 4 E2B")
        tap("finder-choose")
        waitUntil { flow.settings.state.value.voiceRoute == VoiceRoutePreference.onDevice }
    }

    @Test
    fun aVoicePickedByHandIsUsedAndTheResultsCanChangeIt() = runComposeUiTest {
        val flow = showFinder(statuses = mapOf(ModelIds.gemmaE2b to ModelStatus(phase = ModelPhase.installed)))
        openFinder()
        tap("finder-next")
        tap("finder-next-voice")
        tap("voice-priority-natural")
        // Natural puts Kokoro first for English, with the phone voice among the others.
        assertTrue(onAllNodesWithTag("finder-pick-en-${ModelIds.kokoro}").fetchSemanticsNodes().isEmpty())
        assertHas("finder-voice-en", "Kokoro")
        tap("finder-pick-en-Phone voice")
        assertHas("finder-voice-en", "Phone voice")
        tap("finder-show-matches")
        tap("finder-change-voices")
        onNodeWithText("How should Hermes sound?").assertExists()
        tap("finder-show-matches")
        tap("finder-choose")
        waitUntil { flow.settings.state.value.sttModelId == ModelIds.gemmaE2b }
        assertNull(flow.settings.state.value.ttsModelId)
        assertTrue(ModelIds.kokoro !in flow.manager.downloads)
    }
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.assertHas(tag: String, text: String) {
    // The node's own text, or any child's: cards are not merged, rows that are buttons are.
    val has = androidx.compose.ui.test.hasText(text, substring = true)
    val found = onAllNodes(
        androidx.compose.ui.test.hasTestTag(tag) and (has or androidx.compose.ui.test.hasAnyDescendant(has)),
        useUnmergedTree = true,
    ).fetchSemanticsNodes()
    kotlin.test.assertTrue(found.isNotEmpty(), "'$tag' should contain '$text'")
}
