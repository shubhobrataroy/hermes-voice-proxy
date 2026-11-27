package dev.hermesvoice.ui.models

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.hermesvoice.hermes.HermesCapabilities
import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.models.defaultModelCatalog
import dev.hermesvoice.settings.AppSettings
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.settings.VoiceRoutePreference
import dev.hermesvoice.testing.FakeModelManager
import dev.hermesvoice.testing.FakeTts
import dev.hermesvoice.testing.MemorySettingsStore
import dev.hermesvoice.ui.theme.AppTheme
import dev.hermesvoice.voice.PREVIEW_LINE
import dev.hermesvoice.voice.PreviewEngine
import dev.hermesvoice.voice.VoicePreview
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val piper = ModelIds.piperLessac
private const val kokoro = ModelIds.kokoro
private const val lfmVoice = ModelIds.lfm3OmniVoice
private val installed = ModelStatus(phase = ModelPhase.installed)

private fun caps(voice: Boolean) = HermesCapabilities(
    audioApi = voice,
    realtimeVoice = false,
    chatStreaming = true,
    runStop = true,
    runSteer = true,
)

@OptIn(ExperimentalTestApi::class)
class VoicePickerScreenTest {
    private class Rig(val settings: SettingsController, val manager: FakeModelManager) {
        val engines = mutableMapOf<String?, FakeTts>()
        var gets = 0
        var backs = 0
        var routeChanges = 0
        lateinit var preview: VoicePreview
        val current: AppSettings get() = settings.state.value
    }

    private fun ComposeUiTest.pump(
        initial: AppSettings = AppSettings(),
        statuses: Map<String, ModelStatus> = emptyMap(),
        capabilities: HermesCapabilities? = null,
        host: String = "",
        blocked: Boolean = false,
        lfm3VoiceReady: Boolean = false,
        lfm3SpeedRtf: suspend () -> Double? = { null },
        lfm3Benchmark: suspend () -> Map<String, Any?> = { error("not scripted") },
        firstSoundMs: (dev.hermesvoice.voice.TextToSpeech) -> Double? = { null },
    ): Rig {
        val settings = SettingsController(initial, MemorySettingsStore(initial))
        val manager = FakeModelManager(defaultModelCatalog, statuses)
        val rig = Rig(settings, manager)
        setContent {
            val scope = rememberCoroutineScope()
            val preview = remember {
                VoicePreview(
                    engineFor = { id -> PreviewEngine(rig.engines.getOrPut(id) { FakeTts() }, owned = id != null) },
                    busy = { blocked },
                    scope = scope,
                    firstSoundMs = firstSoundMs,
                ).also { rig.preview = it }
            }
            AppTheme {
                Box(Modifier.size(390.dp, 844.dp)) {
                    VoicePickerScreen(
                        manager = manager,
                        settings = settings,
                        preview = preview,
                        capabilities = capabilities,
                        serverHost = host,
                        onBack = { rig.backs++ },
                        onGet = { rig.gets++ },
                        onChangeRoute = { rig.routeChanges++ },
                        previewBlocked = blocked,
                        lfm3VoiceReady = { lfm3VoiceReady },
                        lfm3SpeedRtf = lfm3SpeedRtf,
                        lfm3Benchmark = lfm3Benchmark,
                    )
                }
            }
        }
        waitForIdle()
        return rig
    }

    private fun ComposeUiTest.tap(tag: String) {
        onNodeWithTag(tag).performScrollTo()
        waitForIdle()
        onNodeWithTag(tag).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.exists(tag: String) =
        onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** The text of the tagged node and everything inside it. */
    private fun ComposeUiTest.text(tag: String): String {
        fun collect(node: SemanticsNode): String =
            (node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } ?: "") +
                node.children.joinToString("") { collect(it) }
        return collect(onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())
    }

    @Test
    fun listsEveryVoiceWithThePhoneVoiceInUseByDefault() = runComposeUiTest {
        pump()
        for (key in listOf(piper, kokoro, lfmVoice, "phone")) {
            onNodeWithTag("voice-card-$key").performScrollTo().assertExists()
        }
        assertTrue(exists("voice-in-use-phone"))
        assertTrue(exists("voice-get-$piper"))
        assertTrue(exists("voice-get-$kokoro"))
        assertTrue(exists("voice-get-$lfmVoice"))
        assertTrue(text("voice-route-now").endsWith("Now: Phone voice."))
    }

