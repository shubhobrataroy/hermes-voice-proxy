package dev.hermesvoice.chat.a2ui

/** Separates one line-delimited A2UI fence from prose across arbitrary chunks. */
class ReplyDecoder {
    var surface: ReplySurface? = null
        private set
    private var finished = false
    private var mode = Mode.PROSE
    private var ordinaryMarker = ""
    private var candidate: StringBuilder? = StringBuilder()
    private val block = StringBuilder()
    private var oversized = false
    private var sawBlock = false
    private enum class Mode { PROSE, ORDINARY, UI }

    fun push(delta: String): String {
        if (finished) return ""
        val out = StringBuilder()
        for (ch in delta) {
            val pending = candidate
            if (pending == null) {
                if (ch == '\n') {
                    if (mode != Mode.UI) out.append(ch)
                    candidate = StringBuilder()
                } else if (mode != Mode.UI) {
                    out.append(ch)
                }
                continue
            }
            pending.append(ch)
            if (ch == '\n') {
                processLine(pending.toString(), out)
                candidate = StringBuilder()
            } else if (mode != Mode.UI && (pending.length > LIMIT || !couldBeFence(pending))) {
                out.append(pending)
                candidate = null
            } else if (mode == Mode.UI && pending.length > LIMIT) {
                oversized = true
                candidate = null
            }
        }
        return out.toString()
    }

    fun finish(): String {
        if (finished) return ""
        finished = true
        val pending = candidate?.toString().orEmpty()
        if (mode == Mode.UI) {
            if (isClose(pending.removeSuffix("\r"), "```")) completeBlock()
            return ""
        }
        if (mode == Mode.PROSE && isUiOpen(pending.removeSuffix("\r"))) return ""
        return pending
    }

    private fun processLine(line: String, out: StringBuilder) {
        val content = line.removeSuffix("\n").removeSuffix("\r")
        when (mode) {
            Mode.UI -> {
                if (isClose(content, "```")) {
                    completeBlock()
                    mode = Mode.PROSE
                } else if (!oversized) {
                    block.append(line)
                    // UTF-8 uses at least one byte per UTF-16 code unit except surrogate pairs.
                    // The exact byte limit is checked once when the block is parsed.
                    if (block.length > LIMIT) {
                        oversized = true
                        block.clear()
                    }
                }
            }
            Mode.ORDINARY -> {
                out.append(line)
                if (isClose(content, ordinaryMarker)) mode = Mode.PROSE
            }
            Mode.PROSE -> {
                val trimmed = content.trimStart(' ')
                val indent = content.length - trimmed.length
                if (isUiOpen(content)) {
                    mode = Mode.UI
                    block.clear()
                    oversized = sawBlock
                    sawBlock = true
                } else {
                    out.append(line)
                    if (indent <= 3 && (trimmed.startsWith("```") || trimmed.startsWith("~~~"))) {
                        val c = trimmed.first()
                        ordinaryMarker = c.toString().repeat(trimmed.takeWhile { it == c }.length)
                        mode = Mode.ORDINARY
                    }
                }
            }
        }
    }
    private fun completeBlock() {
        if (!oversized) surface = ReplySurface.parse(block.toString())
        block.clear()
    }
    private fun isUiOpen(line: String): Boolean {
        val trimmed = line.trimStart(' ')
        return line.length - trimmed.length <= 3 && trimmed.trimEnd(' ', '\t') == "```a2ui"
    }
    private fun isClose(line: String, marker: String): Boolean {
        val s = line.trimStart(' ')
        return line.length - s.length <= 3 && s.takeWhile { it == marker[0] }.length >= marker.length && s.dropWhile { it == marker[0] }.isBlank()
    }
    private fun couldBeFence(s: CharSequence): Boolean {
        var i = 0
        while (i < s.length && s[i] == ' ') i++
        if (i > 3) return false
        if (i == s.length) return true
        val marker = s[i]
        if (marker != '`' && marker != '~') return false
        var count = 0
        while (i + count < s.length && count < 3 && s[i + count] == marker) count++
        return count == 3 || i + count == s.length
    }
    private companion object { const val LIMIT = 32768 }
}
