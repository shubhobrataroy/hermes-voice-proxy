package dev.hermesvoice.hermes

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Shared data types for talking to a Hermes Agent API server. */

/** Where the server is and how to authenticate. */
data class HermesEndpoint(
    /** Root URL or a canonical `/p/<profile>` URL, with no trailing slash. */
    val baseUrl: String,
    /** Bearer key; null or empty means "send no Authorization header". */
    val apiKey: String? = null,
)

/** Parsed `GET /v1/capabilities` -> `features`. */
data class HermesCapabilities(
    /** `features.audio_api`: server can do speech in/out over HTTP. */
    val audioApi: Boolean,
    /** `features.realtime_voice`: server has a realtime voice model. */
    val realtimeVoice: Boolean,
    /** True when the server can stream chat replies (SSE). */
    val chatStreaming: Boolean,
    val runStop: Boolean,
    val runSteer: Boolean,
    /** The whole decoded capabilities document, for diagnostics. */
    val raw: JsonObject = JsonObject(emptyMap()),
) {
    /** Whether a Hermes-side voice route exists at all. */
    val hasNativeVoice: Boolean get() = audioApi || realtimeVoice

    companion object {
        /** Tolerant parser: missing keys are `false`. */
        fun fromJson(json: JsonObject): HermesCapabilities {
            val features = json["features"] as? JsonObject ?: JsonObject(emptyMap())

            fun flag(k: String): Boolean {
                val v = features[k] as? JsonPrimitive ?: return false
                return !v.isString && v.content == "true"
            }
            return HermesCapabilities(
                audioApi = flag("audio_api"),
                realtimeVoice = flag("realtime_voice"),
                chatStreaming = flag("session_chat_streaming") ||
                    flag("chat_completions_streaming") ||
                    flag("streaming"),
                runStop = flag("run_stop"),
                runSteer = flag("run_steer"),
                raw = json,
            )
        }
    }
}

/** One message of a chat turn as sent to the server. */
data class ChatTurnMessage(
    /** `user` | `assistant` | `system`. */
    val role: String,
    val content: String,
)

/** Events produced while one chat turn streams back. */
sealed interface ChatStreamEvent

/**
 * Response headers arrived. [sessionId] is `X-Hermes-Session-Id` (may be null
 * on servers that do not send it). Always the first event of a stream.
 */
data class ChatStreamOpened(val sessionId: String? = null) : ChatStreamEvent

/** A piece of assistant text. */
data class ChatTextDelta(val text: String) : ChatStreamEvent

/** The agent started/finished using a tool (`hermes.tool.progress` frames). */
data class ChatToolProgress(
    val toolName: String,
    /** Free-form server status such as `started` / `completed` / `failed`. */
    val status: String? = null,
    val preview: String? = null,
) : ChatStreamEvent

/**
 * A piece of the model's reasoning (`delta.reasoning_content`). Not part of
 * the answer; only sent by models and servers that expose it.
 */
data class ChatReasoningDelta(val text: String) : ChatStreamEvent

/**
 * The server explains why the stream is quiet (`hermes.status` frames):
 * waiting for a provider, retrying, switching model.
 */
data class ChatStatus(val kind: String, val text: String) : ChatStreamEvent

/** A `: keepalive` comment line arrived: the server is alive and working. */
data object ChatKeepAlive : ChatStreamEvent

/** The turn ended normally (`data: [DONE]`). Always the last event. */
data class ChatStreamDone(val finishReason: String? = null) : ChatStreamEvent

/** Errors surfaced by [HermesApi] implementations. */
sealed class HermesException(override val message: String) : Exception(message) {
    override fun toString(): String = "${this::class.simpleName}: $message"
}

/** HTTP 401/403: key missing or wrong. */
class HermesUnauthorized(
    message: String = "The server rejected the API key.",
) : HermesException(message)

/** DNS failure, refused connection, TLS failure, connect timeout. */
class HermesUnreachable(
    message: String = "Could not reach the server.",
) : HermesException(message)

/** No bytes (not even keepalives) for longer than the idle timeout. */
class HermesTimeout(
    message: String = "The server stopped responding.",
) : HermesException(message)

/** Any other non-2xx status. */
class HermesHttpError(
    val statusCode: Int,
    message: String? = null,
) : HermesException(message ?: "Server returned HTTP $statusCode.")

/** The server answered but the body was not what the API promises. */
class HermesProtocolError(
    message: String = "Unexpected response from server.",
) : HermesException(message)
