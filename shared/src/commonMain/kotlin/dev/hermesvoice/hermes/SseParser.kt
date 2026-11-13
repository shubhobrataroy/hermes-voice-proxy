package dev.hermesvoice.hermes

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Pure, transport-independent Server-Sent Events decoder. */

/** One decoded SSE unit: either a dispatched event or a comment line. */
data class SseFrame(
    /** Value of the `event:` field, if any. */
    val event: String? = null,
    /** Joined `data:` lines (separated by `\n`). Empty for comment frames. */
    val data: String = "",
    /** True for `: ...` comment lines (e.g. `: keepalive`). */
    val isComment: Boolean = false,
    /** Comment text without the leading colon and optional single space. */
    val comment: String? = null,
) {
    override fun toString(): String =
        if (isComment) "SseFrame(comment: $comment)" else "SseFrame(event: $event, data: $data)"
}

/** Incremental parser. Feed bytes (or strings) and collect frames. */
class SseParser {
    /** Trailing bytes of an unfinished UTF-8 sequence, carried to the next call. */
    private var pending = ByteArray(0)
    private val line = StringBuilder()
    private val dataLines = mutableListOf<String>()
    private var event: String? = null
    private var skipLf = false
    private var closed = false

    /** Feeds raw bytes; UTF-8 sequences may be split across calls. */
    fun addBytes(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): List<SseFrame> =
        addString(decode(bytes, offset, length, final = false))

    /** Feeds already-decoded text. */
    fun addString(text: String): List<SseFrame> {
        val out = mutableListOf<SseFrame>()
        for (c in text) {
            if (c == '\n') {
                if (skipLf) {
                    skipLf = false
                    continue
                }
                endLine(out)
            } else if (c == '\r') {
                skipLf = true
                endLine(out)
            } else {
                skipLf = false
                line.append(c)
            }
        }
        return out
    }

    /** Signals end of stream; flushes a final unterminated line/frame. */
    fun close(): List<SseFrame> {
        if (closed) return emptyList()
        closed = true
        val out = mutableListOf<SseFrame>()
        val rest = decode(ByteArray(0), 0, 0, final = true)
        if (rest.isNotEmpty()) out.addAll(addString(rest))
        if (line.isNotEmpty()) endLine(out)
        dispatch(out)
        return out
    }

    /** Decodes UTF-8, holding back an incomplete trailing sequence unless [final]. */
    private fun decode(bytes: ByteArray, offset: Int, length: Int, final: Boolean): String {
        val all = if (pending.isEmpty()) {
            bytes.copyOfRange(offset, offset + length)
        } else {
            pending + bytes.copyOfRange(offset, offset + length)
        }
        val end = if (final) all.size else all.size - incompleteTail(all)
        pending = all.copyOfRange(end, all.size)
        return all.decodeToString(0, end)
    }

    /** Number of bytes at the end of [b] that start a UTF-8 sequence which is not complete yet. */
    private fun incompleteTail(b: ByteArray): Int {
        val maxBack = minOf(3, b.size)
        for (k in 1..maxBack) {
            val v = b[b.size - k].toInt() and 0xFF
            if (v and 0xC0 == 0x80) continue // continuation byte, keep looking for the lead
            val need = when {
                v >= 0xF0 -> 4
                v >= 0xE0 -> 3
                v >= 0xC0 -> 2
                else -> 1
            }
            return if (need > k) k else 0
        }
        return 0
    }

    private fun endLine(out: MutableList<SseFrame>) {
        val text = line.toString()
        line.clear()
        if (text.isEmpty()) {
            dispatch(out)
            return
        }
        if (text[0] == ':') {
            var c = text.substring(1)
            if (c.startsWith(' ')) c = c.substring(1)
            out.add(SseFrame(isComment = true, comment = c))
            return
        }
        val idx = text.indexOf(':')
        val field: String
        var value = ""
        if (idx < 0) {
            field = text
        } else {
            field = text.substring(0, idx)
            value = text.substring(idx + 1)
            if (value.startsWith(' ')) value = value.substring(1)
        }
        when (field) {
            "data" -> dataLines.add(value)
            "event" -> event = value
            else -> Unit // id, retry and unknown fields are ignored.
        }
    }

    private fun dispatch(out: MutableList<SseFrame>) {
        if (dataLines.isNotEmpty()) {
            out.add(SseFrame(event = event, data = dataLines.joinToString("\n")))
        }
        dataLines.clear()
        event = null
    }
}

/**
 * Raw bytes -> [SseFrame]s. Cancelling the collector cancels the source flow
 * (no frame is emitted for a silent connection, and nothing is buffered).
 */
fun Flow<ByteArray>.decodeSse(): Flow<SseFrame> = flow {
    val parser = SseParser()
    collect { chunk -> parser.addBytes(chunk).forEach { emit(it) } }
    parser.close().forEach { emit(it) }
}
