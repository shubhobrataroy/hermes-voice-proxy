package dev.hermesvoice.nav

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.hermesvoice.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AppNavTest {
    @Composable
    private fun Trigger(tag: String, action: () -> Unit) {
        Box(Modifier.testTag(tag).size(10.dp).clickable { action() })
    }

    @Composable
    private fun Page(name: String) {
        var text by rememberSaveable { mutableStateOf("") }
        Column {
            Text("$name page")
            BasicTextField(value = text, onValueChange = { text = it }, modifier = Modifier.testTag("$name-field"))
        }
    }

    private fun ComposeUiTest.pump(startConnected: Boolean = true) {
        setContent {
            AppTheme {
                Box(Modifier.size(390.dp, 844.dp)) {
                    AppNav(
                        startConnected = startConnected,
                        connect = { onConnected, onChooseModels ->
                            Column {
                                Text("CONNECT page")
                                                                Trigger("connect-done", onConnected)
                                Trigger("connect-models", onChooseModels)
                            }
                        },
                        voice = {
                            Column {
                                Page("voice")
                                val nav = LocalAppNavigator.current
                                Trigger("voice-pill", nav.openServers)
                            }
                        },
                        chat = { Page("chat") },
                        models = {
                            Column {
                                Page("models")
                                Trigger("models-open-voice", LocalAppNavigator.current.openVoicePicker)
                            }
                        },
                        settings = { onChangeServer, onOpenModels ->
                            Column {
                                Page("settings")
                                Trigger("change-server", onChangeServer)
                                Trigger("open-models", onOpenModels)
                                Trigger("open-voice", LocalAppNavigator.current.openVoicePicker)
                            }
                        },
                        voicePicker = { back, openSettings ->
                            val nav = LocalAppNavigator.current
                            Column {
                                Text("PICKER page")
                                Trigger("picker-back", back)
                                // As the app does it for "Get": leave, then switch tab.
                                Trigger("picker-models") {
                                    back()
                                    nav.openModels()
                                }
                                Trigger("picker-settings", openSettings)
                            }
                        },
                        servers = { nav ->
                            Column {
                                Text("SERVERS page")
                                Trigger("servers-back", nav.back)
                                Trigger("servers-edit", { nav.edit(ServerEditKey(serverId = "s1")) })
                            }
                        },
                        serverEditor = { key, done ->
                            Column {
                                Text("EDITOR page ${key.serverId}")
                                Trigger("editor-save", done)
                            }
                        },
                    )
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun startsOnVoiceWhenConnectedAndShowsTheFourTabs() = runComposeUiTest {
        pump()
        for (label in listOf("Voice", "Chat", "Models", "Settings")) {
            onAllNodesWithText(label).assertCountEquals(1)
        }
        onNodeWithText("voice page").assertExists()
        onNodeWithTag("nav-voice").assertIsSelected()
    }

    @Test
    fun bottomBarStaysABarAndLeavesRoomForTheScreen() = runComposeUiTest {
        pump()
        val bar = onNodeWithTag("app-bottom-nav")
        bar.assertHeightIsAtLeast(48.dp)
        val barHeight = with(density) { bar.fetchSemanticsNode().size.height.toDp() }
        assertTrue(barHeight < 100.dp, "bar is $barHeight tall")
        val contentBottom = with(density) { onNodeWithText("voice page").fetchSemanticsNode().boundsInRoot.bottom.toDp() }
        assertTrue(contentBottom < 844.dp - barHeight, "content ends at $contentBottom")
    }

    @Test
    fun startsOnConnectWithoutTheBarWhenNotConnected() = runComposeUiTest {
        pump(startConnected = false)
        onNodeWithText("CONNECT page").assertExists()
        onAllNodesWithText("Voice").assertCountEquals(0)
        onAllNodesWithText("Settings").assertCountEquals(0)
    }

    @Test
    fun connectedLeavesConnectForVoiceAndItIsGone() = runComposeUiTest {
        pump(startConnected = false)
        onNodeWithTag("connect-done").performClick()
        waitForIdle()
        onNodeWithText("voice page").assertExists()
        onAllNodesWithText("CONNECT page").assertCountEquals(0)
        onNodeWithTag("nav-voice").assertIsSelected()
    }

    @Test
    fun chooseModelsFromConnectOpensTheModelsTab() = runComposeUiTest {
        pump(startConnected = false)
        onNodeWithTag("connect-models").performClick()
        waitForIdle()
        onNodeWithText("models page").assertExists()
        onNodeWithTag("nav-models").assertIsSelected()
    }

    @Test
    fun tappingSettingsInTheNavShowsSettings() = runComposeUiTest {
        pump()
        onNodeWithTag("nav-settings").performClick()
        waitForIdle()
        onNodeWithText("settings page").assertExists()
        onAllNodesWithText("voice page").assertCountEquals(0)
        onNodeWithTag("nav-settings").assertIsSelected()
    }

    @Test
    fun tappingTheCurrentTabChangesNothing() = runComposeUiTest {
        pump()
        onNodeWithTag("voice-field").performTextInput("hello")
        onNodeWithTag("nav-voice").performClick()
        waitForIdle()
        onNodeWithTag("voice-field").assertTextEquals("hello")
        onNodeWithTag("nav-voice").assertIsSelected()
    }

    @Test
    fun tabsKeepTheirTypedTextWhenSwitchedAwayAndBack() = runComposeUiTest {
        pump()
        onNodeWithTag("voice-field").performTextInput("from voice")
        onNodeWithTag("nav-chat").performClick()
        waitForIdle()
        onNodeWithTag("chat-field").performTextInput("from chat")
        onNodeWithTag("nav-models").performClick()
        waitForIdle()
        onNodeWithTag("nav-settings").performClick()
        waitForIdle()
        onNodeWithTag("nav-chat").performClick()
        waitForIdle()
        onNodeWithTag("chat-field").assertTextEquals("from chat")
        onNodeWithTag("nav-voice").performClick()
        waitForIdle()
        onNodeWithTag("voice-field").assertTextEquals("from voice")
    }

    @Test
    fun changeServerOpensServersWithoutTheBarAndBackReturnsToSettings() = runComposeUiTest {
        pump()
        onNodeWithTag("nav-settings").performClick()
        waitForIdle()
        onNodeWithTag("change-server").performClick()
        waitForIdle()
        onNodeWithText("SERVERS page").assertExists()
        onAllNodesWithText("CONNECT page").assertCountEquals(0)
        onAllNodesWithText("Settings").assertCountEquals(0)
        onNodeWithTag("servers-back").performClick()
        waitForIdle()
        onNodeWithText("settings page").assertExists()
    }

    @Test
    fun theVoicePillOpensServers() = runComposeUiTest {
        pump()
        onNodeWithTag("voice-pill").performClick()
        waitForIdle()
        onNodeWithText("SERVERS page").assertExists()
        onAllNodesWithText("CONNECT page").assertCountEquals(0)
    }

    @Test
    fun savingInTheEditorReturnsToServers() = runComposeUiTest {
        pump()
        onNodeWithTag("voice-pill").performClick()
        waitForIdle()
        onNodeWithTag("servers-edit").performClick()
        waitForIdle()
        onNodeWithText("EDITOR page s1").assertExists()
        onNodeWithTag("editor-save").performClick()
        waitForIdle()
        onNodeWithText("SERVERS page").assertExists()
        onAllNodesWithText("EDITOR page s1").assertCountEquals(0)
    }

    @Test
    fun openModelsFromSettingsSwitchesTab() = runComposeUiTest {
        pump()
        onNodeWithTag("nav-settings").performClick()
        waitForIdle()
        onNodeWithTag("open-models").performClick()
        waitForIdle()
        onNodeWithText("models page").assertExists()
        onNodeWithTag("nav-models").assertIsSelected()
    }

    @Test
    fun voicePickerOpensFromSettingsWithoutTheBarAndBackReturns() = runComposeUiTest {
        pump()
        onNodeWithTag("nav-settings").performClick()
        waitForIdle()
        onNodeWithTag("open-voice").performClick()
        waitForIdle()
        onNodeWithText("PICKER page").assertExists()
        onAllNodesWithText("Settings").assertCountEquals(0)
        onNodeWithTag("picker-back").performClick()
        waitForIdle()
        onNodeWithText("settings page").assertExists()
        onNodeWithTag("nav-settings").assertIsSelected()
    }

    @Test
    fun voicePickerGetGoesToModels() = runComposeUiTest {
        pump()
        onNodeWithTag("nav-settings").performClick()
        waitForIdle()
        onNodeWithTag("open-voice").performClick()
        waitForIdle()
        onNodeWithTag("picker-models").performClick()
        waitForIdle()
        onNodeWithText("models page").assertExists()
        onNodeWithTag("nav-models").assertIsSelected()
    }

    @Test
    fun voicePickerFromModelsChangeGoesToSettings() = runComposeUiTest {
        pump()
        onNodeWithTag("nav-models").performClick()
        waitForIdle()
        onNodeWithTag("models-open-voice").performClick()
        waitForIdle()
        onNodeWithText("PICKER page").assertExists()
        onNodeWithTag("picker-settings").performClick()
        waitForIdle()
        onNodeWithText("settings page").assertExists()
        onNodeWithTag("nav-settings").assertIsSelected()
    }
}
