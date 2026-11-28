package dev.hermesvoice.ui.connect

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.hermesvoice.connection.ServerProbe
import dev.hermesvoice.connection.ServerTester
import dev.hermesvoice.hermes.HermesApiFactory
import dev.hermesvoice.hermes.HermesUnauthorized
import dev.hermesvoice.testing.FakeHermesApi
import dev.hermesvoice.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ServerEditorScreenTest {
    private val saved = mutableListOf<Triple<String, String, String>>()
    private var done = 0

    private fun ComposeUiTest.pump(
        name: String = "",
        url: String = "",
        key: String? = null,
        build: HermesApiFactory = { FakeHermesApi(it) },
        problem: String? = null,
    ) {
        val tester = ServerTester(ServerProbe(build, log = {}))
        setContent {
            AppTheme {
                Box(Modifier.size(390.dp, 1000.dp)) {
                    ServerEditorScreen(
                        tester = tester,
                        title = "Add a server",
                        initialName = name,
                        initialUrl = url,
                        loadKey = { key },
                        onSave = { n, u, k ->
                            saved += Triple(n, u, k)
                            problem
                        },
                        onSaved = { done++ },
                        onBack = {},
                    )
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun prefilledFromAFoundServerAndSaved() = runComposeUiTest {
        pump(name = "hermes-pi", url = "http://192.168.1.20:8642")
        onNodeWithTag("editor-name").assertTextContains("hermes-pi")
        onNodeWithTag("connect-key").performTextInput("k1")
        onNodeWithTag("editor-save").performClick()
        waitForIdle()
        assertEquals(listOf(Triple("hermes-pi", "http://192.168.1.20:8642", "k1")), saved)
        assertEquals(1, done)
    }

    @Test
    fun saveNeedsAValidAddressAndShowsAnError() = runComposeUiTest {
        pump(problem = "Nope")
        onNodeWithTag("editor-save").assertIsNotEnabled()
        onNodeWithTag("connect-url").performTextInput("10.0.0.42:8642")
        onNodeWithTag("editor-save").assertIsEnabled().performClick()
        waitForIdle()
        onNodeWithTag("editor-error").assertTextContains("Nope")
        assertEquals(0, done)
    }

    @Test
    fun testingShowsTheResultWithoutTheChooseModelsLink() = runComposeUiTest {
        pump(url = "http://h:1", build = { FakeHermesApi(it, authError = HermesUnauthorized()) })
        onNodeWithTag("connect-test").performClick()
        waitForIdle()
        onNodeWithTag("check-chat").assertExists()
        onAllNodesWithText("Key required").assertCountEquals(1)
        onAllNodesWithText("Choose models").assertCountEquals(0)
    }

    @Test
    fun editingLoadsTheStoredKey() = runComposeUiTest {
        pump(name = "Home", url = "http://h:1", key = "stored")
        onNodeWithTag("editor-save").performClick()
        waitForIdle()
        assertEquals("stored", saved.single().third)
    }
}
