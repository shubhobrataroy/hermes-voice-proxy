package dev.hermesvoice.hermes

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.headers
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.encodedPath
import io.ktor.http.content.TextContent
import io.ktor.utils.io.readAvailable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Default factory used by the app. Every [HermesHttpClient] it builds owns the
 * [HttpClient] that [httpClient] returns, so [HermesApi.close] closes it.
 */
fun hermesApiFactory(
    httpClient: (HttpClientConfig<*>.() -> Unit) -> HttpClient,
): HermesApiFactory = { endpoint ->
    HermesHttpClient(endpoint, httpClient { followRedirects = false; install(HttpTimeout) }, ownsClient = true)
}

/**
 * Normalizes a root or `/p/<profile>` URL, rejecting unsupported paths,
 * queries and fragments. Assumes `http://` when no scheme was typed.
 */
data class ParsedServerUrl(val baseUrl: String, val route: String) {
    val url: String get() = baseUrl + if (route.isEmpty()) "" else "/p/$route"
}

fun normalizeServerUrl(input: String): String? = parseServerUrl(input)?.url

fun parseServerUrl(input: String): ParsedServerUrl? {
    var s = input.trim()
    if (s.isEmpty() || s.any { it.isWhitespace() }) return null
    if (!s.contains("://")) s = "http://$s"
    val schemeEnd = s.indexOf("://")
    val scheme = s.substring(0, schemeEnd).lowercase()
    if (scheme != "http" && scheme != "https") return null
    val suffix = s.substring(schemeEnd + 3).dropWhile { it != '/' && it != '?' && it != '#' }
    if ('?' in suffix || '#' in suffix) return null
    val path = suffix.trimEnd('/')
    val route = if (path.isEmpty()) "" else {
        if (!path.startsWith("/p/")) return null
        path.removePrefix("/p/").takeIf(::isValidProfileRoute) ?: return null
    }
    var authority = s.substring(schemeEnd + 3)
    val authorityEnd = authority.indexOfFirst { it == '/' || it == '?' || it == '#' }
    if (authorityEnd >= 0) authority = authority.substring(0, authorityEnd)
    authority = authority.substringAfterLast('@') // drop user info
    val host: String
    var portText: String? = null
    if (authority.startsWith("[")) {
        val close = authority.indexOf(']')
        if (close < 0) return null
        host = authority.substring(0, close + 1)
        val rest = authority.substring(close + 1)
        if (rest.isNotEmpty()) {
            if (!rest.startsWith(":")) return null
            portText = rest.substring(1)
        }
    } else {
        val colon = authority.lastIndexOf(':')
        if (colon >= 0) {
            host = authority.substring(0, colon)
            portText = authority.substring(colon + 1)
        } else {
            host = authority
        }
    }
    if (host.isEmpty()) return null
    var port: Int? = null
    if (!portText.isNullOrEmpty()) {
        if (!portText.all { it in '0'..'9' } || portText.length > 6) return null
        port = portText.toInt()
        if (port <= 0 || port > 65535) return null
    }
    return ParsedServerUrl("$scheme://${host.lowercase()}" + (if (port != null) ":$port" else ""), route)
}

/**
 * Ktor implementation of [HermesApi].
 *
 * [http] is supplied by the caller (the platform engine is the caller's
 * choice). Like the `http.Client` of the original implementation it is only
 * closed by [close] when this object owns it: pass `ownsClient = true` when
 * the client was created just for this instance (see [hermesApiFactory]);
 * the default `false` leaves a shared client open.
 */
/** Root is the empty route; named routes are a single safe canonical segment. */
fun isValidProfileRoute(route: String): Boolean =
    route.length in 1..64 && (route[0] in 'a'..'z' || route[0] in '0'..'9') &&
        route.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' } && route != "default"

fun profileUrl(baseUrl: String, route: String): String {
    require(route.isEmpty() || isValidProfileRoute(route))
    val base = parseServerUrl(baseUrl) ?: error("Invalid server URL")
    require(base.route.isEmpty())
    return ParsedServerUrl(base.baseUrl, route).url
}

