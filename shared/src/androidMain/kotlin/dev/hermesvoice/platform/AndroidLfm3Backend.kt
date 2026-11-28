package dev.hermesvoice.platform

import dev.hermesvoice.lfm3.Lfm3Bridge
import dev.hermesvoice.voice.engines.Lfm3Backend
import dev.hermesvoice.voice.engines.Lfm3Speed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * LFM3 Omni behind [Lfm3Backend]. Each record is the engine's own JSON
 * (snake_case keys) as a map.
 */
class AndroidLfm3Backend(private val bridge: Lfm3Bridge) : Lfm3Backend {
    override suspend fun load(
        bundlePath: String,
        workDir: String,
        speechDir: String?,
        recognition: Boolean,
    ): Map<String, Any?> = lfm3RecordToMap(bridge.load(bundlePath, workDir, speechDir, recognition).json)

    override suspend fun transcribe(pcm16: ByteArray, sampleRate: Int, system: String): Map<String, Any?> =
        lfm3RecordToMap(bridge.transcribe(pcm16, sampleRate, system).json)

    override suspend fun speak(text: String): Map<String, Any?> = lfm3RecordToMap(bridge.speak(text).json)

    override suspend fun speak(text: String, onPlaybackStarted: (() -> Unit)?): Map<String, Any?> =
        lfm3RecordToMap(bridge.speak(text, onPlaybackStarted = onPlaybackStarted).json)

    override fun prefetch(text: String) = bridge.prefetch(text)

    override suspend fun stop() = bridge.stop()

    override suspend fun benchmark(text: String?): Map<String, Any?> =
        lfm3RecordToMap(if (text == null) bridge.benchmark().json else bridge.benchmark(text).json)

    override suspend fun speed(workDir: String): Lfm3Speed? = withContext(Dispatchers.IO) {
        bridge.speed(workDir)?.let { Lfm3Speed(it.rtf, it.depthAccel) }
    }
}

/**
 * The engine's JSON object as a map: nested objects become maps, arrays
 * lists, integers `Long`, other numbers `Double`, `null` stays null.
 */
internal fun lfm3RecordToMap(json: String): Map<String, Any?> =
    (Json.parseToJsonElement(json) as JsonObject).mapValues { it.value.toPlain() }

private fun JsonElement.toPlain(): Any? = when (this) {
    JsonNull -> null
    is JsonObject -> mapValues { it.value.toPlain() }
    is JsonArray -> map { it.toPlain() }
    is JsonPrimitive -> when {
        isString -> content
        content == "true" -> true
        content == "false" -> false
        else -> content.toLongOrNull() ?: content.toDouble()
    }
}
