package dev.hermesvoice.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.hermesvoice.connection.ConnectionController
import dev.hermesvoice.phonetools.PhoneTools
import dev.hermesvoice.phonetools.PhoneToolsStatus
import dev.hermesvoice.phonetools.ScheduledEntry
import dev.hermesvoice.settings.AppSettings
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.testing.FakeHermesApi
import dev.hermesvoice.testing.MemoryApiKeyStore
import dev.hermesvoice.testing.MemorySettingsStore
import dev.hermesvoice.ui.theme.AppTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class FakePhoneTools(initial: PhoneToolsStatus = PhoneToolsStatus()) : PhoneTools {
    override val status = MutableStateFlow(initial)
    var copies = 0
    var keys = 0

    override fun refresh() {}

    override suspend fun setEnabled(enabled: Boolean) {
        status.value = status.value.copy(enabled = enabled, running = enabled)
    }

    override fun newKey() {
        keys++
        status.value = status.value.copy(accessKey = "key-$keys")
    }

    override fun cancel(id: String) {
        status.value = status.value.copy(items = status.value.items.filter { it.id != id })
    }

    override fun copySetup() {
        copies++
    }
}

@OptIn(ExperimentalTestApi::class)
class PhoneToolsSectionTest {
    private val on = PhoneToolsStatus(
        enabled = true,
        running = true,
        addresses = listOf("192.168.1.20"),
        accessKey = "secret-key",
    )
    private val gym = ScheduledEntry("a1", isAlarm = true, text = "Gym", whenText = "Sun 22 Nov, 07:30", repeatDays = listOf(1, 3))
    private val call = ScheduledEntry("r1", isAlarm = false, text = "Call the bank", whenText = "Sat 21 Nov, 16:00")

    private fun ComposeUiTest.pump(tools: PhoneTools?) {
        val settings = SettingsController(AppSettings(), MemorySettingsStore())
        val connection = ConnectionController(settings, MemoryApiKeyStore()) { FakeHermesApi(it) }
        setContent {
            AppTheme {
                Box(Modifier.size(390.dp, 844.dp)) {
                    SettingsScreen(
                        settings = settings,
                        connection = connection,
                        companionSpec = null,
                        onChangeServer = {},
                        phoneTools = tools,
                    )
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun leftOutWhereThePhoneSideDoesNotExist() = runComposeUiTest {
        pump(null)
        onNodeWithText("Hermes on this phone").assertDoesNotExist()
        onNodeWithTag("switch-phone-tools").assertDoesNotExist()
    }

    @Test
    fun switchingOnShowsWhereToConnectAndWhatIsWaiting() = runComposeUiTest {
        val tools = FakePhoneTools(PhoneToolsStatus(addresses = listOf("192.168.1.20")))
        pump(tools)
        onNodeWithTag("row-connect-hermes").assertDoesNotExist()
        onNodeWithTag("switch-phone-tools").performScrollTo().assertIsOff().performClick()
        waitForIdle()
        assertTrue(tools.status.value.enabled)
        onNodeWithTag("switch-phone-tools").assertIsOn()
        onNodeWithText("192.168.1.20:8765", useUnmergedTree = true).assertExists()
        onNodeWithText("Nothing yet", useUnmergedTree = true).assertExists()
    }

    @Test
    fun saysWhyTheServerIsNotRunning() = runComposeUiTest {
        pump(FakePhoneTools(on.copy(running = false, error = "Port 8765 is in use")))
        onNodeWithText("Port 8765 is in use", useUnmergedTree = true).assertExists()
    }

    @Test
    fun saysWhenNotificationsAreOff() = runComposeUiTest {
        pump(FakePhoneTools(on.copy(notificationsAllowed = false)))
        onNodeWithText("Notifications are off, so nothing can be shown", useUnmergedTree = true).assertExists()
    }

    @Test
    fun connectSheetHidesTheKeyAndCopiesThroughThePhone() = runComposeUiTest {
        val tools = FakePhoneTools(on)
        pump(tools)
        onNodeWithTag("row-connect-hermes").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("hermes-config").assertTextEquals(on.hermesConfig(revealKey = false))
        assertFalse(on.hermesConfig(revealKey = false).contains("secret-key"))
        assertTrue(on.hermesConfig(revealKey = true).contains("Bearer secret-key"))
        onNodeWithTag("copy-setup").performClick()
        waitForIdle()
        assertEquals(1, tools.copies)
        onNodeWithText("Copied", useUnmergedTree = true).assertExists()
        onNodeWithTag("new-key").performClick()
        waitForIdle()
        assertEquals("key-1", tools.status.value.accessKey)
        onNodeWithText("Copy setup", useUnmergedTree = true).assertExists()
    }

    @Test
    fun countFollowsWhatHermesSchedulesWhileOpen() = runComposeUiTest {
        val tools = FakePhoneTools(on)
        pump(tools)
        onNodeWithText("Nothing yet", useUnmergedTree = true).assertExists()
        tools.status.value = on.copy(items = listOf(call, gym))
        waitForIdle()
        onNodeWithText("2 waiting", useUnmergedTree = true).assertExists()
    }

    @Test
    fun scheduledSheetListsAndCancels() = runComposeUiTest {
        val tools = FakePhoneTools(on.copy(items = listOf(call, gym)))
        pump(tools)
        onNodeWithTag("row-scheduled").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Reminder · Sat 21 Nov, 16:00", useUnmergedTree = true).assertExists()
        onNodeWithText("Alarm · Sun 22 Nov, 07:30 · every Mon, Wed", useUnmergedTree = true).assertExists()
        onNodeWithTag("cancel-r1").performClick()
        waitForIdle()
        assertEquals(listOf("a1"), tools.status.value.items.map { it.id })
        onNodeWithText("Call the bank", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun repeatingEveryDayReadsAsEveryDay() {
        assertEquals(
            "Alarm · Mon 23 Nov, 06:00 · every day",
            itemWhen(gym.copy(whenText = "Mon 23 Nov, 06:00", repeatDays = (1..7).toList())),
        )
    }

    @Test
    fun configFallsBackToAPlaceholderWithoutAnAddress() {
        assertTrue(PhoneToolsStatus().hermesConfig(revealKey = false).contains("http://<phone-address>:8765/mcp"))
    }
}
