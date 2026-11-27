package dev.hermesvoice.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SentenceSplitterTest {
    @Test
    fun emitsOnlyCompleteSentencesAndFlushesTheRest() {
        val s = SentenceSplitter()
        assertEquals(emptyList(), s.add("Hello wor"))
        assertEquals(listOf("Hello world."), s.add("ld. How are"))
        assertEquals(listOf("How are you?"), s.add(" you? I am"))
        assertEquals(listOf("I am"), s.flush())
        assertEquals(emptyList(), s.flush())
    }

    @Test
    fun aTerminatorAtTheVeryEndWaitsForWhatFollows() {
        val s = SentenceSplitter()
        assertEquals(emptyList(), s.add("Version 3."))
        assertEquals(listOf("Version 3.5 is out."), s.add("5 is out. "))
    }

    @Test
    fun doesNotSplitOnAbbreviationsOrListNumbers() {
        val s = SentenceSplitter()
        assertEquals(listOf("Use e.g. apples."), s.add("Use e.g. apples. "))
        assertEquals(
            listOf("1. First item", "2. Second item"),
            s.add("1. First item\n2. Second item\n"),
        )
    }

    @Test
    fun newlinesSplitMarkdownIsStrippedEmptyChunksDropped() {
        val s = SentenceSplitter()
        val out = s.add("# Title\n\n- **bold** item\n---\n`code` here\n")
        assertEquals(listOf("Title", "bold item", "code here"), out)
    }

    @Test
    fun longTextWithoutPunctuationIsForceSplit() {
        val s = SentenceSplitter(maxChunkLength = 40)
        val out = s.add(List(30) { "word" }.joinToString(" "))
        assertTrue(out.isNotEmpty())
        assertTrue(out.all { it.length <= 40 })
    }

    @Test
    fun speakableHandlesLinksAndCodeBlocks() {
        assertEquals("See the docs now", speakable("See [the docs](https://x.y/z) now"))
        assertEquals(
            "Go to link please",
            speakable("Go to https://example.com/a?b=1 please"),
        )
        assertEquals("code block.", speakable("```dart\nvoid main() {}\n```"))
        assertEquals("", speakable("***"))
    }
}