class HermesHttpClient(
    override val endpoint: HermesEndpoint,
    private val http: HttpClient,
    private val ownsClient: Boolean = false,
    /** Timeout for connecting / receiving headers and for non-streaming GETs. */
    private val requestTimeout: Duration = REQUEST_TIMEOUT,
    private val log: (String) -> Unit = { println("HermesConnection: $it") },
) : HermesApi {

    private fun errorTypes(error: Throwable): String {
        val types = mutableListOf<String>()
        var current: Throwable? = error
        while (current != null && types.size < 5) {
            types.add(current::class.simpleName ?: "UnknownException")
            current = current.cause
        }
        return types.joinToString(" -> ")
    }

    private fun endpointUrl(path: String) = URLBuilder(endpoint.baseUrl).apply { encodedPath = encodedPath.trimEnd('/') + path }.build()

    private fun io.ktor.http.HeadersBuilder.standard(auth: Boolean, sse: Boolean) {
        append(HttpHeaders.Accept, if (sse) "text/event-stream" else "application/json")
        val key = endpoint.apiKey
        if (auth && !key.isNullOrEmpty()) append(HttpHeaders.Authorization, "Bearer $key")
    }

    // ---- non-streaming -------------------------------------------------------

    private suspend fun get(path: String, auth: Boolean = true): String {
        val started = TimeSource.Monotonic.markNow()
        log("GET $path started")
        try {
            val (status, body) = withTimeout(requestTimeout) {
                val res = http.get(endpointUrl(path)) { headers { standard(auth, sse = false) } }
                res.status.value to res.bodyAsText()
            }
            log("GET $path status=$status elapsed=${started.elapsedNow().inWholeMilliseconds}ms")
            throwIfBad(status, body)
            return body
        } catch (e: HermesException) {
            log("GET $path failed type=${errorTypes(e)} elapsed=${started.elapsedNow().inWholeMilliseconds}ms")
            throw e
        } catch (e: TimeoutCancellationException) {
            log("GET $path timed out elapsed=${started.elapsedNow().inWholeMilliseconds}ms")
            throw HermesUnreachable("Timed out connecting to the server.")
        } catch (e: CancellationException) {
            log("GET $path cancelled elapsed=${started.elapsedNow().inWholeMilliseconds}ms")
            throw e
        } catch (e: Exception) {
            log("GET $path failed type=${errorTypes(e)} elapsed=${started.elapsedNow().inWholeMilliseconds}ms")
            throw mapTransportError(e)
        }
    }

    override suspend fun health() {
        val body = get("/health", auth = endpoint.baseUrl.substringAfter("://").contains("/p/"))
        val j = decodeObject(body)
        val status = j["status"]
        if (status != null && status !is JsonNull && !(status is JsonPrimitive && status.isString && status.content == "ok")) {
            val shown = if (status is JsonPrimitive) status.content else status.toString()
            throw HermesProtocolError("Server health status: $shown")
        }
    }

    override suspend fun capabilities(): HermesCapabilities {
        val body = get("/v1/capabilities")
        return HermesCapabilities.fromJson(decodeObject(body))
    }

    override suspend fun checkAuth() {
        get("/v1/models")
    }

    // ---- streaming -----------------------------------------------------------

    override fun streamChat(
        messages: List<ChatTurnMessage>,
        sessionId: String?,
        idleTimeout: Duration,
        metadata: Map<String, String>,
    ): Flow<ChatStreamEvent> = channelFlow {
        val started = TimeSource.Monotonic.markNow()
        log("POST /v1/chat/completions started idleTimeout=${idleTimeout.inWholeMilliseconds}ms")
        val toSend = if (!sessionId.isNullOrEmpty()) {
            // The server loads history from its own session store when the
            // header is present; send system prompts plus only the new turn.
            messages.filter { it.role == "system" } + messages.last()
        } else {
            messages
        }
        val body = buildJsonObject {
            put("model", MODEL_NAME)
            put("stream", true)
            if (metadata.isNotEmpty()) {
                put("metadata", buildJsonObject { for ((k, v) in metadata) put(k, v) })
            }
            put(
                "messages",
                buildJsonArray {
                    for (m in toSend) {
                        add(
                            buildJsonObject {
                                put("role", m.role)
                                put("content", m.content)
                            },
                        )
                    }
                },
            )
        }.toString()

        var failure: Throwable? = null
        var headersTimedOut = false
        var requestJob: kotlinx.coroutines.Job? = null
        val watchdog = launch {
            delay(requestTimeout)
            headersTimedOut = true
            requestJob?.cancel()
        }
        requestJob = launch {
            try {
                http.prepareRequest {
                    method = HttpMethod.Post
                    url(endpointUrl("/v1/chat/completions"))
                    // The header watchdog and idle read timer already bound this stream.
                    timeout { socketTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
                    headers {
                        standard(auth = true, sse = true)
                        if (!sessionId.isNullOrEmpty()) append(SESSION_HEADER, sessionId)
                    }
                    setBody(TextContent(body, ContentType.Application.Json))
                }.execute { response ->
                    watchdog.cancel()
                    log("POST /v1/chat/completions status=${response.status.value} headersElapsed=${started.elapsedNow().inWholeMilliseconds}ms")
                    readResponse(response, idleTimeout) { send(it) }
                }
            } catch (e: CancellationException) {
                log("POST /v1/chat/completions cancelled headersTimedOut=$headersTimedOut elapsed=${started.elapsedNow().inWholeMilliseconds}ms")
                throw e
            } catch (e: Throwable) {
                log("POST /v1/chat/completions failed type=${errorTypes(e)} elapsed=${started.elapsedNow().inWholeMilliseconds}ms")
                failure = if (e is HermesException) e else mapTransportError(e)
            }
        }
        requestJob.join()
        watchdog.cancel()
        if (headersTimedOut) {
            log("POST /v1/chat/completions header timeout elapsed=${started.elapsedNow().inWholeMilliseconds}ms")
            throw HermesUnreachable("Timed out connecting to the server.")
        }
        failure?.let { throw it }
    }

    /** Handles one response: errors become exceptions, a good one is pumped through [SseParser]. */
    private suspend fun readResponse(
        response: HttpResponse,
        idleTimeout: Duration,
        send: suspend (ChatStreamEvent) -> Unit,
    ) {
        val status = response.status.value
        if (status < 200 || status >= 300) {
            val text = try {
                withTimeout(requestTimeout) { response.bodyAsText() }
            } catch (e: TimeoutCancellationException) {
                ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ""
            }
            throwIfBad(status, text)
            return
        }

        send(ChatStreamOpened(sessionId = header(response, SESSION_HEADER)))

        val parser = SseParser()
        val handler = FrameHandler(send)
        val channel = response.bodyAsChannel()
        val buffer = ByteArray(READ_BUFFER_SIZE)
        var bytesRead = 0L
        while (true) {
            // The idle timer restarts on every read, so any bytes at all
            // (keepalive comments, partial frames) keep the stream alive.
            val n = try {
                withTimeoutOrNull(idleTimeout) { channel.readAvailable(buffer) }
                    ?: throw HermesTimeout()
            } catch (e: HermesException) {
                log("chat stream read failed type=${errorTypes(e)} bytes=$bytesRead")
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("chat stream read failed type=${errorTypes(e)} bytes=$bytesRead")
                throw mapTransportError(e)
            }
            if (n < 0) {
                log("chat stream EOF bytes=$bytesRead sawEvent=${handler.sawEvent}")
                break
            }
            if (n == 0) continue
            bytesRead += n
            if (handler.feed { parser.addBytes(buffer, 0, n) }) {
                log("chat stream completed marker=DONE bytes=$bytesRead")
                return
            }
        }
        if (handler.feed { parser.close() }) return
        if (!handler.sawEvent) {
            throw HermesProtocolError("The connection closed before any reply arrived.")
        }
        handler.finish()
    }

    /** Turns [SseFrame]s into [ChatStreamEvent]s; failures are thrown. */
    private class FrameHandler(private val send: suspend (ChatStreamEvent) -> Unit) {
        var sawEvent = false
            private set
        private var finishReason: String? = null

        /** Parses with [frames] and handles each frame. Returns true when the stream ended with `[DONE]`. */
        suspend fun feed(frames: () -> List<SseFrame>): Boolean {
            val list = try {
                frames()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw if (e is HermesException) e else HermesProtocolError()
            }
            for (f in list) {
                if (handleFrame(f)) return true
            }
            return false
        }

        suspend fun finish() {
            send(ChatStreamDone(finishReason = finishReason))
        }

        private suspend fun emit(e: ChatStreamEvent) {
            sawEvent = true
            send(e)
        }

        /** Returns true when the frame ended the stream. */
        private suspend fun handleFrame(f: SseFrame): Boolean {
            if (f.isComment) {
                emit(ChatKeepAlive)
                return false
            }
            val data = f.data.trim()
            if (data == "[DONE]") {
                finish()
                return true
            }
            if (data.isEmpty()) return false
            val decoded: JsonElement = try {
                Json.parseToJsonElement(data)
            } catch (e: IllegalArgumentException) {
                throw HermesProtocolError("Malformed JSON in event stream.")
            }
            val json = decoded as? JsonObject ?: throw HermesProtocolError("Unexpected event payload.")
            val err = json["error"]?.takeUnless { it is JsonNull }
            if (err != null || f.event == "error") {
                throw HermesProtocolError(errorMessage(err ?: json) ?: "The server reported an error.")
            }
            if (f.event == "hermes.tool.progress") {
                val tool = firstPresent(json, "tool", "tool_name", "name")
                emit(
                    ChatToolProgress(
                        toolName = string(tool) ?: "tool",
                        status = string(json["status"]),
                        preview = string(json["label"]) ?: string(json["preview"]),
                    ),
                )
                return false
            }
            if (f.event == "hermes.status") {
                val text = string(json["text"])
                if (text != null && text.trim().isNotEmpty()) {
                    emit(ChatStatus(kind = string(json["kind"]) ?: "", text = text.trim()))
                }
                return false
            }
            if (!f.event.isNullOrEmpty()) return false // other named events
            val choices = json["choices"] as? JsonArray
            val choice = choices?.firstOrNull() as? JsonObject
            if (choice != null) {
                val delta = choice["delta"] as? JsonObject
                if (delta != null) {
                    val content = string(delta["content"])
                    val reasoning = string(delta["reasoning_content"])
                    if (!reasoning.isNullOrEmpty()) emit(ChatReasoningDelta(reasoning))
                    if (!content.isNullOrEmpty()) emit(ChatTextDelta(content))
                }
                string(choice["finish_reason"])?.let { finishReason = it }
            }
            return false
        }
    }

    /**
     * Closes the Ktor client when this object owns it (see the constructor).
     */
    override fun close() {
        if (ownsClient) http.close()
    }

    companion object {
        /** Model name sent with chat requests. */
        const val MODEL_NAME = "hermes-agent"

        /** Timeout for connecting / receiving headers and for non-streaming GETs. */
        val REQUEST_TIMEOUT: Duration = 10.seconds

        private const val SESSION_HEADER = "X-Hermes-Session-Id"
        private const val READ_BUFFER_SIZE = 8192

        // ---- helpers ---------------------------------------------------------

        private fun header(response: HttpResponse, name: String): String? {
            val v = response.headers[name]?.trim()
            return if (v.isNullOrEmpty()) null else v
        }

        /** The first of [keys] that is present and not JSON null. */
        private fun firstPresent(json: JsonObject, vararg keys: String): JsonElement? {
            for (k in keys) {
                val v = json[k]
                if (v != null && v !is JsonNull) return v
            }
            return null
        }

        /** The value when [e] is a JSON string, else null. */
        private fun string(e: JsonElement?): String? =
            (e as? JsonPrimitive)?.takeIf { it.isString }?.content

        private fun decodeObject(body: String): JsonObject {
            try {
                val d = Json.parseToJsonElement(body)
                if (d is JsonObject) return d
            } catch (e: IllegalArgumentException) {
                // fall through
            }
            throw HermesProtocolError()
        }

        private fun throwIfBad(status: Int, body: String) {
            if (status in 200..299) return
            if (status == 401 || status == 403) throw HermesUnauthorized()
            var msg: String? = null
            try {
                msg = errorMessage(Json.parseToJsonElement(body))
            } catch (e: Exception) {
                // no usable message
            }
            throw HermesHttpError(status, msg)
        }

        /**
         * Extracts a message from `{"error": {"message": ...}}`, `{"error": "..."}`
         * or `{"message": ...}`.
         */
        private fun errorMessage(decoded: JsonElement?): String? {
            if (decoded is JsonObject) {
                val e = decoded["error"]
                string(e)?.takeIf { it.isNotEmpty() }?.let { return it }
                if (e is JsonObject) string(e["message"])?.takeIf { it.isNotEmpty() }?.let { return it }
                string(decoded["message"])?.takeIf { it.isNotEmpty() }?.let { return it }
            } else {
                string(decoded)?.takeIf { it.isNotEmpty() }?.let { return it }
            }
            return null
        }

        /**
         * Network failures (including TLS) are [IOException]s on every platform
         * engine; timeouts are recognised by name because each engine has its own type.
         */
        private fun mapTransportError(e: Throwable): HermesException = when {
            e is HermesException -> e
            e::class.simpleName?.contains("Timeout") == true ->
                HermesUnreachable("Timed out connecting to the server.")
            e is IOException -> HermesUnreachable()
            else -> HermesUnreachable("Connection failed: $e")
        }
    }
}