    @Test
    fun getSaysWhatElseIsNeededAndOpensModels() = runComposeUiTest {
        val rig = pump()
        val desc = text("voice-description-$lfmVoice")
        assertTrue("Not downloaded; also needs LFM3 Omni 2B (" in desc, desc)
        tap("voice-get-$lfmVoice")
        assertEquals(1, rig.gets)
    }

    @Test
    fun useWritesTheSettingAndMovesInUse() = runComposeUiTest {
        val rig = pump(
            initial = AppSettings(ttsModelId = piper),
            statuses = mapOf(piper to installed, kokoro to installed),
        )
        assertTrue(exists("voice-in-use-$piper"))
        assertTrue(text("voice-route-now").endsWith("Now: Piper · Lessac."))
        tap("voice-use-$kokoro")
        assertEquals(kokoro, rig.current.ttsModelId)
        assertTrue(exists("voice-in-use-$kokoro"))
        assertTrue(exists("voice-use-$piper"))
        tap("voice-use-phone")
        assertNull(rig.current.ttsModelId)
        assertTrue(exists("voice-in-use-phone"))
    }

    @Test
    fun previewPlaysAVoiceThatIsNotInUseAndTapStopsIt() = runComposeUiTest {
        val rig = pump(
            initial = AppSettings(ttsModelId = piper),
            statuses = mapOf(piper to installed, kokoro to installed),
        )
        tap("voice-preview-$kokoro")
        assertEquals(listOf(PREVIEW_LINE), rig.engines[kokoro]!!.spoken)
        assertTrue(exists("voice-playing"))
        assertEquals(kokoro, rig.preview.state.value.playing?.modelId)
        // The setting is untouched by a preview.
        assertEquals(piper, rig.current.ttsModelId)
        tap("voice-preview-$kokoro")
        assertNull(rig.preview.state.value.playing)
        assertEquals(1, rig.engines[kokoro]!!.stopCount)
        assertTrue(!exists("voice-playing"))
    }

    @Test
    fun startingAnotherPreviewStopsThePreviousOne() = runComposeUiTest {
        val rig = pump(statuses = mapOf(piper to installed, kokoro to installed))
        tap("voice-preview-$kokoro")
        tap("voice-preview-$piper")
        assertEquals(1, rig.engines[kokoro]!!.stopCount)
        assertEquals(piper, rig.preview.state.value.playing?.modelId)
        rig.engines[piper]!!.finishSentence()
        waitForIdle()
        assertNull(rig.preview.state.value.playing)
    }

    @Test
    fun voicesThatAreNotDownloadedHaveNoPreview() = runComposeUiTest {
        val rig = pump()
        tap("voice-preview-$kokoro")
        assertTrue(rig.engines.isEmpty())
    }

    @Test
    fun previewsAreOffDuringAVoiceSession() = runComposeUiTest {
        val rig = pump(statuses = mapOf(kokoro to installed), blocked = true)
        assertTrue(exists("voice-preview-blocked"))
        onNodeWithTag("voice-preview-$kokoro").performScrollTo().assertIsNotEnabled()
        tap("voice-preview-$kokoro")
        assertTrue(rig.engines.isEmpty())
    }

    @Test
    fun aDownloadInFlightShowsProgressInsteadOfGet() = runComposeUiTest {
        pump(
            statuses = mapOf(
                kokoro to ModelStatus(phase = ModelPhase.downloading, receivedBytes = 42, totalBytes = 100),
            ),
        )
        assertTrue(!exists("voice-get-$kokoro"))
        assertEquals("Downloading 42%", text("voice-busy-$kokoro"))
    }

    @Test
    fun recommendedOnPiperOnly() = runComposeUiTest {
        pump()
        val recommended = onAllNodes(androidx.compose.ui.test.hasText("Recommended")).fetchSemanticsNodes()
        assertEquals(1, recommended.size)
    }

    @Test
    fun serverCardFollowsTheProbe() = runComposeUiTest {
        pump()
        assertEquals("Not connected", text("voice-server-tag"))
        assertEquals("No server", text("voice-server-host"))
    }

    @Test
    fun serverWithoutAVoiceIsNotOffered() = runComposeUiTest {
        pump(capabilities = caps(false), host = "192.168.1.10:8642")
        assertEquals("Not offered", text("voice-server-tag"))
        assertEquals("192.168.1.10:8642", text("voice-server-host"))
        assertEquals("No voice on this server, so your phone speaks.", text("voice-server-reason"))
    }

