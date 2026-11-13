package dev.hermesvoice.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class ChatMessageTest {
    private fun reparse(m: ChatMessage) =
        ChatMessage.fromJson(Json.parseToJsonElement(m.toJson().toString()).jsonObject)

    @Test
    fun roundTripKeepsEveryField() {
        val messages = listOf(
            ChatMessage(
                id = "a",
                role = MessageRole.user,
                text = "hi",
                createdAt = Instant.parse("2026-05-01T12:00:00Z"),
                origin = MessageOrigin.spoken,
            ),
            ChatMessage(
                id = "b",
                role = MessageRole.tool,
                text = "",
                createdAt = Instant.parse("2026-05-01T12:00:01Z"),
                toolName = "read_file",
            ),
            ChatMessage(
                id = "c",
                role = MessageRole.assistant,
                text = "oops",
                createdAt = Instant.parse("2026-05-01T12:00:02Z"),
                status = MessageStatus.failed,
                error = "Could not reach Hermes.",
            ),
        )
        for (m in messages) assertEquals(m, reparse(m))
    }

    @Test
    fun writesTheStoredKeysAndEnumSpellings() {
        val json = ChatMessage(
            id = "a",
            role = MessageRole.assistant,
            text = "x",
            createdAt = Instant.parse("2026-05-01T12:00:00Z"),
            status = MessageStatus.pending,
        ).toJson()
        assertEquals(
            setOf("id", "role", "text", "createdAt", "origin", "status", "toolName", "error"),
            json.keys,
        )
        assertEquals("\"assistant\"", json["role"].toString())
        assertEquals("\"typed\"", json["origin"].toString())
        assertEquals("\"pending\"", json["status"].toString())
    }

    @Test
    fun unknownEnumsAndBadDatesFallBack() {
        val m = ChatMessage.fromJson(
            Json.parseToJsonElement(
                """{"id":"x","role":"alien","origin":3,"status":"weird","createdAt":"nope"}""",
            ).jsonObject,
        )
        assertEquals(MessageRole.user, m.role)
        assertEquals(MessageOrigin.typed, m.origin)
        assertEquals(MessageStatus.complete, m.status)
        assertEquals("", m.text)
        assertEquals(Instant.fromEpochMilliseconds(0), m.createdAt)
    }

    @Test
    fun readsTimestampsWrittenWithMillisecondsAndWithoutOffset() {
        val withMillis = ChatMessage.fromJson(
            Json.parseToJsonElement("""{"id":"x","createdAt":"2026-01-01T00:00:05.000Z"}""").jsonObject,
        )
        assertEquals(Instant.parse("2026-01-01T00:00:05Z"), withMillis.createdAt)
        val local = ChatMessage.fromJson(
            Json.parseToJsonElement("""{"id":"x","createdAt":"2026-01-01T00:00:05.123456"}""").jsonObject,
        )
        assertEquals(Instant.parse("2026-01-01T00:00:05.123456Z"), local.createdAt)
    }

    @Test
    fun missingIdThrows() {
        assertFailsWith<IllegalArgumentException> {
            ChatMessage.fromJson(Json.parseToJsonElement("""{"text":"x"}""").jsonObject)
        }
    }

    @Test
    fun conversationTitle() {
        val t = Instant.fromEpochMilliseconds(0)
        assertEquals("New conversation", ConversationState().title)
        assertEquals(
            "hello there",
            ConversationState(
                messages = listOf(
                    ChatMessage("1", MessageRole.assistant, "ignored", t),
                    ChatMessage("2", MessageRole.user, "  hello there  ", t),
                ),
            ).title,
        )
        val long = "a".repeat(40)
        assertEquals(
            "a".repeat(27) + "…",
            ConversationState(messages = listOf(ChatMessage("1", MessageRole.user, long, t))).title,
        )
    }
}
