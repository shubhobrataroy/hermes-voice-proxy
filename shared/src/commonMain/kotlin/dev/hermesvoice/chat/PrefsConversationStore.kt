package dev.hermesvoice.chat

import com.russhwolf.settings.Settings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** [ConversationStore] backed by platform preferences. */
class PrefsConversationStore(
    private val read: suspend () -> String?,
    private val write: suspend (String) -> Unit,
) : ConversationStore {
    constructor(settings: Settings) : this(
        read = { settings.getStringOrNull(KEY) },
        write = { settings.putString(KEY, it) },
    )
    /**
     * Returns null when nothing is stored or the stored data is unreadable.
     * Messages left `pending` by a killed app become `cancelled`.
     */
    override suspend fun load(): ConversationState? {
        val raw = read() ?: return null
        return try {
            val json = Json.parseToJsonElement(raw) as? JsonObject ?: return null
            val list = json["messages"] as? JsonArray ?: return null
            val messages = list.map { item ->
                val obj = item as? JsonObject ?: throw IllegalArgumentException("message is not an object")
                val m = ChatMessage.fromJson(obj)
                if (m.status == MessageStatus.pending) m.copy(status = MessageStatus.cancelled) else m
            }
            val sid = json["sessionId"] as? JsonPrimitive
            ConversationState(
                messages = messages,
                sessionId = if (sid != null && sid.isString) sid.content else null,
            )
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun save(state: ConversationState) {
        val all = state.messages
        val kept = if (all.size > MAX_MESSAGES) all.subList(all.size - MAX_MESSAGES, all.size) else all
        val json = JsonObject(
            mapOf(
                "sessionId" to (state.sessionId?.let { JsonPrimitive(it) } ?: JsonNull),
                "messages" to JsonArray(kept.map { it.toJson() }),
            ),
        )
        write(json.toString())
    }

    companion object {
        const val KEY = "conversation_v1"
        const val MAX_MESSAGES = 200
    }
}
