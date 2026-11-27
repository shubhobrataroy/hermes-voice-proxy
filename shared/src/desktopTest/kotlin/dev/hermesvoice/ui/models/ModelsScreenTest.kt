package dev.hermesvoice.ui.models

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelKind
import dev.hermesvoice.models.ModelFile
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelRuntime
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.models.defaultModelCatalog
import dev.hermesvoice.settings.AppSettings
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.testing.FakeModelManager
import dev.hermesvoice.testing.MemorySettingsStore
import dev.hermesvoice.ui.theme.AppTheme
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val small = listOf(
    ModelSpec(
        id = "tts-a",
        name = "Voice A",
        kind = ModelKind.tts,
        runtime = ModelRuntime.sherpaPiper,
        summary = "A small voice.",
        files = listOf(ModelFile(url = "u", size = 21_000_000, sha256 = "x", path = "a")),
    ),
    ModelSpec(
        id = "stt-a",
        name = "Listener A",
        kind = ModelKind.stt,
        runtime = ModelRuntime.sherpaMoonshine,
        summary = "A small recogniser.",
        files = listOf(ModelFile(url = "u", size = 132_000_000, sha256 = "x", path = "b")),
    ),
    ModelSpec(
        id = "stt-big",
        name = "Big Listener",
        kind = ModelKind.stt,
        runtime = ModelRuntime.litertGemma,
        summary = "A big recogniser.",
        files = listOf(ModelFile(url = "u", size = 2_600_000_000, sha256 = "x", path = "c")),
    ),
)

private const val base = ModelIds.lfm3Omni
private const val voice = ModelIds.lfm3OmniVoice
private val done = ModelStatus(phase = ModelPhase.installed)

