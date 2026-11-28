package dev.hermesvoice.ui.connect

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.hermesvoice.connection.ConnectionController
import dev.hermesvoice.connection.ServerProbe
import dev.hermesvoice.connection.ServerTester
import dev.hermesvoice.hermes.HermesApiFactory
import dev.hermesvoice.hermes.HermesUnauthorized
import dev.hermesvoice.hermes.HermesUnreachable
import dev.hermesvoice.settings.ApiKeyStore
import dev.hermesvoice.settings.AppSettings
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.testing.FakeHermesApi
import dev.hermesvoice.testing.MemoryApiKeyStore
import dev.hermesvoice.testing.MemorySettingsStore
import dev.hermesvoice.testing.nativeVoiceCaps
import dev.hermesvoice.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred

@OptIn(ExperimentalTestApi::class)
class ConnectScreenTest {
    private class Rig(val connection: ConnectionController, var connected: Int = 0, var models: Int = 0)

    private fun ComposeUiTest.pump(
        keys: ApiKeyStore = MemoryApiKeyStore(),
        initialUrl: String? = null,
        build: HermesApiFactory = { FakeHermesApi(it) },
    ): Rig {
        val settings = SettingsController(AppSettings(serverUrl = initialUrl), MemorySettingsStore())
        val rig = Rig(ConnectionController(settings, keys, build))
        setContent {
            AppTheme {
                Box(Modifier.size(390.dp, 844.dp)) {
                    ConnectScreen(
                        connection = rig.connection,
                        onConnected = { rig.connected++ },
                        onChooseModels = { rig.models++ },
                    )
                }
            }
        }
        waitForIdle()
        return rig
    }

    private fun ComposeUiTest.test(url: String, key: String? = null) {
        onNodeWithTag("connect-url").performTextInput(url)
        if (key != null) onNodeWithTag("connect-key").performTextInput(key)
        onNodeWithTag("connect-test").performClick()
        waitForIdle()
    }

    @Test
    fun firstRunClearsKeyWhenHostOrProfileChanges() = runComposeUiTest {
        pump(initialUrl = "http://home:8642", keys = MemoryApiKeyStore("secret"))
        onNodeWithTag("connect-url").performTextReplacement("http://other:8642")
        assertEquals(0, keyLength())
        onNodeWithTag("connect-key").performTextInput("different")
        onNodeWithTag("connect-url").performTextReplacement("http://other:8642/p/coding")
        assertEquals(0, keyLength())
    }

    @Test
    fun firstRunDoesNotRestoreDelayedKeyAfterAddressChange() = runComposeUiTest {
        val delayed = CompletableDeferred<String?>()
        val keys = object : ApiKeyStore {
            override suspend fun read(): String? = delayed.await()
            override suspend fun write(key: String?) = Unit
        }
        pump(keys = keys, initialUrl = "http://home:8642")
        onNodeWithTag("connect-url").performTextReplacement("http://other:8642")
        delayed.complete("secret")
        waitForIdle()
        assertEquals(0, keyLength())
    }

    @Test
    fun editorClearsKeyOnBindingChangeAndIgnoresDelayedPrefill() = runComposeUiTest {
        val delayed = CompletableDeferred<String?>()
        setContent {
            AppTheme {
                Box(Modifier.size(390.dp, 844.dp)) {
                    ServerEditorScreen(
                        tester = ServerTester(ServerProbe(apiFactory = { FakeHermesApi(it) })),
                        title = "Edit server",
                        initialName = "Home",
                        initialUrl = "http://home:8642",
                        loadKey = { delayed.await() },
                        onSave = { _, _, _ -> null },
                        onSaved = {},
                        onBack = {},
                    )
                }
            }
        }
        onNodeWithTag("connect-url").performTextReplacement("http://other:8642")
        delayed.complete("secret")
        waitForIdle()
        assertEquals(0, keyLength())
        onNodeWithTag("connect-key").performTextInput("new key")
        onNodeWithTag("connect-url").performTextReplacement("http://other:8642/p/coding")
        assertEquals(0, keyLength())
    }

