package dev.hermesvoice.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

class AppSettingsTest {
    @Test
    fun roundTripsEveryField() {
        val saved = AppSettings(
            serverUrl = "http://10.0.0.2:8642",
            voiceRoute = VoiceRoutePreference.hermes,
            handsFree = false,
            interruptBySpeaking = false,
            keepScreenAwake = true,
            spokenLanguage = "hi-IN",
            sttModelId = "whisper-tiny",
            ttsModelId = "piper-en",
            narrateThinking = false,
            rewriteReplies = false,
        )
        val loaded = AppSettings.fromJson(Json.parseToJsonElement(saved.toJson().toString()).jsonObject)
        assertEquals(saved, loaded)
        assertEquals("http://10.0.0.2:8642", loaded.serverUrl)
        assertEquals(VoiceRoutePreference.hermes, loaded.voiceRoute)
        assertFalse(loaded.handsFree)
        assertFalse(loaded.interruptBySpeaking)
        assertTrue(loaded.keepScreenAwake)
        assertEquals("hi-IN", loaded.spokenLanguage)
    }

    @Test
    fun missingDataGivesDefaults() {
        val s = AppSettings.fromJson(JsonObject(emptyMap()))
        assertNull(s.serverUrl)
        assertEquals(VoiceRoutePreference.automatic, s.voiceRoute)
        assertTrue(s.handsFree)
        assertEquals(AppSettings(), s)
    }

    @Test
    fun wronglyTypedFieldsGiveDefaultsInsteadOfThrowing() {
        val json = Json.parseToJsonElement("""{"handsFree": "yes", "voiceRoute": 7}""").jsonObject
        val s = AppSettings.fromJson(json)
        assertTrue(s.handsFree)
        assertEquals(VoiceRoutePreference.automatic, s.voiceRoute)
    }

    @Test
    fun writesTheStoredKeysAndNullsForUnsetStrings() {
        val json = AppSettings().toJson()
        assertEquals(
            setOf(
                "serverUrl", "voiceRoute", "handsFree", "interruptBySpeaking", "keepScreenAwake",
                "spokenLanguage", "sttModelId", "ttsModelId", "narrateThinking", "rewriteReplies",
                "serverMode",
            ),
            json.keys,
        )
        assertEquals(JsonNull, json["serverUrl"])
        assertEquals("automatic", (json["voiceRoute"] as kotlinx.serialization.json.JsonPrimitive).content)
    }

    @Test
    fun voiceRouteNamesAreTheStoredSpellings() {
        assertEquals(
            listOf("automatic", "onDevice", "hermes"),
            VoiceRoutePreference.entries.map { it.name },
        )
    }
}