private class Harness(
    val manager: FakeModelManager,
    val store: MemorySettingsStore,
    val settings: SettingsController,
) {
    var pickerOpens = 0
    val current: AppSettings get() = settings.state.value
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.show(
    catalog: List<ModelSpec> = defaultModelCatalog,
    initial: Map<String, ModelStatus> = emptyMap(),
    initialSettings: AppSettings = AppSettings(),
    freeSpace: Long? = null,
    recogniserTest: suspend (ModelSpec, String) -> String = { _, _ -> "" },
): Harness {
    val manager = FakeModelManager(catalog, initial)
    val store = MemorySettingsStore(initialSettings)
    val settings = SettingsController(initialSettings, store)
    val harness = Harness(manager, store, settings)
    setContent {
        AppTheme {
            Box(Modifier.size(360.dp, 640.dp)) {
                ModelsScreen(
                    manager = manager,
                    settings = settings,
                    freeSpace = { freeSpace },
                    recogniserTest = recogniserTest,
                    onOpenVoicePicker = { harness.pickerOpens++ },
                )
            }
        }
    }
    waitForIdle()
    return harness
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.tap(tag: String) {
    onNodeWithTag(tag).performScrollTo()
    waitForIdle()
    onNodeWithTag(tag).performClick()
    waitForIdle()
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.assertTextCount(text: String, count: Int) {
    assertEquals(count, onAllNodesWithText(text).fetchSemanticsNodes().size, text)
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.assertTagGone(tag: String) {
    assertTrue(onAllNodesByTag(tag).isEmpty(), "$tag should not exist")
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.onAllNodesByTag(tag: String) =
    onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes()

@OptIn(ExperimentalTestApi::class)
class ModelsScreenTest {
    @Test
    fun listsEveryCatalogueModel() = runComposeUiTest {
        show()
        onNodeWithText("How Hermes sounds").assertExists()
        onNodeWithText("How Hermes hears you").assertExists()
        onNodeWithTag("voice-in-use-card").assertExists()
        for (m in defaultModelCatalog) {
            assertTextCount(m.name, 1)
        }
        onNodeWithTag("builtin-stt").assertExists()
    }

    @Test
    fun downloadCallsTheManager() = runComposeUiTest {
        val h = show(catalog = small)
        tap("model-download-tts-a")
        assertEquals(listOf("tts-a"), h.manager.downloads)
    }

    @Test
    fun bigDownloadAsksForConfirmation() = runComposeUiTest {
        val h = show(catalog = small)
        tap("model-download-stt-big")
        assertTextCount("This is a 2.6 GB download. Use Wi-Fi.", 1)
        assertTrue(h.manager.downloads.isEmpty())
        onNodeWithTag("confirm-action").performClick()
        waitForIdle()
        assertEquals(listOf("stt-big"), h.manager.downloads)
    }

    @Test
    fun downloadingShowsPercentAndPauseCancels() = runComposeUiTest {
        val h = show(
            catalog = small,
            initial = mapOf(
                "stt-a" to ModelStatus(
                    phase = ModelPhase.downloading,
                    receivedBytes = 55_000_000,
                    totalBytes = 132_000_000,
                ),
            ),
        )
        assertTextCount("42% · 55 of 132 MB", 1)
        tap("model-pause-stt-a")
        assertEquals(listOf("stt-a"), h.manager.cancels)
    }

    @Test
    fun pausedShowsResumeWhichDownloads() = runComposeUiTest {
        val h = show(
            catalog = small,
            initial = mapOf(
                "stt-a" to ModelStatus(
                    phase = ModelPhase.paused,
                    receivedBytes = 55_000_000,
                    totalBytes = 132_000_000,
                ),
            ),
        )
        assertTextCount("Paused · 55 of 132 MB", 1)
        tap("model-resume-stt-a")
        assertEquals(listOf("stt-a"), h.manager.downloads)
    }

    @Test
    fun verifyingAndUnpackingShowText() = runComposeUiTest {
        val h = show(
            catalog = small,
            initial = mapOf(
                "stt-a" to ModelStatus(phase = ModelPhase.verifying),
                "tts-a" to ModelStatus(phase = ModelPhase.unpacking),
            ),
        )
        assertTextCount("Verifying…", 1)
        assertTextCount("Unpacking…", 1)
        assertTrue(h.manager.downloads.isEmpty())
    }

    @Test
    fun useWritesTheRecogniserSettingAndShowsInUse() = runComposeUiTest {
        val h = show(
            catalog = small,
            initial = mapOf("stt-a" to done),
        )
        assertTextCount("In use", 1) // the built-in recogniser row
        tap("model-use-stt-a")
        assertEquals("stt-a", h.current.sttModelId)
        assertEquals("stt-a", h.store.saved.sttModelId)
        assertTagGone("model-use-stt-a")
        // The built-in row no longer says In use; the card does.
        assertTextCount("In use", 1)
    }

    @Test
    fun voicesAreChosenInThePickerNotHere() = runComposeUiTest {
        val h = show(
            catalog = small,
            initialSettings = AppSettings(ttsModelId = "tts-a"),
            initial = mapOf("tts-a" to done),
        )
        // One summary card names the voice in use and opens the picker.
        assertTextCount("Voice A", 2) // the summary card and the downloads row
        assertTextCount("In use · on this phone", 1)
        assertTagGone("model-use-tts-a")
        assertTagGone("builtin-tts")
        assertTextCount("English · 21 MB · downloaded", 1)
        tap("voice-in-use-card")
        assertEquals(1, h.pickerOpens)
    }

    @Test
    fun summaryCardNamesThePhoneVoiceWhenTheChosenOneIsNotInstalled() = runComposeUiTest {
        show(catalog = small, initialSettings = AppSettings(ttsModelId = "tts-a"))
        assertTextCount("Phone voice", 1)
        assertTextCount("Voice A", 1)
    }

    @Test
    fun deletingTheInUseModelClearsTheSetting() = runComposeUiTest {
        val h = show(
            catalog = small,
            initialSettings = AppSettings(ttsModelId = "tts-a"),
            initial = mapOf("tts-a" to done),
        )
        tap("model-delete-tts-a")
        assertTrue(h.manager.deletes.isEmpty())
        onNodeWithTag("confirm-action").performClick()
        waitForIdle()
        assertEquals(listOf("tts-a"), h.manager.deletes)
        assertNull(h.current.ttsModelId)
    }

    @Test
    fun unavailableModelShowsReasonNoDownload() = runComposeUiTest {
        val m = ModelSpec(
            id = "gone",
            name = "Gone Voice",
            kind = ModelKind.tts,
            runtime = ModelRuntime.none,
            summary = "Not in this build.",
            unavailableReason = "Not in this build yet.",
        )
        show(catalog = listOf(m))
        assertTextCount("Not available", 1)
        assertTextCount("Not in this build yet.", 1)
        assertTagGone("model-download-gone")
    }

    @Test
    fun errorTextIsDisplayed() = runComposeUiTest {
        show(
            catalog = small,
            initial = mapOf("tts-a" to ModelStatus(error = "No space left on the phone.")),
        )
        assertTextCount("No space left on the phone.", 1)
    }

    @Test
    fun builtInRecogniserRowClearsTheSetting() = runComposeUiTest {
        val h = show(
            catalog = small,
            initialSettings = AppSettings(ttsModelId = "tts-a", sttModelId = "stt-a"),
            initial = mapOf("tts-a" to done, "stt-a" to done),
        )
        tap("builtin-stt")
        assertNull(h.current.sttModelId)
    }

    /**
     * Compose has no overflow exception to catch, so the check is that the screen lays out
     * inside a 360 x 640 dp window with mixed states, and that the paused card's error text
     * and buttons are all reachable.
     */
    @Test
    fun rendersAt360x640WithMixedStates() = runComposeUiTest {
        show(
            catalog = small,
            initialSettings = AppSettings(ttsModelId = "tts-a"),
            initial = mapOf(
                "tts-a" to done,
                "stt-a" to ModelStatus(
                    phase = ModelPhase.paused,
                    receivedBytes = 55_000_000,
                    totalBytes = 132_000_000,
                    error = "The connection dropped. Resume when you are back online.",
                ),
            ),
        )
        onNodeWithText("The connection dropped. Resume when you are back online.")
            .performScrollTo()
            .assertExists()
        onNodeWithTag("model-resume-stt-a").performScrollTo().assertExists()
    }

    // ---------------------------------------------------------------- omni

    @Test
    fun omniSectionShowsCombinedSizeAndNoDuplicates() = runComposeUiTest {
        show(freeSpace = 12_400_000_000)
        val specs = defaultModelCatalog.filter { it.id == base || it.id == voice }
        val total = specs.sumOf { it.downloadBytes }
        assertTextCount("One model for listening and speaking", 1)
        assertTextCount("Both parts: ${formatBytes(total)}", 1)
        assertTextCount("LFM3 Omni 2B", 1)
        assertTextCount("LFM3 Omni 2B voice", 1)
        assertTextCount("12.4 GB free on this phone", 1)
        assertTrue(
            onAllNodesWithText("Download 3.2 GB, plus about 5.2 GB written on first use.")
                .fetchSemanticsNodes().isNotEmpty(),
        )
        // Recommended now sits on Piper in the voice picker.
        assertTextCount("Recommended", 0)
    }

    @Test
    fun downloadBothStartsMissingPartsInOrder() = runComposeUiTest {
        val h = show()
        tap("lfm3-omni-download-both")
        onNodeWithTag("confirm-action").performClick()
        waitForIdle()
        assertContentEquals(listOf(base, voice), h.manager.downloads)
    }

    @Test
    fun downloadBothHiddenWhenBothInstalled() = runComposeUiTest {
        show(initial = mapOf(base to done, voice to done))
        assertTagGone("lfm3-omni-download-both")
    }

    @Test
    fun useBothIsDisabledUntilBothAreInstalled() = runComposeUiTest {
        val h = show(initial = mapOf(base to done))
        onNodeWithTag("lfm3-omni-use-both").performScrollTo().assertIsNotEnabled()
        tap("lfm3-omni-use-both")
        assertNull(h.current.sttModelId)
        assertNull(h.current.ttsModelId)
        h.manager.setStatus(voice, done)
        waitForIdle()
        onNodeWithTag("lfm3-omni-use-both").assertIsEnabled()
        tap("lfm3-omni-use-both")
        assertEquals(base, h.current.sttModelId)
        assertEquals(voice, h.current.ttsModelId)
    }

    // ------------------------------------------------- recogniser test dialog

    @Test
    fun recogniserTestShowsBusyThenTheReport() = runComposeUiTest {
        val gate = CompletableDeferred<String>()
        var seen: Pair<String, String>? = null
        show(
            catalog = small,
            initial = mapOf("stt-a" to done),
            recogniserTest = { spec, dir ->
                seen = spec.id to dir
                gate.await()
            },
        )
        tap("model-test-stt-a")
        assertTextCount("Test Listener A", 1)
        onNodeWithTag("recogniser-test-result").assertTextEquals(
            "Transcribing a short sample recording… The first run also loads the model.",
        )
        gate.complete("Heard: hello")
        waitForIdle()
        onNodeWithTag("recogniser-test-result").assertTextEquals("Heard: hello")
        assertEquals("stt-a" to "/fake/stt-a", seen)
        onNodeWithText("Close").performClick()
        waitForIdle()
        assertTextCount("Test Listener A", 0)
    }

    @Test
    fun recogniserTestFailureIsReported() = runComposeUiTest {
        show(
            catalog = small,
            initial = mapOf("stt-a" to done),
            recogniserTest = { _, _ -> throw IllegalStateException("no mic") },
        )
        tap("model-test-stt-a")
        onNodeWithTag("recogniser-test-result").assertTextEquals("The test failed: no mic")
    }
}