    private fun ComposeUiTest.keyLength(): Int =
        onNodeWithTag("connect-key").fetchSemanticsNode().config[SemanticsProperties.EditableText].text.length

    @Test
    fun initialStateDashesAndDisabledStartButton() = runComposeUiTest {
        pump()
        onAllNodesWithText("Server reachable").assertCountEquals(1)
        onAllNodesWithText("Agent chat").assertCountEquals(1)
        onAllNodesWithText("Voice on the server").assertCountEquals(1)
        onAllNodesWithText("Start talking").assertCountEquals(1)
        onAllNodesWithText("—").assertCountEquals(3)
        onAllNodesWithText("On-device voice will be used").assertCountEquals(0)
        onNodeWithTag("connect-start").assertIsNotEnabled()
    }

    @Test
    fun successfulConnectShowsResultsAndEnablesStart() = runComposeUiTest {
        val rig = pump()
        test("192.168.1.10:8642")

        onAllNodesWithText("Yes").assertCountEquals(1)
        onAllNodesWithText("Streaming").assertCountEquals(1)
        onAllNodesWithText("Not found").assertCountEquals(1)
        onAllNodesWithText("On-device voice will be used").assertCountEquals(1)
        onAllNodesWithText("Choose models").assertCountEquals(1)
        onNodeWithTag("connect-start").assertIsEnabled()

        // Editing the URL makes the result stale.
        onNodeWithTag("connect-url").performTextReplacement("192.168.1.11:8642")
        waitForIdle()
        onNodeWithTag("connect-start").assertIsNotEnabled()

        onNodeWithTag("connect-url").performTextReplacement("192.168.1.10:8642")
        waitForIdle()
        onNodeWithTag("connect-start").assertIsNotEnabled()
        onNodeWithTag("connect-test").performClick()
        waitForIdle()
        onNodeWithTag("connect-start").performClick()
        assertEquals(1, rig.connected)

        onNodeWithTag("connect-choose-models").performScrollTo().performClick()
        assertEquals(1, rig.models)
    }

    @Test
    fun nativeVoiceShowsTheAmberOutcome() = runComposeUiTest {
        pump(build = { FakeHermesApi(it, caps = nativeVoiceCaps) })
        test("http://h:1")
        onAllNodesWithText("Available").assertCountEquals(1)
        onAllNodesWithText("Hermes native voice is available").assertCountEquals(1)
        onAllNodesWithText("Choose models").assertCountEquals(0)
    }

    @Test
    fun failureShowsTheErrorBoxAndKeepsStartDisabled() = runComposeUiTest {
        pump(build = { FakeHermesApi(it, authError = HermesUnauthorized()) })
        test("http://h:1", key = "wrong")
        onAllNodesWithText("The server rejected the API key.").assertCountEquals(1)
        onAllNodesWithText("Key rejected").assertCountEquals(1)
        onAllNodesWithText("Yes").assertCountEquals(1)
        onNodeWithTag("connect-start").assertIsNotEnabled()
    }

    @Test
    fun unreachableServerShowsNo() = runComposeUiTest {
        pump(build = { FakeHermesApi(it, healthError = HermesUnreachable()) })
        test("http://h:1")
        onAllNodesWithText("No").assertCountEquals(1)
        onNode(hasText("Could not reach the server", substring = true)).assertExists()
    }

    @Test
    fun storedKeyPrefillsTheObscuredField() = runComposeUiTest {
        pump(keys = MemoryApiKeyStore("abc"), initialUrl = "http://h:1")
        val field = onNodeWithTag("connect-key")
        field.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        // The field shows bullets, not the key; the three characters of "abc" were prefilled.
        val shown = field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        assertEquals(3, shown.length)
        // The prefilled key counts as the tested one: a connect with it needs no re-typing.
        onNodeWithTag("connect-test").performClick()
        waitForIdle()
        onNodeWithTag("connect-start").assertIsEnabled()
    }
}