    @Test
    fun serverVoiceIsNotSupportedByThisBuildYet() = runComposeUiTest {
        pump(capabilities = caps(true), host = "h:1")
        assertEquals("Not supported yet", text("voice-server-tag"))
        assertTrue(text("voice-route-now").contains("the server's voice, which this build cannot play yet"))
    }

    @Test
    fun routeCardNamesThePreferenceAndChangeOpensSettings() = runComposeUiTest {
        val rig = pump(initial = AppSettings(voiceRoute = VoiceRoutePreference.hermes), capabilities = caps(false))
        assertTrue(text("voice-route-now").contains("text chat only"))
        tap("voice-route-change")
        assertEquals(1, rig.routeChanges)
    }

    @Test
    fun backAndTheLanguageNote() = runComposeUiTest {
        val rig = pump()
        onNodeWithTag("voice-language-note").performScrollTo().assertExists()
        // The header stays put above the scrolling list.
        onNodeWithTag("voice-picker-back").performClick()
        waitForIdle()
        assertEquals(1, rig.backs)
    }

    @Test
    fun choosingAVoiceStopsThePreview() = runComposeUiTest {
        val rig = pump(statuses = mapOf(piper to installed, kokoro to installed))
        tap("voice-preview-$kokoro")
        tap("voice-use-$kokoro")
        assertNull(rig.preview.state.value.playing)
        assertEquals(kokoro, rig.current.ttsModelId)
        assertEquals("In use", text("voice-in-use-$kokoro"))
    }

    // ------------------------------------------------------ LFM3 Omni voice

    private val bothLfm3 = mapOf(ModelIds.lfm3Omni to installed, lfmVoice to installed)

    @Test
    fun lfm3VoiceSaysWhatItNeedsWhenTheBaseIsMissing() = runComposeUiTest {
        val rig = pump(statuses = mapOf(lfmVoice to installed))
        val desc = text("voice-description-$lfmVoice")
        assertTrue("Also needs LFM3 Omni 2B (" in desc && "which is not downloaded." in desc, desc)
        assertTrue(!exists("voice-use-$lfmVoice"))
        tap("voice-get-$lfmVoice")
        assertEquals(1, rig.gets)
        assertNull(rig.current.ttsModelId)
    }

    @Test
    fun speedLineNotMeasured() = runComposeUiTest {
        pump(statuses = bothLfm3, lfm3VoiceReady = true)
        assertEquals("Speed on this phone has not been measured yet. Tap Test.", text("lfm3-speed"))
    }

    @Test
    fun speedLineKeepsUp() = runComposeUiTest {
        pump(statuses = bothLfm3, lfm3VoiceReady = true, lfm3SpeedRtf = { 0.8 })
        assertEquals(
            "On this phone: 0.80 s of work per second of speech. Keeps up with real time.",
            text("lfm3-speed"),
        )
    }

    @Test
    fun speedLineSlowerThanRealTime() = runComposeUiTest {
        pump(statuses = bothLfm3, lfm3VoiceReady = true, lfm3SpeedRtf = { 1.42 })
        val line = text("lfm3-speed")
        assertTrue("1.42 s of work per second" in line)
        assertTrue("slower than real time" in line)
        assertTrue("Piper is the recommended" in line)
    }

    @Test
    fun speedTestRunsTheBenchmarkAndShowsTheResult() = runComposeUiTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Map<String, Any?>>()
        pump(statuses = bothLfm3, lfm3VoiceReady = true, lfm3Benchmark = { gate.await() })
        tap("model-test-$lfmVoice")
        assertTrue(text("model-test-$lfmVoice").contains("Testing…"))
        gate.complete(
            mapOf(
                "gpu16" to mapOf("rtf" to 1.42),
                "cpu" to mapOf("error" to "no delegate"),
                "chosen" to "gpu16",
            ),
        )
        waitForIdle()
        onNodeWithTag("lfm3-benchmark-result").performScrollTo()
        assertEquals(
            "Depth decoder on GPU: 1.42 s per second of speech.\n" +
                "CPU: could not run (no delegate).\nUsing GPU.",
            text("lfm3-benchmark-result"),
        )
    }

    @Test
    fun lfm3PreviewShowsTheFirstSoundNote() = runComposeUiTest {
        val rig = pump(statuses = bothLfm3, lfm3VoiceReady = true, firstSoundMs = { 1840.0 })
        tap("voice-preview-$lfmVoice")
        rig.engines[lfmVoice]!!.finishSentence()
        waitForIdle()
        assertEquals("First sound after 1.8 s.", text("lfm3-first-sound"))
    }
}
