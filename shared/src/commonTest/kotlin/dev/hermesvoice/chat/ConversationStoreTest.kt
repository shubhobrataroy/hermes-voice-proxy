package dev.hermesvoice.chat

import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

class ConversationStoreTest {
    @Test
    fun scopedConversationsSurviveReloadWithoutSharingSessionOrMessages() = runTest {
        val settings = MapSettings()
        fun store(server: String, host: String, route: String) = PrefsConversationStore(
            settings, PrefsConversationStore.scopedKey(server, host, route),
        )
        val a = store("s1", "http://host", "")
        val b = store("s1", "http://host", "coding")
        a.save(ConversationState(messages = listOf(msg(1)), sessionId = "same"))
        b.save(ConversationState(messages = listOf(msg(2)), sessionId = "same"))
        assertEquals(listOf(msg(1)), store("s1", "http://host", "").load()?.messages)
        assertEquals(listOf(msg(2)), store("s1", "http://host", "coding").load()?.messages)
        assertNull(store("s2", "http://host", "").load())
        assertNull(store("s1", "http://other", "").load())
        b.save(ConversationState())
        assertEquals(listOf(msg(1)), a.load()?.messages)
    }
    private fun msg(
        i: Int,
        role: MessageRole = MessageRole.user,
        status: MessageStatus = MessageStatus.complete,
    ) = ChatMessage(
        id = "m$i",
        role = role,
        text = "text $i",
        createdAt = Instant.fromEpochSeconds(1_767_225_600L + i % 60),
        status = status,
    )

    @Test
    fun nothingStoredLoadsNull() = runTest {
        assertNull(PrefsConversationStore(MapSettings()).load())
    }

    @Test
    fun roundTripKeepsMessagesAndSessionId() = runTest {
        val store = PrefsConversationStore(MapSettings())
        val original = ConversationState(
            sessionId = "sess",
            messages = listOf(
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
            ),
        )
        store.save(original)
        val loaded = assertNotNull(store.load())
        assertEquals("sess", loaded.sessionId)
        assertFalse(loaded.busy)
        assertEquals(original.messages.map { it.toJson() }, loaded.messages.map { it.toJson() })
    }

    @Test
    fun pendingBecomesCancelledOnLoad() = runTest {
        val store = PrefsConversationStore(MapSettings())
        store.save(
            ConversationState(
                messages = listOf(
                    msg(1),
                    msg(2, role = MessageRole.assistant, status = MessageStatus.pending),
                ),
            ),
        )
        val loaded = assertNotNull(store.load())
        assertEquals(MessageStatus.cancelled, loaded.messages.last().status)
        assertEquals(MessageStatus.complete, loaded.messages.first().status)
    }

    @Test
    fun keepsOnlyTheLast200Messages() = runTest {
        val store = PrefsConversationStore(MapSettings())
        store.save(ConversationState(messages = List(250) { msg(it) }))
        val loaded = assertNotNull(store.load())
        assertEquals(200, loaded.messages.size)
        assertEquals("m50", loaded.messages.first().id)
        assertEquals("m249", loaded.messages.last().id)
    }

    private suspend fun assertCorruptLoadsNull(raw: String) {
        val store = PrefsConversationStore(MapSettings(PrefsConversationStore.KEY to raw))
        assertNull(store.load())
    }

    @Test
    fun corruptNotJsonLoadsNull() = runTest { assertCorruptLoadsNull("not json") }

    @Test
    fun corruptArrayLoadsNull() = runTest { assertCorruptLoadsNull("[]") }

    @Test
    fun corruptMessagesNotAListLoadsNull() = runTest { assertCorruptLoadsNull("""{"messages": 5}""") }

    @Test
    fun corruptMessagesNotObjectsLoadsNull() = runTest { assertCorruptLoadsNull("""{"messages": [1, 2]}""") }

    @Test
    fun corruptMessageWithoutIdLoadsNull() =
        runTest { assertCorruptLoadsNull("""{"messages": [{"role": "user"}]}""") }
}
