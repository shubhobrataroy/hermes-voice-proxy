package dev.hermesvoice.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.hermesvoice.connection.ConnectionController
import dev.hermesvoice.models.ModelKind
import dev.hermesvoice.models.ModelRuntime
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.settings.AppSettings
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.settings.VoiceRoutePreference
import dev.hermesvoice.testing.FakeHermesApi
import dev.hermesvoice.testing.MemoryApiKeyStore
import dev.hermesvoice.testing.MemorySettingsStore
import dev.hermesvoice.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SettingsScreenTest {
    private val gemma = ModelSpec(
        id = "gemma-4-e2b",
        name = "Gemma 4 E2B",
        kind = ModelKind.omni,
        runtime = ModelRuntime.litertGemma,
        summary = "Companion",
    )

    private class Rig(
        val store: MemorySettingsStore,
        var changeServer: Int = 0,
        var openModels: Int = 0,
        var openVoice: Int = 0,
    )

    private fun ComposeUiTest.pump(
        companion: ModelSpec? = null,
        initial: AppSettings = AppSettings(),
        voiceName: String = "Phone voice",
    ): Rig {
        val store = MemorySettingsStore(initial)
        val settings = SettingsController(initial, store)
        val connection = ConnectionController(settings, MemoryApiKeyStore()) { FakeHermesApi(it) }
        val rig = Rig(store)
        setContent {
            AppTheme {
                Box(Modifier.size(390.dp, 844.dp)) {
                    SettingsScreen(
                        settings = settings,
                        connection = connection,
                        companionSpec = companion,
                        onChangeServer = { rig.changeServer++ },
                        modelName = { if (it == "gemma-4-e2b") "Gemma 4 E2B" else null },
                        onOpenModels = { rig.openModels++ },
                        voiceName = voiceName,
                        onOpenVoice = { rig.openVoice++ },
                    )
                }
            }
        }
        waitForIdle()
        return rig
    }

    @Test
    fun rewritingRepliesNeedsTheOnDeviceModel() = runComposeUiTest {
        val rig = pump()
        onNodeWithText("Needs Gemma 4 E2B from the Models screen", useUnmergedTree = true).assertExists()
        onNodeWithTag("switch-rewrite").performScrollTo().assertIsNotEnabled().assertIsOff()
        assertTrue(rig.store.saved.rewriteReplies)
    }

    @Test
    fun rewritingRepliesCanBeSwitchedOffOnceItIsInstalled() = runComposeUiTest {
        val rig = pump(companion = gemma)
        onNodeWithText("On-device, by Gemma 4 E2B", useUnmergedTree = true).assertExists()
        onNodeWithTag("switch-rewrite").performScrollTo().assertIsOn().performClick()
        waitForIdle()
        assertFalse(rig.store.saved.rewriteReplies)
    }

    @Test
    fun choosingAlwaysOnDevicePersists() = runComposeUiTest {
        val rig = pump()
        assertEquals(VoiceRoutePreference.automatic, rig.store.saved.voiceRoute)
        onNodeWithTag("route-automatic").assertIsSelected()
        onNodeWithText("Always on-device").performClick()
        waitForIdle()
        assertEquals(VoiceRoutePreference.onDevice, rig.store.saved.voiceRoute)
        onNodeWithTag("route-on-device").assertIsSelected()
    }

    @Test
    fun handsFreeTogglesAndPersists() = runComposeUiTest {
        val rig = pump()
        assertTrue(rig.store.saved.handsFree)
        onNodeWithTag("switch-hands-free").performClick()
        waitForIdle()
        assertFalse(rig.store.saved.handsFree)
    }

    @Test
    fun interruptSwitchIsDisabled() = runComposeUiTest {
        val rig = pump()
        onNodeWithTag("switch-interrupt").assertIsNotEnabled()
        onNodeWithText("Not available yet — tap the mic button to interrupt", useUnmergedTree = true).assertExists()
        onNodeWithTag("switch-interrupt").performClick()
        waitForIdle()
        assertTrue(rig.store.saved.interruptBySpeaking)
    }

    @Test
    fun showsNotConnectedAndPicksALanguage() = runComposeUiTest {
        val rig = pump()
        onAllNodesWithText("Not connected").assertCountEquals(1)
        onAllNodesWithText("Auto-detect").assertCountEquals(1)
        onNodeWithTag("row-language").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("language-hi-IN").performClick()
        waitForIdle()
        assertEquals("hi-IN", rig.store.saved.spokenLanguage)
        onAllNodesWithText("Hindi").assertCountEquals(1)
    }

    @Test
    fun serverVoiceAndModelRowsNavigate() = runComposeUiTest {
        val rig = pump(initial = AppSettings(sttModelId = "gemma-4-e2b"), voiceName = "Piper · Lessac")
        // "Voice models" names the recogniser only; the voice has its own row.
        onAllNodesWithText("Gemma 4 E2B").assertCountEquals(1)
        onAllNodesWithText("Piper · Lessac").assertCountEquals(1)
        onAllNodesWithText("Who does the talking").assertCountEquals(1)
        onAllNodesWithText("Voice models").assertCountEquals(1)
        onAllNodesWithText("Voice").assertCountEquals(1)
        onNodeWithTag("row-server").performScrollTo().performClick()
        onNodeWithTag("row-voice").performScrollTo().performClick()
        onNodeWithTag("row-model").performScrollTo().performClick()
        assertEquals(1, rig.changeServer)
        assertEquals(1, rig.openVoice)
        assertEquals(1, rig.openModels)
    }

    @Test
    fun voiceModelsShowsThePhoneRecogniserWhenNoneIsChosen() = runComposeUiTest {
        pump()
        onAllNodesWithText("Phone recogniser").assertCountEquals(1)
        onAllNodesWithText("Phone voice").assertCountEquals(1)
    }
}
