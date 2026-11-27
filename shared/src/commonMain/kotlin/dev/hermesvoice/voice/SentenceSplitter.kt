package dev.hermesvoice.voice

/*
 * Turns a stream of text deltas into speakable sentences.
 */

/**
 * The characters a Dart/JavaScript `\s` matches. The JVM and Kotlin/Native
 * regex engines disagree about `\s`, so patterns spell the set out.
 */
internal const val WHITESPACE_CHARS: String =
    "\t\n\u000B\u000C\r    -     　﻿"

/** A whitespace character. */
internal const val WS: String = "[$WHITESPACE_CHARS]"

/** Anything but whitespace. */
internal const val NON_WS: String = "[^$WHITESPACE_CHARS]"

/** True for the characters a Dart/JavaScript `\s` matches. */
internal fun isRegexWhitespace(c: Char): Boolean = when (c) {
    '\t', '\n', '\u000B', '\u000C', '\r', ' ', ' ', ' ', ' ', ' ',
    ' ', ' ', '　', '﻿',
    -> true
    else -> c in ' '..' '
}

/**
 * Incremental sentence chunker.
 *
 * Feed it deltas with [add]; it returns the sentences that are certainly
 * complete (terminator followed by whitespace). Call [flush] when the stream
 * ends to get the remainder.
 */
class SentenceSplitter(
    /**
     * A chunk without sentence punctuation is force-split at a soft break
     * (comma / space) once it grows past this, so speech can start.
     */
    val maxChunkLength: Int = 240,
) {
    private val buf = StringBuilder()

    fun add(delta: String): List<String> {
        if (delta.isEmpty()) return emptyList()
        buf.append(delta)
        return drain(force = false)
    }

    /** Returns whatever is left as a final chunk (possibly empty list). */
    fun flush(): List<String> = drain(force = true)

    fun reset() {
        buf.clear()
    }

    private fun drain(force: Boolean): List<String> {
        val out = ArrayList<String>()
        var text = buf.toString()
        var searchFrom = 0
        while (true) {
            val m = boundary.find(text, searchFrom) ?: break
            val isNewline = m.groups[3] != null
            val start = m.range.first
            val end = m.range.last + 1
            val cutEnd = if (isNewline) start else start + m.groups[1]!!.value.length
            val candidate = text.substring(0, cutEnd)
            if (!isNewline && abbrev.containsMatchIn(candidate)) {
                searchFrom = end
                continue
            }
            emit(out, candidate)
            text = text.substring(end)
            searchFrom = 0
        }
        while (text.length > maxChunkLength) {
            val window = text.substring(0, maxChunkLength)
            var cut = lastSoftBreak(window)
            if (cut < maxChunkLength / 3) cut = window.lastIndexOf(' ')
            if (cut <= 0) cut = maxChunkLength - 1
            emit(out, text.substring(0, cut + 1))
            text = text.substring(cut + 1)
        }
        if (force) {
            emit(out, text)
            text = ""
        }
        buf.clear()
        buf.append(text)
        return out
    }

    /** Index of the last `,` `;` or `:` that is followed by whitespace, or -1. */
    private fun lastSoftBreak(window: String): Int {
        for (i in window.length - 2 downTo 0) {
            if (window[i] in ",;:" && isRegexWhitespace(window[i + 1])) return i
        }
        return -1
    }

    private fun emit(out: MutableList<String>, raw: String) {
        val s = speakable(raw)
        if (s.isNotEmpty()) out.add(s)
    }

    private companion object {
        val boundary = Regex(
            "([.!?…]+[\"')\\]*_`]*|[。！？]+)($WS+)|(\\n$WS*\\n|\\n)",
        )

        // Dots that do not end a sentence.
        val abbrev = Regex(
            "(?:(?<![A-Za-z0-9_])(?:e\\.g|i\\.e|etc|vs|mr|mrs|ms|dr|prof|sr|jr|st|no)\\." +
                "|(?<![A-Za-z0-9_])[A-Za-z]\\.|^$WS*[0-9]+\\.)\\z",
            RegexOption.IGNORE_CASE,
        )
    }
}

private val fencedCode = Regex("```[\\s\\S]*?```")
private val markdownLink = Regex("\\[([^\\]]+)\\]\\([^)]*\\)")
private val bareUrl = Regex("https?://$NON_WS+")
private val lineMarkers = Regex("^$WS{0,3}(#{1,6}|[-*+]|>)$WS+", RegexOption.MULTILINE)
private val emphasisMarks = Regex("[*_`~]+")
private val whitespaceRun = Regex("$WS+")
private val letterOrNumber = Regex("[\\p{L}\\p{N}]")

/** Strips markdown and other things a TTS voice would read aloud badly. */
fun speakable(text: String): String {
    var s = text
    // Fenced code blocks -> short placeholder.
    s = fencedCode.replace(s, " code block. ")
    s = s.replace("```", " ")
    // Links: [label](url) -> label ; bare urls -> "link".
    s = markdownLink.replace(s) { it.groupValues[1] }
    s = bareUrl.replace(s, "link")
    // Headings, list bullets, block quotes at line starts.
    s = lineMarkers.replace(s, "")
    // Emphasis / inline code markers.
    s = emphasisMarks.replace(s, "")
    // Table pipes.
    s = s.replace("|", " ")
    s = whitespaceRun.replace(s, " ").trim()
    // Nothing but punctuation is not worth speaking.
    if (!letterOrNumber.containsMatchIn(s)) return ""
    return s
}
