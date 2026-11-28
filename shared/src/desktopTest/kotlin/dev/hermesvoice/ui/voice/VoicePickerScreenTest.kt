package dev.hermesvoice.ui.voice

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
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
import dev.hermesvoice.testing.MemorySettingsStore
import dev.hermesvoice.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val installed = ModelStatus(phase = ModelPhase.installed)

private class Picker(val settings: SettingsController) {
    var back = 0
    var models = 0
    var route = 0
    var previews = 0
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.showPicker(
    statuses: Map<String, ModelStatus> = emptyMap(),
    initial: AppSettings = AppSettings(),
    server: ServerVoiceInfo = ServerVoiceInfo(host = "192.168.1.10:8642", hasVoice = false),
): Picker {
    val settings = SettingsController(initial, MemorySettingsStore(initial))
    val p = Picker(settings)
    setContent {
        AppTheme {
            Box(Modifier.size(390.dp, 844.dp)) {
                VoicePickerScreen(
                    manager = FakeModelManager(defaultModelCatalog, statuses),
                    settings = settings,
                    server = server,
                    onBack = { p.back++ },
                    onOpenModels = { p.models++ },
                    onChangeRoute = { p.route++ },
                    speaking = false,
                    speakPreview = { p.previews++ },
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
    @Test
    fun withNothingDownloadedThePhoneVoiceIsInUseAndVoicesOfferGet() = runComposeUiTest {
        val p = showPicker()
        assertHas("voice-now", "Now: Phone voice.")
        assertHas("voice-phone", "In use")
        tap("voice-get-${ModelIds.piperLessac}")
        assertEquals(1, p.models)
        // LFM3's voice also needs the model it reads.
        assertHas("voice-${ModelIds.lfm3OmniVoice}", "also needs LFM3 Omni 2B")
    }

    @Test
    fun useSwitchesTheVoiceAndOnlyTheVoiceInUseCanBePreviewed() = runComposeUiTest {
        val p = showPicker(
            statuses = mapOf(ModelIds.piperLessac to installed, ModelIds.kokoro to installed),
            initial = AppSettings(ttsModelId = ModelIds.piperLessac),
        )
        assertHas("voice-${ModelIds.piperLessac}", "Recommended")
        assertEquals(1, onAllNodesWithTag("voice-preview").fetchSemanticsNodes().size)
        tap("voice-preview")
        assertEquals(1, p.previews)

        tap("voice-use-${ModelIds.kokoro}")
        assertEquals(ModelIds.kokoro, p.settings.state.value.ttsModelId)
        assertHas("voice-now", "Now: Kokoro.")

        tap("voice-use-phone")
        assertNull(p.settings.state.value.ttsModelId)
    }

    @Test
    fun aPreviewThatEndsAtOnceDoesNotStayPlaying() = runComposeUiTest {
        showPicker()
        tap("voice-preview")
        onNodeWithContentDescription("Preview Phone voice").assertExists()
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
