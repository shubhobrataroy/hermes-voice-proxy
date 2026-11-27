package dev.hermesvoice.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.hermesvoice.chat.ConversationController
import dev.hermesvoice.chat.ConversationState
import dev.hermesvoice.connection.ConnectionStatus
import dev.hermesvoice.connection.ServerConnectionState
import dev.hermesvoice.servers.HermesProfile
import dev.hermesvoice.servers.ServerList
import dev.hermesvoice.servers.ServerProfile
import dev.hermesvoice.testing.FakeHermesApi
import dev.hermesvoice.testing.InMemoryConversationStore
import dev.hermesvoice.ui.chat.ChatScreen
import dev.hermesvoice.ui.servers.ServersActions
import dev.hermesvoice.ui.servers.ServersScreen
import dev.hermesvoice.ui.theme.AppTheme
import dev.hermesvoice.ui.voice.VoiceScreen
import dev.hermesvoice.ui.voice.VoiceScreenActions
import dev.hermesvoice.voice.ActiveVoiceRoute
import dev.hermesvoice.voice.VoiceSessionState
import kotlin.test.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

@OptIn(ExperimentalTestApi::class)
class ProfileNavigationTest {
    @Test
    fun selectionFromBothTabsReturnsToOriginAndUpdatesBothLabels() = runComposeUiTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = FakeHermesApi()
        val conversation = ConversationController(
            initial = ConversationState(),
            api = { api },
            store = InMemoryConversationStore(),
            scope = scope,
        )
        val route = mutableStateOf("")
        val blocked = mutableStateOf(false)
        val failure = mutableStateOf(false)
        val server = ServerProfile(
            "home", "Home", "http://home:8642",
            profiles = listOf(
                HermesProfile(label = "Personal"),
                HermesProfile(route = "coding", label = "Coding"),
            ),
        )
        setContent {
            val current = server.copy(lastProfileRoute = route.value)
            val label = "Home \u00b7 " + current.profile(route.value)!!.label
            AppTheme {
                Box(Modifier.size(390.dp, 1000.dp)) {
                    AppNav(
                        startConnected = true,
                        connect = { _, _ -> },
                        voice = {
                            val nav = LocalAppNavigator.current
                            VoiceScreen(
                                VoiceSessionState(),
                                ActiveVoiceRoute.onDevice,
                                ServerConnectionState(status = ConnectionStatus.connected),
                                VoiceScreenActions({}, {}, {}, nav.openServers, nav.openChat),
                                profileLabel = label,
                            )
                        },
                        chat = {
                            val nav = LocalAppNavigator.current
                            ChatScreen(
                                conversation,
                                onPlayAgain = null,
                                profileLabel = label,
                                onOpenProfiles = nav.openServers,
                            )
                        },
                        models = {},
                        settings = { _, _ -> },
                        servers = { nav ->
                            ServersScreen(
                                list = ServerList(listOf(current), activeId = "home"),
                                health = emptyMap(),
                                found = emptyList(),
                                switchBlocked = blocked.value,
                                actions = ServersActions(
                                    onBack = nav.back,
                                    onSelectProfile = { _, selected ->
                                        if (!failure.value) {
                                            route.value = selected
                                            nav.back()
                                        }
                                    },
                                ),
                                selectionError = if (failure.value) "Could not connect" else null,
                            )
                        },
                    )
                }
            }
        }
        onNodeWithTag("voice-connection-chip").performClick()
        onNodeWithTag("profile-home-coding").performClick()
        onNodeWithTag("voice-connection-chip").assertContentDescriptionEquals("Connection: Home \u00b7 Coding, Connected. Open servers")
        onNodeWithTag("nav-chat").performClick()
        onNodeWithTag("chat-profile").assertTextContains("Coding", substring = true).performClick()
        onNodeWithTag("profile-home-").performClick()
        onNodeWithTag("chat-profile").assertTextContains("Personal", substring = true)
        onNodeWithTag("nav-voice").performClick()
        onNodeWithTag("voice-connection-chip").performClick()
        blocked.value = true
        waitForIdle()
        onNodeWithTag("profile-home-coding").assertIsNotEnabled()
        blocked.value = false
        failure.value = true
        waitForIdle()
        onNodeWithTag("profile-home-coding").performClick()
        onNodeWithTag("profile-selection-error").assertExists()
        onNodeWithTag("servers-back").performClick()
        onNodeWithTag("voice-connection-chip").assertContentDescriptionEquals("Connection: Home \u00b7 Personal, Connected. Open servers")
        conversation.dispose()
        scope.cancel()
    }
}
