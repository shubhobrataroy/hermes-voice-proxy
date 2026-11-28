package dev.hermesvoice.settings

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The user's choice on the Settings screen ("Voice route"). */
enum class VoiceRoutePreference {
    /** Hermes voice when the server has it, on-device otherwise. */
    automatic,

    /** Audio never leaves the phone; only text is sent. */
    onDevice,

    /** Hermes voice only; fall back to text chat if the server has none. */
    hermes,
}

/** Whether the app talks to a Hermes server or answers on the phone. */
enum class ServerMode {
    /** Turns go to the active Hermes server. */
    server,

    /**
     * "No server — use this phone only" (onboarding): turns are answered by the on-device model,
     * there is no remote tier, and the app does not try to reach a server. Connecting a server
     * switches back to [server].
     */
    phoneOnly,
}

/**
 * Everything persisted in plain preferences. The API key is NOT here; it
 * lives in [ApiKeyStore] (secure storage).
 */
data class AppSettings(
    /**
     * Normalised base URL such as `http://192.168.20.166:8642`, or null when
     * the user has never connected.
     */
    val serverUrl: String? = null,
    val voiceRoute: VoiceRoutePreference = VoiceRoutePreference.automatic,
    /** After Hermes finishes speaking, start listening again automatically. */
    val handsFree: Boolean = true,
    /**
     * Talking over Hermes stops the reply (not implemented in milestone 1;
     * tap-to-interrupt always works).
     */
    val interruptBySpeaking: Boolean = true,
    /** Hold a wakelock while a voice session is active. */
    val keepScreenAwake: Boolean = false,
    /** BCP-47 tag such as `en-US`, or null for "Auto-detect" (system default). */
    val spokenLanguage: String? = null,
    /**
     * Catalogue id of the downloaded model used for speech recognition, or
     * null for the phone's built-in recogniser.
     */
    val sttModelId: String? = null,
    /**
     * Catalogue id of the downloaded voice, or null for the phone's built-in
     * text-to-speech.
     */
    val ttsModelId: String? = null,
    /** While Hermes is working, say short holding lines and what it is doing. */
    val narrateThinking: Boolean = true,
    /**
     * Let the on-device language model (when one is installed) word the
     * spoken updates and rewrite Hermes's replies for listening. Off: replies
     * are read as written and the updates are stock lines.
     */
    val rewriteReplies: Boolean = true,
    val serverMode: ServerMode = ServerMode.server,
) {
    val phoneOnly: Boolean get() = serverMode == ServerMode.phoneOnly

    fun toJson(): JsonObject = JsonObject(
        mapOf(
            "serverUrl" to jsonString(serverUrl),
            "voiceRoute" to JsonPrimitive(voiceRoute.name),
            "handsFree" to JsonPrimitive(handsFree),
            "interruptBySpeaking" to JsonPrimitive(interruptBySpeaking),
            "keepScreenAwake" to JsonPrimitive(keepScreenAwake),
            "spokenLanguage" to jsonString(spokenLanguage),
            "sttModelId" to jsonString(sttModelId),
            "ttsModelId" to jsonString(ttsModelId),
            "narrateThinking" to JsonPrimitive(narrateThinking),
            "rewriteReplies" to JsonPrimitive(rewriteReplies),
            "serverMode" to JsonPrimitive(serverMode.name),
        ),
    )

    companion object {
        /** Tolerant parser: missing or wrongly typed fields fall back to defaults. */
        fun fromJson(json: JsonObject): AppSettings = AppSettings(
            serverUrl = json.stringOrNull("serverUrl"),
            voiceRoute = VoiceRoutePreference.entries.firstOrNull { it.name == json.stringOrNull("voiceRoute") }
                ?: VoiceRoutePreference.automatic,
            handsFree = json.boolOrNull("handsFree") ?: true,
            interruptBySpeaking = json.boolOrNull("interruptBySpeaking") ?: true,
            keepScreenAwake = json.boolOrNull("keepScreenAwake") ?: false,
            spokenLanguage = json.stringOrNull("spokenLanguage"),
            sttModelId = json.stringOrNull("sttModelId"),
            ttsModelId = json.stringOrNull("ttsModelId"),
            narrateThinking = json.boolOrNull("narrateThinking") ?: true,
            rewriteReplies = json.boolOrNull("rewriteReplies") ?: true,
            serverMode = ServerMode.entries.firstOrNull { it.name == json.stringOrNull("serverMode") }
                ?: ServerMode.server,
        )
    }
}

private fun jsonString(value: String?) = if (value == null) JsonNull else JsonPrimitive(value)

private fun JsonObject.stringOrNull(key: String): String? {
    val v = this[key] as? JsonPrimitive ?: return null
    return if (v.isString) v.content else null
}

private fun JsonObject.boolOrNull(key: String): Boolean? {
    val v = this[key] as? JsonPrimitive ?: return null
    if (v.isString) return null
    return when (v.content) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

/** Plain-preferences persistence for [AppSettings]. */
interface SettingsStore {
    suspend fun load(): AppSettings

    suspend fun save(settings: AppSettings)
}

/** Secure persistence for the Hermes API key. */
interface ApiKeyStore {
    suspend fun read(): String?

    /** Null or empty deletes the stored key. */
    suspend fun write(key: String?)
}
