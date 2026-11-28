package dev.hermesvoice.chat.a2ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReplyDecoderTest {
    private val create = """{"version":"1.0","createSurface":{"surfaceId":"times","catalogId":"https://hermesvoice.dev/a2ui/choices/v1"}}"""
    private val update = """{"version":"1.0","updateComponents":{"surfaceId":"times","components":[{"id":"root","component":"Card","child":"col"},{"id":"col","component":"Column","children":["button"]},{"id":"button","component":"Button","child":"label","action":{"event":{"name":"select","context":{"time":"14:30"}}}},{"id":"label","component":"Text","text":"2:30 PM"}]}}"""
    private val block get() = "```a2ui\r\n$create\r\n$update\r\n```\r\n"

    @Test fun everySplitPreservesUnicodeAndProse() {
        val input = "Hello 👋\r\n${block}After."
        for (i in 0..input.length) {
            val decoder = ReplyDecoder()
            val output = decoder.push(input.substring(0, i)) + decoder.push(input.substring(i)) + decoder.finish()
            assertEquals("Hello 👋\r\nAfter.", output, "split $i")
            assertEquals("2:30 PM", decoder.surface?.summary)
            assertEquals(decoder.surface, ReplySurface.parse(decoder.surface!!.encode()))
            assertTrue(decoder.surface!!.action("button", "2026-11-28T12:00:00Z")!!.contains("\"sourceComponentId\":\"button\""))
        }
    }
    @Test fun markdownExamplesAndUntaggedJsonStayLiteral() {
        val text = "```text\n```a2ui\n{}\n```\n```\n{\"version\":\"1.0\"}"
        val decoder = ReplyDecoder()
        assertEquals(text, decoder.push(text) + decoder.finish())
        assertNull(decoder.surface)
    }
    @Test fun invalidOversizedAndUnfinishedBlocksAreDiscarded() {
        for (body in listOf(block.replace("1.0", "0.9"), "```a2ui\n" + "x".repeat(33000) + "\n```\n", "```a2ui\n$create\n")) {
            val decoder = ReplyDecoder()
            assertEquals("before\n", decoder.push("before\n$body") + decoder.finish())
            assertNull(decoder.surface)
        }
    }
    @Test fun rejectsCyclesAndUnsupportedBindings() {
        assertNull(ReplySurface.parse("$create\n" + update.replace("\"child\":\"col\"", "\"child\":\"root\"")))
        assertNull(ReplySurface.parse("$create\n" + update.replace("\"2:30 PM\"", "{\"@path\":\"/label\"}")))
        assertNotNull(ReplySurface.parse("$create\n$update"))
    }
    @Test fun unfinishedOpenersAndNestedJsonAreDiscarded() {
        for (opener in listOf("```a2ui", "```a2ui  \r", "   ```a2ui\t")) {
            val decoder = ReplyDecoder()
            assertEquals("before\n", decoder.push("before\n$opener") + decoder.finish())
        }
        val deep = "[".repeat(1000) + "0" + "]".repeat(1000)
        assertNull(ReplySurface.parse(deep))
        assertNull(ReplySurface.parse("$create\n" + update.replace("2:30 PM", "   ")))
    }
    @Test fun longLinesAndOrdinaryFencesStayLiteral() {
        val text = "~~~markdown\n```a2ui\n{}\n```\n~~~\n" + "x".repeat(100000)
        val decoder = ReplyDecoder()
        val output = buildString { text.forEach { append(decoder.push(it.toString())) }; append(decoder.finish()) }
        assertEquals(text, output)
        assertNull(decoder.surface)
    }
    @Test fun utf8LimitAndCanonicalPersistenceRoundTrip() {
        val empty = "$create\n" + update.replace("2:30 PM", "")
        val count = (32768 - empty.encodeToByteArray().size) / 4
        val payload = "$create\n" + update.replace("2:30 PM", "😀".repeat(count))
        val surface = assertNotNull(ReplySurface.parse(payload))
        assertEquals(surface, ReplySurface.parse(surface.encode()))
        val framed = "$create\n" + update.replace("2:30 PM", "😀".repeat(count - 1))
        val decoder = ReplyDecoder()
        decoder.push("```a2ui\n$framed\n```\n")
        decoder.finish()
        val decoded = assertNotNull(decoder.surface)
        assertEquals(decoded, ReplySurface.parse(decoded.encode()))
        assertNull(ReplySurface.parse("$create\n" + update.replace("2:30 PM", "😀".repeat(count + 1))))
    }
    @Test fun oversizeDiscardKeepsFollowingProseAndLongerMarkdownFenceIsLiteral() {
        val decoder = ReplyDecoder()
        val input = "Before\n```a2ui\n" + "x".repeat(33000) + "\n```\nAfter\n"
        assertEquals("Before\nAfter\n", decoder.push(input) + decoder.finish())
        assertNull(decoder.surface)
        val example = "````markdown\n```a2ui\n$create\n$update\n```\n````\n"
        val literal = ReplyDecoder()
        assertEquals(example, literal.push(example) + literal.finish())
        assertNull(literal.surface)
    }
    @Test fun unicodeInsideBlockSurvivesEverySplitIncludingSurrogatePair() {
        val input = "Intro\n```a2ui\n$create\n" + update.replace("2:30 PM", "😀") + "\n```\n"
        for (i in 0..input.length) {
            val decoder = ReplyDecoder()
            assertEquals("Intro\n", decoder.push(input.substring(0, i)) + decoder.push(input.substring(i)) + decoder.finish())
            assertEquals("😀", decoder.surface?.summary, "split $i")
        }
    }
}
