package dev.hermesvoice.ui.servers

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.hermesvoice.servers.HermesProfile
import dev.hermesvoice.servers.DiscoveredServer
import dev.hermesvoice.servers.ServerCapabilities
import dev.hermesvoice.servers.ServerHealth
import dev.hermesvoice.servers.ServerList
import dev.hermesvoice.servers.ServerProfile
import dev.hermesvoice.servers.ServerStatus
import dev.hermesvoice.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ServersScreenTest {
    @Test
    fun dashboardLoginReportsFailureAndRetainsAddress() = runComposeUiTest {
        val server = ServerProfile("home", "Home", "http://home:8642")
        setContent {
            DashboardLoginDialog(server, { _, _, _ -> false }, {})
        }
        onNodeWithTag("dashboard-user").performTextInput("synthetic")
        onNodeWithTag("dashboard-password").performTextInput("wrong")
        onNodeWithText("Sign in and find").performClick()
        waitForIdle()
        onNodeWithText("Could not sign in or read profiles. Check the dashboard address and login.").assertExists()
    }

    @Test
    fun recoveringTheSavedLoginOnlyRequiresTheDashboardAddress() = runComposeUiTest {
        val server = ServerProfile("home", "Home", "http://home:8642")
        var confirmedAddress: String? = null
        setContent {
            DashboardLoginDialog(
                server = server,
                discover = { _, _, _ -> error("Expected the saved login") },
                onDismiss = {},
                useSavedLogin = { confirmedAddress = it; false },
            )
        }
        onNodeWithTag("dashboard-user").assertDoesNotExist()
        onNodeWithTag("dashboard-password").assertDoesNotExist()
        onNodeWithText("Use saved login").assertIsNotEnabled()
        onNodeWithTag("dashboard-url").performTextInput("https://dashboard.example.test")
        onNodeWithText("Use saved login").performClick()
        runOnIdle { assertEquals("https://dashboard.example.test", confirmedAddress) }
        onNodeWithText("Could not use the saved login at this address.").assertExists()
        onNodeWithText("Use a different login").performClick()
        onNodeWithTag("dashboard-user").assertExists()
        onNodeWithTag("dashboard-password").assertExists()
    }

    private val home = ServerProfile("home", "Home lab", "http://192.168.1.10:8642")
    private val office = ServerProfile("office", "Office", "http://10.0.0.42:8642")
    private val cloud = ServerProfile("cloud", "Cloud", "https://hermes.example.com", hasApiKey = true)
    private val laptop = ServerProfile("laptop", "Old laptop", "http://192.168.1.33:8642")
    private val list = ServerList(listOf(home, office, cloud, laptop), activeId = "home")
    private val health = mapOf(
        "home" to ServerHealth(ServerStatus.online, ServerCapabilities(true, true, false), pingMs = 38),
        "office" to ServerHealth(ServerStatus.online, ServerCapabilities(true, true, true), pingMs = 12),
        "cloud" to ServerHealth(ServerStatus.needsKey),
        "laptop" to ServerHealth(ServerStatus.offline),
    )

    private val calls = mutableListOf<String>()
    private val actions = ServersActions(
        onBack = { calls += "back" },
        onRefresh = { calls += "refresh" },
        onSelect = { calls += "select:$it" },
        onTest = { calls += "test:$it" },
        onEdit = { calls += "edit:$it" },
        onRename = { id, name -> calls += "rename:$id:$name" },
        onRemove = { calls += "remove:$it" },
        onAdd = { calls += "add:${it?.name}" },
        onAutoSwitch = { calls += "auto:$it" },
        onOpenProfiles = { id -> calls += "profiles:$id" },
    )

    private fun ComposeUiTest.pump(
        found: List<DiscoveredServer> = emptyList(),
        blocked: Boolean = false,
        servers: ServerList = list,
    ) {
        setContent {
            AppTheme {
                Box(Modifier.size(390.dp, 1400.dp)) {
                    ServersScreen(servers, health, found, blocked, actions)
                }
            }
        }
        waitForIdle()
    }

    private val isRadio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    @Test
    fun connectingDisablesBack() = runComposeUiTest {
        val server = home.copy(profiles = listOf(HermesProfile(route = "coding", label = "Coding")))
        setContent {
            AppTheme {
                Box(Modifier.size(390.dp, 1400.dp)) {
                    ServersScreen(
                        ServerList(listOf(server), activeId = server.id),
                        health,
                        emptyList(),
                        switchBlocked = true,
                        actions = actions,
                        connecting = true,
                    )
                }
            }
        }
        onNodeWithTag("profile-connecting").assertExists()
        onNodeWithTag("servers-back").assertIsNotEnabled()
    }

    @Test
    fun showsProfileCountAndOpensManagementForTheSelectedServer() = runComposeUiTest {
        val server = home.copy(profiles = listOf(HermesProfile(), HermesProfile(route = "coding", label = "Coding")))
        pump(blocked = true, servers = ServerList(listOf(server), activeId = server.id))
        onNodeWithText("2 profiles").assertExists()
        onNodeWithTag("server-profiles-home").assertIsEnabled().performClick()
        assertEquals(listOf("profiles:home"), calls)
    }

    @Test
    fun showsTheServerInUseExpandedWithWhatItCanDo() = runComposeUiTest {
        pump()
        onNodeWithText("Servers").assertExists()
        onNodeWithText("Pick which Hermes this phone talks to.").assertExists()
        onNodeWithTag("server-in-use").assertExists()
        onNodeWithTag("server-radio-home").assert(isRadio).assertIsSelected()
        onNodeWithContentDescription("Home lab, in use").assertExists()
        onNodeWithText("Agent chat").assertExists()
        onNodeWithText("Streaming").assertExists()
        onNodeWithText("Voice on phone").assertExists()
        onNodeWithText("38 ms").assertExists()
        onNodeWithContentDescription("Home lab, 192.168.1.10:8642").assertExists()
    }

    @Test
    fun otherServersShowTheirStatus() = runComposeUiTest {
        pump()
        onNodeWithText("Online · has voice").assertExists()
        onNodeWithText("Needs key").assertExists()
        onNodeWithText("Offline").assertExists()
        onNodeWithTag("server-radio-office").assert(isRadio).assertIsNotSelected().assertIsEnabled()
        onNodeWithContentDescription("Use Office").assertExists()
        onNodeWithTag("server-radio-laptop").assertIsNotEnabled()
        onNodeWithContentDescription("Old laptop, offline").assertExists()
    }

    @Test
    fun pickingAServerSelectsItAndOneThatNeedsAKeyOpensEdit() = runComposeUiTest {
        pump()
        onNodeWithTag("server-radio-office").performClick()
        onNodeWithTag("server-radio-cloud").performScrollTo().performClick()
        waitForIdle()
        assertEquals(listOf("select:office", "edit:cloud"), calls)
    }

    @Test
    fun aRunningTurnDisablesTheRadiosAndSaysWhy() = runComposeUiTest {
        pump(blocked = true)
        onNodeWithTag("servers-blocked").assertExists()
        onNodeWithTag("server-radio-office").assertIsNotEnabled()
        onNodeWithTag("server-radio-home").assertIsNotEnabled()
        onNodeWithTag("server-radio-office").performClick()
        waitForIdle()
        assertEquals(emptyList(), calls)
    }

    @Test
    fun theOptionsMenuOffersUseEditTestRenameRemove() = runComposeUiTest {
        pump()
        onNodeWithContentDescription("Options for Office").performClick()
        waitForIdle()
        for (tag in listOf("menu-use", "menu-edit", "menu-test", "menu-rename", "menu-remove")) {
            onNodeWithTag(tag, useUnmergedTree = true).assertExists()
        }
        onNodeWithTag("menu-test", useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(listOf("test:office"), calls)
    }

    @Test
    fun removeAsksFirst() = runComposeUiTest {
        pump()
        onNodeWithTag("server-remove-home").performClick()
        waitForIdle()
        onNodeWithText("Remove Home lab?").assertExists()
        assertEquals(emptyList(), calls)
        onNodeWithTag("confirm-remove").performClick()
        waitForIdle()
        assertEquals(listOf("remove:home"), calls)
    }

    @Test
    fun activeCardButtons() = runComposeUiTest {
        pump()
        onNodeWithTag("server-test-home").performClick()
        onNodeWithTag("server-edit-home").performClick()
        onNodeWithTag("servers-refresh").performClick()
        onNodeWithTag("servers-back").performClick()
        onNodeWithTag("servers-add").performClick()
        waitForIdle()
        assertEquals(listOf("test:home", "edit:home", "refresh", "back", "add:null"), calls)
        onNodeWithContentDescription("Check all servers again").assertExists()
    }

    @Test
    fun foundSectionOnlyWhenSomethingIsFound() = runComposeUiTest {
        var found by mutableStateOf(emptyList<DiscoveredServer>())
        setContent {
            AppTheme {
                Box(Modifier.size(390.dp, 1400.dp)) { ServersScreen(list, health, found, false, actions) }
            }
        }
        waitForIdle()
        onAllNodesWithTag("servers-found").assertCountEquals(0)
        found = listOf(DiscoveredServer("hermes-pi", "http://192.168.1.20:8642"))
        waitForIdle()
        onNodeWithText("Found on this Wi‑Fi").assertExists()
        onNodeWithContentDescription("Add hermes-pi").performScrollTo().performClick()
        waitForIdle()
        assertEquals(listOf("add:hermes-pi"), calls)
    }

    @Test
    fun autoSwitchIsARealSwitch() = runComposeUiTest {
        var servers by mutableStateOf(list)
        val toggling = ServersActions(onAutoSwitch = { on -> servers = servers.copy(autoSwitch = on) })
        setContent {
            AppTheme {
                Box(Modifier.size(390.dp, 1400.dp)) { ServersScreen(servers, health, emptyList(), false, toggling) }
            }
        }
        waitForIdle()
        onNodeWithTag("servers-auto-switch").performScrollTo().assertIsOff().performClick()
        waitForIdle()
        onNodeWithTag("servers-auto-switch").assertIsOn()
    }

    @Test
    fun touchTargetsAreAtLeast44dp() = runComposeUiTest {
        pump(found = listOf(DiscoveredServer("hermes-pi", "http://192.168.1.20:8642")))
        val tags = listOf(
            "servers-back", "servers-refresh", "server-radio-home", "server-radio-office",
            "server-options-office", "server-test-home", "server-edit-home", "server-remove-home",
            "found-add-hermes-pi", "servers-auto-switch", "servers-add",
        )
        for (tag in tags) {
            onNodeWithTag(tag).assertHeightIsAtLeast(44.dp)
        }
        for (tag in listOf("servers-back", "server-radio-office", "server-options-office")) {
            onNodeWithTag(tag).assertWidthIsAtLeast(44.dp)
        }
    }

    @Test
    fun emptyListSaysHowToStart() = runComposeUiTest {
        pump(servers = ServerList())
        onNodeWithTag("servers-empty").assertExists()
        onNodeWithTag("servers-add").assertExists()
    }
}
