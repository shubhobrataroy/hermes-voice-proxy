package dev.hermesvoice.chat

import dev.hermesvoice.chat.a2ui.ReplySurface
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class MessageRole { user, assistant, tool }

/** How a user message was entered. */
enum class MessageOrigin { typed, spoken, choice }

enum class MessageStatus {
    /** Assistant reply still streaming (or waiting for its first byte). */
    pending,
    complete,
    cancelled,
    failed,
}

data class ChatMessage(
    val id: String,
    val role: MessageRole,
    /** User text, assistant text so far, or empty for tool rows. */
    val text: String,
    val createdAt: Instant,
    /** Only meaningful for [MessageRole.user]. */
    val origin: MessageOrigin = MessageOrigin.typed,
    val status: MessageStatus = MessageStatus.complete,
    /** Only for [MessageRole.tool]: e.g. `read_file`. */
    val toolName: String? = null,
    /** Human-readable failure reason when [status] is failed. */
    val error: String? = null,
    val surface: ReplySurface? = null,
    val choicesConsumed: Boolean = false,
    val surfaceSessionId: String? = null,
    val surfaceEndpoint: String? = null,
    /** Serialized selection sent to Hermes; the visible row remains [text]. */
    val actionContent: String? = null,
) {
    fun toJson(): JsonObject = JsonObject(
        mapOf(
            "id" to JsonPrimitive(id),
            "role" to JsonPrimitive(role.name),
            "text" to JsonPrimitive(text),
            "createdAt" to JsonPrimitive(createdAt.toString()),
            "origin" to JsonPrimitive(origin.name),
            "status" to JsonPrimitive(status.name),
            "toolName" to (toolName?.let { JsonPrimitive(it) } ?: JsonNull),
            "error" to (error?.let { JsonPrimitive(it) } ?: JsonNull),
        ) + buildMap {
            surface?.let { put("surface", JsonPrimitive(it.encode())) }
            if (choicesConsumed) put("choicesConsumed", JsonPrimitive(true))
            surfaceSessionId?.let { put("surfaceSessionId", JsonPrimitive(it)) }
            surfaceEndpoint?.let { put("surfaceEndpoint", JsonPrimitive(it)) }
            actionContent?.let { put("actionContent", JsonPrimitive(it)) }
        },
    )

    companion object {
        /**
         * Tolerant parser: unknown enum names and a missing or unparsable
         * `createdAt` fall back to defaults. Throws [IllegalArgumentException]
         * when `id` is not a string.
         */
        fun fromJson(json: JsonObject): ChatMessage {
            val id = json.stringOrNull("id")
                ?: throw IllegalArgumentException("ChatMessage json has no string id")
            return ChatMessage(
                id = id,
                role = MessageRole.entries.firstOrNull { it.name == json.stringOrNull("role") } ?: MessageRole.user,
                text = json.stringOrNull("text") ?: "",
                createdAt = parseInstant(json.stringOrNull("createdAt") ?: "") ?: Instant.fromEpochMilliseconds(0),
                origin = MessageOrigin.entries.firstOrNull { it.name == json.stringOrNull("origin") }
                    ?: MessageOrigin.typed,
                status = MessageStatus.entries.firstOrNull { it.name == json.stringOrNull("status") }
                    ?: MessageStatus.complete,
                toolName = json.stringOrNull("toolName"),
                error = json.stringOrNull("error"),
                surface = json.stringOrNull("surface")?.let(ReplySurface::parse),
                choicesConsumed = (json["choicesConsumed"] as? JsonPrimitive)?.content == "true",
                surfaceSessionId = json.stringOrNull("surfaceSessionId"),
                surfaceEndpoint = json.stringOrNull("surfaceEndpoint"),
                actionContent = json.stringOrNull("actionContent"),
            )
        }
    }
}

private fun JsonObject.stringOrNull(key: String): String? {
    val v = this[key] as? JsonPrimitive ?: return null
    return if (v.isString) v.content else null
}

/**
 * Parses an ISO 8601 timestamp. A timestamp without an offset (older data
 * written from local time) is read as UTC.
 */
private fun parseInstant(text: String): Instant? {
    if (text.isEmpty()) return null
    return try {
        Instant.parse(text)
    } catch (_: IllegalArgumentException) {
        try {
            Instant.parse(text + "Z")
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/** The single local conversation the app keeps. */
data class ConversationState(
    val messages: List<ChatMessage> = emptyList(),
    /** `X-Hermes-Session-Id` of the running server-side session, if any. */
    val sessionId: String? = null,
    /** True while a turn is in flight (waiting or streaming). */
    val busy: Boolean = false,
) {
    /** Title for the Chat header: first user message, trimmed, or a default. */
    val title: String
        get() {
            for (m in messages) {
                if (m.role == MessageRole.user && m.text.trim().isNotEmpty()) {
                    val t = m.text.trim()
                    return if (t.length <= 28) t else t.substring(0, 27).trimEnd() + "…"
                }
            }
            return "New conversation"
        }
}

/** Persistence for the local conversation. */
interface ConversationStore {
    suspend fun load(): ConversationState?

    suspend fun save(state: ConversationState)
}

/**
 * What the voice loop and the Chat screen both use to talk to Hermes.
 *
 * Implemented by the conversation controller.
 */
interface ConversationActions {
    /**
     * Appends the user message plus a pending assistant message, runs the turn
     * and returns the assistant's text as it streams (deltas, not cumulative).
     *
     * The returned flow completes when the turn ends, and throws a
     * `HermesException` if it fails. State is updated regardless of whether
     * anyone collects. If a turn is already in flight it is cancelled first.
     */
    fun send(text: String, origin: MessageOrigin = MessageOrigin.typed): Flow<String>

    /**
     * What the agent is doing during the in-flight turn (tools, reasoning,
     * status notes). Hot; nothing is replayed to late collectors.
     */
    val activity: SharedFlow<AgentActivity>

    /** Aborts the in-flight turn, marking the assistant message cancelled. */
    suspend fun cancel()

    /** Clears messages and the server session id. */
    suspend fun newConversation()
}
