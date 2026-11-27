package dev.hermesvoice.hermes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private suspend fun decode(chunks: List<ByteArray>): List<SseFrame> = chunks.asFlow().decodeSse().toList()

private fun b(s: String): ByteArray = s.encodeToByteArray()

class SseParserTest {
    @Test
    fun simpleDataFrame() = runTest {
        val f = decode(listOf(b("data: hello\n\n")))
        assertEquals(1, f.size)
        assertEquals("hello", f.single().data)
        assertNull(f.single().event)
        assertFalse(f.single().isComment)
    }

    @Test
    fun optionalSpaceAfterColon() = runTest {
        val f = decode(listOf(b("data:a\n\ndata: b\n\ndata:  c\n\n")))
        assertEquals(listOf("a", "b", " c"), f.map { it.data })
    }

    @Test
    fun eventNameAndData() = runTest {
        val f = decode(listOf(b("event: hermes.tool.progress\ndata: {\"tool\":\"x\"}\n\n")))
        assertEquals("hermes.tool.progress", f.single().event)
        assertEquals("{\"tool\":\"x\"}", f.single().data)
    }

    @Test
    fun multiLineDataJoinedWithNewline() = runTest {
        val f = decode(listOf(b("data: a\ndata: b\ndata\ndata: c\n\n")))
        assertEquals("a\nb\n\nc", f.single().data)
    }

    @Test
    fun commentLinesBecomeCommentFrames() = runTest {
        val f = decode(listOf(b(": keepalive\n\ndata: x\n\n")))
        assertEquals(2, f.size)
        assertTrue(f[0].isComment)
        assertEquals("keepalive", f[0].comment)
        assertEquals("x", f[1].data)
    }

    @Test
    fun commentBetweenDataLinesDoesNotSplitTheFrame() = runTest {
        val f = decode(listOf(b("data: a\n: ping\ndata: b\n\n")))
        assertEquals("a\nb", f.filter { !it.isComment }.single().data)
        assertEquals(1, f.count { it.isComment })
    }

    @Test
    fun crlfCrAndLfLineEndings() = runTest {
        for (nl in listOf("\r\n", "\r", "\n")) {
            val f = decode(listOf(b("event: e${nl}data: 1$nl${nl}data: 2$nl$nl")))
            assertEquals(listOf("1", "2"), f.map { it.data }, "nl=${nl.map { it.code }}")
            assertEquals("e", f.first().event)
        }
    }

    @Test
    fun crlfSplitBetweenChunksDoesNotCreateABlankLine() = runTest {
        val f = decode(listOf(b("data: a\r"), b("\ndata: b\r\n\r"), b("\n")))
        assertEquals("a\nb", f.single().data)
    }

    @Test
    fun frameSplitAcrossArbitraryChunkBoundariesByteByByte() = runTest {
        val bytes = b("event: x\ndata: héllo ✓\n\n: ka\n\ndata: 2\n\n")
        val f = decode(bytes.map { byteArrayOf(it) })
        assertEquals(listOf("héllo ✓", "2"), f.filter { !it.isComment }.map { it.data })
        assertEquals("x", f.first().event)
        assertEquals(1, f.count { it.isComment })
    }

    @Test
    fun multibyteUtf8SplitAcrossChunks() = runTest {
        val bytes = b("data: 日本語🙂\n\n")
        val f = decode(listOf(bytes.copyOfRange(0, 8), bytes.copyOfRange(8, bytes.size)))
        assertEquals("日本語🙂", f.single().data)
    }

    @Test
    fun finalFrameWithoutTrailingBlankLineIsFlushed() = runTest {
        val f = decode(listOf(b("data: one\n\ndata: tail")))
        assertEquals(listOf("one", "tail"), f.map { it.data })
    }

    @Test
    fun finalFrameWithOnlyASingleNewlineIsFlushed() = runTest {
        val f = decode(listOf(b("data: tail\n")))
        assertEquals("tail", f.single().data)
    }

    @Test
    fun eventWithoutDataIsDroppedEventNameDoesNotLeak() = runTest {
        val f = decode(listOf(b("event: lonely\n\ndata: x\n\n")))
        assertNull(f.single().event)
        assertEquals("x", f.single().data)
    }

    @Test
    fun unknownFieldsAndIdsAreIgnored() = runTest {
        val f = decode(listOf(b("id: 5\nretry: 10\nfoo: bar\ndata: x\n\n")))
        assertEquals("x", f.single().data)
    }

    @Test
    fun emptyStreamYieldsNothing() = runTest {
        assertTrue(decode(emptyList()).isEmpty())
    }

    @Test
    fun cancellingTheDecodedStreamCancelsTheSource() = runTest {
        val cancelled = CompletableDeferred<Unit>()
        val source = flow {
            try {
                emit(b("data: x\n\n"))
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        val seen = mutableListOf<SseFrame>()
        val job = launch { source.decodeSse().collect { seen.add(it) } }
        runCurrent()
        assertEquals(listOf("x"), seen.map { it.data })
        assertFalse(cancelled.isCompleted)
        job.cancel()
        runCurrent()
        assertTrue(cancelled.isCompleted)
    }
}
