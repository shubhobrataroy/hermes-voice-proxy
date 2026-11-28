package dev.hermesvoice.ui.voice

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.models.defaultModelCatalog
import dev.hermesvoice.settings.AppSettings
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.testing.FakeModelManager
import dev.hermesvoice.testing.catalogWithTestVoice
import dev.hermesvoice.testing.TEST_VOICE_ID
import dev.hermesvoice.testing.FakeTts
import dev.hermesvoice.testing.MemorySettingsStore
import dev.hermesvoice.ui.theme.AppTheme
import dev.hermesvoice.voice.PREVIEW_LINE
import dev.hermesvoice.voice.PreviewEngine
import dev.hermesvoice.voice.SpeechEngineException
import dev.hermesvoice.voice.VoicePick
import dev.hermesvoice.voice.VoicePreview
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val installed = ModelStatus(phase = ModelPhase.installed)

private class Picker(val settings: SettingsController) {
    var back = 0
    var models = 0
    var route = 0

    /** The engine each previewed voice spoke with; the phone voice is under null. */
    val engines = mutableMapOf<String?, FakeTts>()
    var shown by mutableStateOf(true)
    lateinit var preview: VoicePreview
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.showPicker(
    statuses: Map<String, ModelStatus> = emptyMap(),
    initial: AppSettings = AppSettings(),
    server: ServerVoiceInfo = ServerVoiceInfo(host = "192.168.1.10:8642", hasVoice = false),
    blocked: Boolean = false,
): Picker {
    val settings = SettingsController(initial, MemorySettingsStore(initial))
    val p = Picker(settings)
    setContent {
        val scope = rememberCoroutineScope()
        val preview = remember {
            VoicePreview(
                engineFor = { id -> PreviewEngine(p.engines.getOrPut(id) { FakeTts() }, owned = id != null) },
                busy = { blocked },
                scope = scope,
            ).also { p.preview = it }
        }
        AppTheme {
            Box(Modifier.size(390.dp, 844.dp)) {
                if (p.shown) VoicePickerScreen(
                    manager = FakeModelManager(catalogWithTestVoice, statuses),
                    settings = settings,
                    server = server,
                    onBack = { p.back++ },
                    onOpenModels = { p.models++ },
                    onChangeRoute = { p.route++ },
                    preview = preview,
                    previewBlocked = blocked,
                )
            }
        }
    }
    waitForIdle()
    return p
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.tap(tag: String) {
    onNodeWithTag(tag).performScrollTo().performClick()
    waitForIdle()
}

@OptIn(ExperimentalTestApi::class)
class VoicePickerScreenTest {
    private val both = mapOf(TEST_VOICE_ID to installed, ModelIds.kokoro to installed)

    @Test
    fun withNothingDownloadedThePhoneVoiceIsInUseAndVoicesOfferGet() = runComposeUiTest {
        val p = showPicker()
        assertHas("voice-now", "Now: Phone voice.")
        assertHas("voice-phone", "In use")
        tap("voice-get-${ModelIds.kokoro}")
        assertEquals(1, p.models)
        // LFM3's voice also needs the model it reads.
        assertHas("voice-${ModelIds.lfm3OmniVoice}", "also needs LFM3 Omni 2B")
    }

    @Test
    fun useSwitchesTheVoice() = runComposeUiTest {
        val p = showPicker(statuses = both, initial = AppSettings(ttsModelId = ModelIds.kokoro))
        assertHas("voice-${ModelIds.kokoro}", "Recommended")

        tap("voice-use-$TEST_VOICE_ID")
        assertEquals(TEST_VOICE_ID, p.settings.state.value.ttsModelId)
        assertHas("voice-now", "Now: Test Voice.")

        tap("voice-use-phone")
        assertNull(p.settings.state.value.ttsModelId)
    }

    @Test
    fun aVoiceNotInUseCanBePreviewedAndTappedAgainToStop() = runComposeUiTest {
        val p = showPicker(statuses = both, initial = AppSettings(ttsModelId = TEST_VOICE_ID))
        tap("voice-preview-${ModelIds.kokoro}")
        assertEquals(listOf(PREVIEW_LINE), p.engines[ModelIds.kokoro]!!.spoken)
        assertHas("voice-${ModelIds.kokoro}", "Playing")
        onNodeWithContentDescription("Stop preview of Kokoro").assertExists()
        // Hearing a voice does not choose it.
        assertEquals(TEST_VOICE_ID, p.settings.state.value.ttsModelId)

        tap("voice-preview-${ModelIds.kokoro}")
        assertEquals(1, p.engines[ModelIds.kokoro]!!.stopCount)
        assertNull(p.preview.state.value.playing)
        onNodeWithContentDescription("Preview Kokoro").assertExists()
    }

    @Test
    fun slowPreviewLoadShowsProgressAndCanBeStopped() = runComposeUiTest {
        val p = showPicker(statuses = both)
        val loaded = CompletableDeferred<Boolean>()
        val voice = object : FakeTts() {
            override suspend fun prepare() = loaded.await()
        }
        p.engines[ModelIds.kokoro] = voice

        tap("voice-preview-${ModelIds.kokoro}")
        assertHas("voice-${ModelIds.kokoro}", "Loading voice model")
        assertTrue(voice.spoken.isEmpty())
        onNodeWithContentDescription("Stop preview of Kokoro").assertExists()

        tap("voice-preview-${ModelIds.kokoro}")
        loaded.complete(true)
        waitForIdle()
        assertTrue(voice.spoken.isEmpty())
        onNodeWithContentDescription("Preview Kokoro").assertExists()
    }

    @Test
    fun preparingPreviewAudioShowsProgressUntilPlaybackStarts() = runComposeUiTest {
        val p = showPicker(statuses = both)
        val audioReady = CompletableDeferred<Unit>()
        val voice = object : FakeTts() {
            override suspend fun speakPreview(text: String, onPlaybackStarted: () -> Unit) {
                audioReady.await()
                super.speakPreview(text, onPlaybackStarted)
            }
        }
        p.engines[ModelIds.kokoro] = voice

        tap("voice-preview-${ModelIds.kokoro}")
        assertHas("voice-${ModelIds.kokoro}", "Preparing preview audio")
        assertTrue(voice.spoken.isEmpty())

        audioReady.complete(Unit)
        waitForIdle()
        assertHas("voice-${ModelIds.kokoro}", "Playing")
        voice.finishSentence()
        waitForIdle()
        onNodeWithContentDescription("Preview Kokoro").assertExists()
    }

    @Test
    fun startingAnotherPreviewStopsTheFirst() = runComposeUiTest {
        val p = showPicker(statuses = both)
        tap("voice-preview-${ModelIds.kokoro}")
        tap("voice-preview-phone")
        assertEquals(1, p.engines[ModelIds.kokoro]!!.stopCount)
        assertEquals(VoicePick(null), p.preview.state.value.playing)
        assertHas("voice-phone", "Playing")
    }

    @Test
    fun aPreviewThatEndsAtOnceDoesNotStayPlaying() = runComposeUiTest {
        val p = showPicker()
        tap("voice-preview-phone")
        p.engines[null]!!.finishSentence()
        waitForIdle()
        onNodeWithContentDescription("Preview Phone voice").assertExists()
        assertNull(p.preview.state.value.playing)
    }

    @Test
    fun aFailedPreviewSaysWhyOnThatVoice() = runComposeUiTest {
        val p = showPicker(statuses = both)
        p.engines[ModelIds.kokoro] = FakeTts().apply { failWith = SpeechEngineException("Could not load the voice: x") }
        tap("voice-preview-${ModelIds.kokoro}")
        assertHas("voice-${ModelIds.kokoro}", "Could not load the voice: x")
        onNodeWithContentDescription("Preview Kokoro").assertExists()
    }

    @Test
    fun choosingAVoiceStopsThePreview() = runComposeUiTest {
        val p = showPicker(statuses = both)
        tap("voice-preview-${ModelIds.kokoro}")
        tap("voice-use-${ModelIds.kokoro}")
        assertNull(p.preview.state.value.playing)
        assertEquals(ModelIds.kokoro, p.settings.state.value.ttsModelId)
    }

    @Test
    fun leavingTheScreenStopsThePreview() = runComposeUiTest {
        val p = showPicker(statuses = both)
        tap("voice-preview-${ModelIds.kokoro}")
        p.shown = false
        waitForIdle()
        assertNull(p.preview.state.value.playing)
        assertEquals(1, p.engines[ModelIds.kokoro]!!.stopCount)
    }

    @Test
    fun previewsAreOffDuringAVoiceSession() = runComposeUiTest {
        val p = showPicker(statuses = both, blocked = true)
        assertHas("voice-preview-blocked", "Previews are off")
        onNodeWithTag("voice-preview-${ModelIds.kokoro}").performScrollTo().assertIsNotEnabled()
        tap("voice-preview-${ModelIds.kokoro}")
        assertTrue(p.engines.isEmpty())
    }

    @Test
    fun aVoiceThatIsNotDownloadedHasNoPreview() = runComposeUiTest {
        showPicker()
        assertTrue(onAllNodesWithTag("voice-preview-${ModelIds.kokoro}").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aDownloadInFlightShowsProgressInsteadOfGet() = runComposeUiTest {
        showPicker(
            statuses = mapOf(
                ModelIds.kokoro to ModelStatus(phase = ModelPhase.downloading, receivedBytes = 42, totalBytes = 100),
                // The model LFM3's voice reads is still unpacking.
                ModelIds.lfm3OmniVoice to installed,
                ModelIds.lfm3Omni to ModelStatus(phase = ModelPhase.unpacking),
            ),
        )
        assertHas("voice-busy-${ModelIds.kokoro}", "Downloading 42%")
        assertHas("voice-busy-${ModelIds.lfm3OmniVoice}", "Unpacking")
        for (id in listOf(ModelIds.kokoro, ModelIds.lfm3OmniVoice)) {
            assertTrue(onAllNodesWithTag("voice-get-$id").fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun aVoiceNotBeingFetchedStillOffersGetWhileItsModelDownloads() = runComposeUiTest {
        showPicker(
            statuses = mapOf(
                ModelIds.lfm3Omni to ModelStatus(phase = ModelPhase.downloading, receivedBytes = 1, totalBytes = 2),
            ),
        )
        assertTrue(onAllNodesWithTag("voice-busy-${ModelIds.lfm3OmniVoice}").fetchSemanticsNodes().isEmpty())
        onNodeWithTag("voice-get-${ModelIds.lfm3OmniVoice}").assertExists()
    }

    @Test
    fun withNoServerNothingIsSaidAboutItsVoice() = runComposeUiTest {
        showPicker(server = ServerVoiceInfo(host = null, hasVoice = false))
        assertHas("voice-server", "Not connected")
        assertTrue(onAllNodesWithText("Not offered").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aVoiceWhoseModelIsMissingCannotBeUsed() = runComposeUiTest {
        showPicker(statuses = mapOf(ModelIds.lfm3OmniVoice to installed))
        assertTrue(onAllNodesWithTag("voice-use-${ModelIds.lfm3OmniVoice}").fetchSemanticsNodes().isEmpty())
        assertHas("voice-${ModelIds.lfm3OmniVoice}", "Needs LFM3 Omni 2B")
    }

    @Test
    fun serverCardSaysWhetherTheServerSpeaks() = runComposeUiTest {
        showPicker()
        assertHas("voice-server", "Not offered")
        assertHas("voice-server", "192.168.1.10:8642")
    }

    @Test
    fun aServerVoiceIsOfferedButThePhoneVoiceIsStillTheOneNamed() = runComposeUiTest {
        showPicker(server = ServerVoiceInfo(host = "hermes.local", hasVoice = true))
        assertHas("voice-now", "Now: Phone voice.")
        assertHas("voice-server", "Offered")
        assertHas("voice-server", "can't use its voice yet")
    }

    @Test
    fun backAndChangeNavigate() = runComposeUiTest {
        val p = showPicker()
        tap("voice-change-route")
        assertEquals(1, p.route)
        onNodeWithTag("voice-picker-back").performClick()
        waitForIdle()
        assertEquals(1, p.back)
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
