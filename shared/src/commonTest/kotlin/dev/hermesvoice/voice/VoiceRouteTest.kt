package dev.hermesvoice.voice

import dev.hermesvoice.hermes.HermesCapabilities
import dev.hermesvoice.settings.VoiceRoutePreference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class VoiceRouteTest {
    private val none = HermesCapabilities(
        audioApi = false,
        realtimeVoice = false,
        chatStreaming = true,
        runStop = true,
        runSteer = true,
    )
    private val voice = HermesCapabilities(
        audioApi = false,
        realtimeVoice = true,
        chatStreaming = true,
        runStop = true,
        runSteer = true,
    )

    @Test
    fun automaticFollowsTheCapabilityFlags() {
        assertEquals(ActiveVoiceRoute.onDevice, resolveVoiceRoute(VoiceRoutePreference.automatic, none))
        assertEquals(ActiveVoiceRoute.hermesNative, resolveVoiceRoute(VoiceRoutePreference.automatic, voice))
        assertEquals(ActiveVoiceRoute.onDevice, resolveVoiceRoute(VoiceRoutePreference.automatic, null))
    }

    @Test
    fun alwaysOnDeviceIgnoresTheServer() {
        assertEquals(ActiveVoiceRoute.onDevice, resolveVoiceRoute(VoiceRoutePreference.onDevice, voice))
    }

    @Test
    fun alwaysHermesFallsBackToTextOnly() {
        assertEquals(ActiveVoiceRoute.textOnly, resolveVoiceRoute(VoiceRoutePreference.hermes, none))
        assertEquals(ActiveVoiceRoute.hermesNative, resolveVoiceRoute(VoiceRoutePreference.hermes, voice))
    }

    @Test
    fun capabilitiesParseFromTheServerDocument() {
        val caps = HermesCapabilities.fromJson(
            Json.parseToJsonElement(
                """{"features":{"audio_api":true,"realtime_voice":false,""" +
                    """"session_chat_streaming":true,"run_stop":true}}""",
            ).jsonObject,
        )
        assertTrue(caps.audioApi)
        assertTrue(caps.hasNativeVoice)
        assertTrue(caps.chatStreaming)
        assertFalse(caps.runSteer)
    }

    @Test
    fun capabilitiesAreTolerantOfMissingAndWronglyTypedFeatures() {
        val empty = HermesCapabilities.fromJson(Json.parseToJsonElement("{}").jsonObject)
        assertFalse(empty.hasNativeVoice)
        assertFalse(empty.chatStreaming)
        val notAMap = HermesCapabilities.fromJson(Json.parseToJsonElement("""{"features":[1]}""").jsonObject)
        assertFalse(notAMap.audioApi)
        val strings = HermesCapabilities.fromJson(
            Json.parseToJsonElement("""{"features":{"audio_api":"true","streaming":true}}""").jsonObject,
        )
        assertFalse(strings.audioApi)
        assertTrue(strings.chatStreaming)
    }
}
