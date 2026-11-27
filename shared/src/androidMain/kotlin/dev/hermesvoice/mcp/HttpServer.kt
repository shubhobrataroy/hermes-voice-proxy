package dev.hermesvoice.mcp

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** One parsed request. Header names are lower case; [path] has no query string. */
class HttpRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val body: ByteArray,
)

class HttpResponse(
    val status: Int,
    val body: ByteArray = ByteArray(0),
    val contentType: String? = null,
    val headers: Map<String, String> = emptyMap(),
) {
    companion object {
        fun json(status: Int, text: String) =
            HttpResponse(status, text.toByteArray(Charsets.UTF_8), "application/json")
    }
}

/**
 * A very small HTTP/1.1 server: one request per connection, bodies by Content-Length or
 * chunked encoding. It exists so the MCP endpoint needs no server library; it is not a
 * general web server. Plain JVM code, so it runs in unit tests.
 */
class HttpServer(private val handler: (HttpRequest) -> HttpResponse) {
    private var socket: ServerSocket? = null
    private var acceptor: Thread? = null
    private var workers: ThreadPoolExecutor? = null

    /** Binds [port] on every interface (0 picks a free one) and returns the bound port. */
    @Synchronized
    fun start(port: Int): Int {
        stop()
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress(port))
        val pool = ThreadPoolExecutor(0, MAX_CONNECTIONS, 30, TimeUnit.SECONDS, SynchronousQueue())
        socket = server
        workers = pool
        acceptor = Thread({ acceptLoop(server, pool) }, "mcp-http-accept").apply {
            isDaemon = true
            start()
        }
        return server.localPort
    }

    @Synchronized
    fun stop() {
        try { socket?.close() } catch (_: IOException) {}
        socket = null
        workers?.shutdownNow()
        workers = null
        acceptor = null
    }

    private fun acceptLoop(server: ServerSocket, pool: ThreadPoolExecutor) {
        while (!server.isClosed) {
            val client = try { server.accept() } catch (_: IOException) { break }
            try {
                pool.execute { serve(client) }
            } catch (_: RejectedExecutionException) {
                try { client.close() } catch (_: IOException) {}
            }
        }
    }

    private fun serve(client: Socket) {
        client.use {
            try {
                it.soTimeout = READ_TIMEOUT_MS
                val input = BufferedInputStream(it.getInputStream())
                var refused = false
                val response = try {
                    val request = readRequest(input, it) ?: return
                    try {
                        handler(request)
                    } catch (t: Throwable) {
                        HttpResponse.json(500, """{"error":"internal error"}""")
                    }
                } catch (e: BadRequest) {
                    refused = true
                    HttpResponse.json(e.status, """{"error":"${e.message}"}""")
                }
                write(it, response)
                if (refused) drain(it, input)
            } catch (_: IOException) {
                // the client went away; nothing to answer
            }
        }
    }

    /**
     * A refused request may still be on its way in. Closing with it unread resets the connection
     * and the client never sees the reply, so read a bounded amount of it first.
     */
    private fun drain(client: Socket, input: InputStream) {
        client.shutdownOutput()
        client.soTimeout = DRAIN_TIMEOUT_MS
        val buffer = ByteArray(8192)
        var left = DRAIN_BYTES
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(buffer.size, left))
            if (n < 0) break
            left -= n
        }
    }

    private class BadRequest(val status: Int, message: String) : Exception(message)

    private fun readRequest(input: InputStream, client: Socket): HttpRequest? {
        val requestLine = readLine(input) ?: return null
        val parts = requestLine.split(' ')
        if (parts.size != 3 || !parts[2].startsWith("HTTP/1.")) throw BadRequest(400, "bad request line")
        val headers = HashMap<String, String>()
        var headerBytes = requestLine.length
        while (true) {
            val line = readLine(input) ?: throw BadRequest(400, "incomplete headers")
            if (line.isEmpty()) break
            headerBytes += line.length
            if (headerBytes > MAX_HEADER_BYTES) throw BadRequest(431, "headers too large")
            val colon = line.indexOf(':')
            if (colon <= 0) throw BadRequest(400, "bad header")
            headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        if (headers["expect"].equals("100-continue", ignoreCase = true)) {
            client.getOutputStream().apply {
                write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                flush()
            }
        }
        val body = when {
            headers["transfer-encoding"]?.lowercase()?.contains("chunked") == true -> readChunked(input)
            headers.containsKey("content-length") -> {
                val length = headers["content-length"]!!.toIntOrNull()
                    ?: throw BadRequest(400, "bad content-length")
                if (length < 0) throw BadRequest(400, "bad content-length")
                if (length > MAX_BODY_BYTES) throw BadRequest(413, "body too large")
                readExactly(input, length)
            }
            else -> ByteArray(0)
        }
        return HttpRequest(parts[0].uppercase(), parts[1].substringBefore('?'), headers, body)
    }

    private fun readChunked(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLine(input) ?: throw BadRequest(400, "incomplete chunk")
            val size = sizeLine.substringBefore(';').trim().toIntOrNull(16)
                ?: throw BadRequest(400, "bad chunk size")
            if (size < 0) throw BadRequest(400, "bad chunk size")
            if (size == 0) break
            if (out.size() + size > MAX_BODY_BYTES) throw BadRequest(413, "body too large")
            out.write(readExactly(input, size))
            readLine(input) // the CRLF that ends the chunk
        }
        while (true) { // trailers, then the blank line
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
        }
        return out.toByteArray()
    }

    private fun readExactly(input: InputStream, length: Int): ByteArray {
        val buffer = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(buffer, read, length - read)
            if (n < 0) throw BadRequest(400, "incomplete body")
            read += n
        }
        return buffer
    }

    /** One CRLF- (or LF-) terminated line, or null at end of stream before any byte. */
    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (line.isEmpty()) null else line.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) line.append(b.toChar())
            if (line.length > MAX_HEADER_BYTES) throw BadRequest(431, "line too long")
        }
        return line.toString()
    }

    private fun write(client: Socket, response: HttpResponse) {
        val head = StringBuilder()
        head.append("HTTP/1.1 ").append(response.status).append(' ').append(reason(response.status)).append("\r\n")
        response.contentType?.let { head.append("Content-Type: ").append(it).append("\r\n") }
        for ((name, value) in response.headers) head.append(name).append(": ").append(value).append("\r\n")
        head.append("Content-Length: ").append(response.body.size).append("\r\n")
        head.append("Connection: close\r\n\r\n")
        client.getOutputStream().apply {
            write(head.toString().toByteArray(Charsets.ISO_8859_1))
            write(response.body)
            flush()
        }
    }

    private fun reason(status: Int) = when (status) {
        200 -> "OK"
        202 -> "Accepted"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        413 -> "Payload Too Large"
        431 -> "Request Header Fields Too Large"
        else -> if (status >= 500) "Internal Server Error" else "Status"
    }

    companion object {
        const val MAX_BODY_BYTES = 1 shl 20
        private const val MAX_HEADER_BYTES = 16 * 1024
        private const val MAX_CONNECTIONS = 8
        private const val READ_TIMEOUT_MS = 15_000
        private const val DRAIN_BYTES = 2 * MAX_BODY_BYTES
        private const val DRAIN_TIMEOUT_MS = 1_000
    }
}
