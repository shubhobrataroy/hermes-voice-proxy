package dev.hermesvoice.chat

import dev.hermesvoice.hermes.ChatStreamDone
import dev.hermesvoice.hermes.ChatStreamOpened
import dev.hermesvoice.hermes.ChatTextDelta
import dev.hermesvoice.hermes.ChatTurnMessage
import dev.hermesvoice.hermes.HermesProtocolError
import dev.hermesvoice.settings.AppSettings
import dev.hermesvoice.settings.ServerMode
import dev.hermesvoice.settings.VoiceRoutePreference
import dev.hermesvoice.testing.FakeCompanionModel
import dev.hermesvoice.voice.ActiveVoiceRoute
import dev.hermesvoice.voice.resolveVoiceRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest

class OnDeviceAgentTest {
    @Test
    fun theOnDeviceModelAnswersAsAStream() = runTest {
        val model = FakeCompanionModel(respond = { flowOf("Hello", " there.") })
        val api = OnDeviceHermesApi(model = { model })
        val events = api.streamChat(listOf(ChatTurnMessage("user", "Hi"))).toList()
        assertEquals(
            listOf(ChatStreamOpened(null), ChatTextDelta("Hello"), ChatTextDelta(" there."), ChatStreamDone("stop")),
            events,
        )
        assertTrue(model.requests.single().prompt.endsWith("User: Hi\nAssistant:"))
    }

    @Test
    fun withoutAModelTheTurnSaysWhatToDo() = runTest {
        val api = OnDeviceHermesApi(model = { null })
        val error = assertFailsWith<HermesProtocolError> { api.streamChat(listOf(ChatTurnMessage("user", "Hi"))).toList() }
        assertEquals(NO_ON_DEVICE_MODEL_MESSAGE, error.message)
    }

    @Test
    fun aModelThatCannotLoadSaysTheSame() = runTest {
        val model = FakeCompanionModel().apply { ready = false }
        val error = assertFailsWith<HermesProtocolError> {
            OnDeviceHermesApi(model = { model }).streamChat(listOf(ChatTurnMessage("user", "Hi"))).toList()
        }
        assertEquals(NO_ON_DEVICE_MODEL_MESSAGE, error.message)
    }

    @Test
    fun thePromptKeepsRecentTurnsAndDropsGatewayNotes() {
        val messages = listOf(ChatTurnMessage("system", "gateway note")) +
            (1..10).map { ChatTurnMessage(if (it % 2 == 1) "user" else "assistant", "m$it") }
        val request = onDeviceRequest(messages, turns = 4)
        assertFalse("gateway note" in request.prompt)
        assertFalse("m6\n" in request.prompt)
        assertTrue(request.prompt.startsWith("User: m7\n"))
        assertTrue(request.system!!.contains("on this phone"))
    }

    @Test
    fun phoneOnlyIsSavedAndRoutesEverythingToThePhone() {
        val s = AppSettings(serverMode = ServerMode.phoneOnly, voiceRoute = VoiceRoutePreference.hermes)
        assertEquals(s, AppSettings.fromJson(s.toJson()))
        assertTrue(s.phoneOnly)
        assertEquals(ServerMode.server, AppSettings.fromJson(AppSettings().toJson()).serverMode)
        assertEquals(ActiveVoiceRoute.onDevice, resolveVoiceRoute(VoiceRoutePreference.hermes, null, phoneOnly = true))
        assertEquals(ActiveVoiceRoute.textOnly, resolveVoiceRoute(VoiceRoutePreference.hermes, null, phoneOnly = false))
    }
}
