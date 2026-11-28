package dev.hermesvoice.platform

import com.russhwolf.settings.MapSettings
import dev.hermesvoice.chat.ChatMessage
import dev.hermesvoice.chat.ConversationState
import dev.hermesvoice.chat.MessageRole
import dev.hermesvoice.chat.PrefsConversationStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

class DesktopConversationStoreTest {
    @Test
    fun scopedFilesReadOnlyTheirOwnLegacySnapshot() = runTest {
        val directory = Files.createTempDirectory("hermes-profile-conversation-test")
        try {
            val legacy = MapSettings()
            val defaultKey = PrefsConversationStore.scopedKey("id", "http://home", "")
            val codingKey = PrefsConversationStore.scopedKey("id", "http://home", "coding")
            PrefsConversationStore(legacy, defaultKey).save(ConversationState(sessionId = "default"))
            PrefsConversationStore(legacy, codingKey).save(ConversationState(sessionId = "coding"))
            val defaultStore = desktopConversationStore(legacy, directory.resolve("default.json"), defaultKey)
            val codingStore = desktopConversationStore(legacy, directory.resolve("coding.json"), codingKey)
            assertEquals("default", defaultStore.load()?.sessionId)
            assertEquals("coding", codingStore.load()?.sessionId)
            codingStore.save(ConversationState())
            assertNull(codingStore.load()?.sessionId)
            assertEquals("default", defaultStore.load()?.sessionId)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun migratesLegacyAndPersistsSmallAndLargeConversations() = runTest {
        val directory = Files.createTempDirectory("hermes-conversation-test")
        try {
            val legacy = MapSettings()
            val oldStore = PrefsConversationStore(legacy)
            fun state(text: String) = ConversationState(
                sessionId = "session",
                messages = listOf(ChatMessage(
                    id = "message",
                    role = MessageRole.assistant,
                    text = text,
                    createdAt = Instant.parse("2026-11-28T12:00:00Z"),
                )),
            )
            oldStore.save(state("legacy"))
            val store = desktopConversationStore(legacy, directory.resolve("conversation.json"))
            assertEquals("legacy", assertNotNull(store.load()).messages.single().text)

            store.save(state("small"))
            assertEquals("small", assertNotNull(store.load()).messages.single().text)
            assertEquals("legacy", assertNotNull(oldStore.load()).messages.single().text)

            val large = "synthetic ".repeat(2000)
            store.save(state(large))
            assertTrue(Files.size(directory.resolve("conversation.json")) > 8192)
            val reopened = desktopConversationStore(legacy, directory.resolve("conversation.json"))
            assertEquals(large, assertNotNull(reopened.load()).messages.single().text)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
    @Test
    fun existingMalformedOrUnreadableFileDoesNotRestoreLegacy() = runTest {
        val directory = Files.createTempDirectory("hermes-conversation-invalid")
        try {
            val legacy = MapSettings()
            legacy.putString(PrefsConversationStore.KEY, """{"sessionId":"stale","messages":[]}""")
            val path = directory.resolve("conversation.json")
            Files.writeString(path, "invalid")
            assertNull(desktopConversationStore(legacy, path).load())
            Files.delete(path)
            Files.createDirectory(path)
            assertNull(desktopConversationStore(legacy, path).load())
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
