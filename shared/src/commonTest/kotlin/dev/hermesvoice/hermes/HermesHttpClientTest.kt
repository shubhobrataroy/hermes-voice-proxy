package dev.hermesvoice.hermes

import dev.hermesvoice.chat.ConversationController
import dev.hermesvoice.chat.ConversationState
import dev.hermesvoice.chat.a2ui.ReplyComponent
import dev.hermesvoice.chat.a2ui.ReplySurface
import dev.hermesvoice.testing.InMemoryConversationStore
import kotlinx.coroutines.test.runCurrent
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headers
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.writeFully
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.Json

private const val BASE = "http://hermes.test:8642"

private fun ep(key: String? = "secret") = HermesEndpoint(baseUrl = BASE, apiKey = key)

private fun b(s: String): ByteArray = s.encodeToByteArray()

private fun chunk(content: String, finish: String? = null): String {
    val payload = buildJsonObject {
        putJsonArray("choices") {
            add(
                buildJsonObject {
                    put("index", 0)
                    put(
                        "delta",
                        if (content.isEmpty()) JsonObject(emptyMap()) else buildJsonObject { put("content", content) },
                    )
                    put("finish_reason", if (finish == null) JsonNull else JsonPrimitive(finish))
                },
            )
        }
    }
    return "data: $payload\n\n"
}

private fun MockRequestHandleScope.sse(
    body: ByteReadChannel,
    status: Int = 200,
    extra: Map<String, String> = emptyMap(),
) = respond(
    content = body,
    status = HttpStatusCode.fromValue(status),
    headers = headers {
        append(HttpHeaders.ContentType, "text/event-stream")
        extra.forEach { (k, v) -> append(k, v) }
    },
)

private fun MockRequestHandleScope.sse(
    body: String,
    extra: Map<String, String> = emptyMap(),
) = sse(ByteReadChannel(b(body)), extra = extra)

private fun MockRequestHandleScope.jsonResp(status: Int, body: String) = respond(
    content = body,
    status = HttpStatusCode.fromValue(status),
    headers = headers { append(HttpHeaders.ContentType, "application/json") },
)

/**
 * The mock engine runs on the test scheduler, so the engine, the client under
 * test and the virtual clock all advance together.
 */
private fun TestScope.clientFor(
    key: String? = "secret",
    handler: suspend MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData,
): HermesHttpClient {
    val config = MockEngineConfig().apply {
        dispatcher = StandardTestDispatcher(testScheduler)
        addHandler(handler)
    }
    return HermesHttpClient(ep(key), HttpClient(MockEngine(config)))
}

private val userMsg = ChatTurnMessage(role = "user", content = "hi")

private fun HttpRequestData.bodyJson(): JsonObject =
    Json.parseToJsonElement((body as TextContent).text).jsonObject

private suspend fun Flow<ChatStreamEvent>.collectCatching(): Pair<List<ChatStreamEvent>, Throwable?> {
    val events = mutableListOf<ChatStreamEvent>()
    var error: Throwable? = null
    try {
        collect { events.add(it) }
    } catch (e: Exception) {
        error = e
    }
    return events to error
}

/** Real-time wait for effects that happen on engine threads. */
private suspend fun awaitTrue(what: String, cond: () -> Boolean) {
    withContext(Dispatchers.Default) {
        try {
            withTimeout(5_000) { while (!cond()) delay(10) }
        } catch (e: TimeoutCancellationException) {
            throw AssertionError("Timed out waiting for: $what")
        }
    }
}

class HermesHttpClientTest {
    @Test
    fun selectedChoiceTravelsThroughHttpWithSessionAndProducesFollowUp() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val surface = ReplySurface("times", "2:30 PM", listOf(
            ReplyComponent.Column("root", listOf("choice")),
            ReplyComponent.Button("choice", "label", "select", mapOf("slot" to "14:30")),
            ReplyComponent.Text("label", "2:30 PM"),
        ), ReplySurface.CHOICES_CATALOG)
        val client = clientFor { request ->
            requests += request
            val answer = if (requests.size == 1) "Two openings.\n```a2ui\n${surface.encode()}\n```\n"
                else "What would you like to schedule?"
            sse(chunk(answer) + chunk("", "stop") + "data: [DONE]\n\n", mapOf("X-Hermes-Session-Id" to "session"))
        }
        val controller = ConversationController(ConversationState(), { client }, InMemoryConversationStore(), backgroundScope)
        controller.send("Openings?")
        runCurrent()
        val card = controller.state.value.messages.last()
        assertEquals("Two openings.\n", card.text)
        controller.selectReplyChoice(card.id, "choice")
        runCurrent()
        assertEquals(2, requests.size)
        assertEquals("session", requests[1].headers["X-Hermes-Session-Id"])
        val content = requests[1].bodyJson()["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonPrimitive.content
        val action = Json.parseToJsonElement(content).jsonObject["action"]!!.jsonObject
        assertEquals("choice", action["sourceComponentId"]!!.jsonPrimitive.content)
        assertEquals("14:30", action["context"]!!.jsonObject["slot"]!!.jsonPrimitive.content)
        assertEquals("What would you like to schedule?", controller.state.value.messages.last().text)
        controller.dispose()
        client.close()
    }

    @Test
    fun diagnosticsIdentifyFailuresWithoutExposingSecrets() = runTest {
        val logs = mutableListOf<String>()
        val http = HttpClient(MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { throw IOException("secret private-message") }
        }))
        val client = HermesHttpClient(ep(), http, log = logs::add)
        try { client.health() } catch (_: HermesUnreachable) { }
        assertTrue(logs.any { it.contains("/health") && it.contains("IOException") })
        assertTrue(logs.none { it.contains("secret") || it.contains("private-message") })
        http.close()
    }

    @Test
    fun diagnosticsReportStreamTerminationWithoutLoggingMessages() = runTest {
        val logs = mutableListOf<String>()
        val http = HttpClient(MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { sse("data: [DONE]\n\n") }
        }))
        val client = HermesHttpClient(ep(), http, log = { logs.add(it) })
        client.streamChat(listOf(ChatTurnMessage("user", "private-message"))).toList()
        assertTrue(logs.any { it.contains("status=200") })
        assertTrue(logs.any { it.contains("marker=DONE") })
        assertTrue(logs.none { it.contains("secret") || it.contains("private-message") })
        http.close()
    }

    // ---- normalizeServerUrl ------------------------------------------------

    @Test
    fun normalizeAddsSchemeAndPreservesProfileRoute() {
        assertEquals("http://192.168.1.5:8642", normalizeServerUrl("  192.168.1.5:8642 "))
        assertEquals("http://localhost:8642", normalizeServerUrl("localhost:8642/"))
        assertNull(normalizeServerUrl("http://host:8642/v1"))
        assertEquals("https://example.com/p/coding", normalizeServerUrl("https://example.com/p/coding/"))
        assertEquals("http://host:1", normalizeServerUrl("HTTP://Host:1//"))
        assertEquals("http://myhost", normalizeServerUrl("myhost"))
    }

    @Test
    fun parsedProfileUrlSeparatesHostAndRoute() {
        val parsed = parseServerUrl("HTTPS://Example.com:8443/p/coding/")!!
        assertEquals("https://example.com:8443", parsed.baseUrl)
        assertEquals("coding", parsed.route)
        assertEquals("https://example.com:8443/p/coding", parsed.url)
        assertEquals("", parseServerUrl("https://example.com")!!.route)
    }

    @Test
    fun normalizeRejectsUnusableInput() {
        assertNull(normalizeServerUrl(""))
        assertNull(normalizeServerUrl("   "))
        assertNull(normalizeServerUrl("ftp://host"))
        assertNull(normalizeServerUrl("http://"))
        assertNull(normalizeServerUrl("has space"))
        assertNull(normalizeServerUrl("host:99999"))
    }

    @Test
    fun namedProfileRoutesEveryRequestAndKeepsItsBearer() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val http = HttpClient(MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                requests += request
                when (request.url.encodedPath.substringAfterLast('/')) {
                    "health" -> jsonResp(200, """{"status":"ok"}""")
                    "models" -> jsonResp(200, """{"data":[]}""")
                    "capabilities" -> jsonResp(200, """{"features":{}}""")
                    else -> sse("data: [DONE]\n\n")
                }
            }
        }))
        val c = HermesHttpClient(HermesEndpoint("$BASE/p/coding", "coding-key"), http)
        c.health()
        c.checkAuth()
        c.capabilities()
        c.streamChat(listOf(ChatTurnMessage("user", "synthetic"))).toList()
        assertEquals(listOf("/p/coding/health", "/p/coding/v1/models", "/p/coding/v1/capabilities", "/p/coding/v1/chat/completions"), requests.map { it.url.encodedPath })
        requests.forEach { assertEquals("Bearer coding-key", it.headers["Authorization"]) }
        http.close()
    }

    @Test
    fun invalidProfileRoutesCannotBecomeRootRequests() {
        for (path in listOf("/p/-coding", "/p/_coding", "/p/Coding", "/p/default", "/p/a/b", "/p/%2e%2e", "/p/" + "a".repeat(65), "/other")) {
            assertNull(normalizeServerUrl(BASE + path), path)
        }
    }

    @Test
    fun namedProfileFailuresNeverRetryAtRoot() = runTest {
        for (status in listOf(401, 403, 404)) {
            val requests = mutableListOf<String>()
            val http = HttpClient(MockEngine(MockEngineConfig().apply {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    requests += request.url.encodedPath
                    jsonResp(status, "{}")
                }
            }))
            val result = dev.hermesvoice.connection.ServerProbe({ endpoint -> HermesHttpClient(endpoint, http) })
                .probe("$BASE/p/missing", "synthetic-key")
            assertFalse(result.ok)
            assertEquals(listOf("/p/missing/health"), requests)
            http.close()
        }
    }

    @Test
    fun rejectedProfileKeyStopsAfterAuthenticatedModelsCheck() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val http = HttpClient(MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                requests += request
                if (request.url.encodedPath.endsWith("/health")) jsonResp(200, """{"status":"ok"}""")
                else jsonResp(401, "{}")
            }
        }))
        val result = dev.hermesvoice.connection.ServerProbe({ endpoint -> HermesHttpClient(endpoint, http) })
            .probe("$BASE/p/coding", "wrong-key")
        assertTrue(result.needsKey)
        assertEquals(listOf("/p/coding/health", "/p/coding/v1/models"), requests.map { it.url.encodedPath })
        requests.forEach { assertEquals("Bearer wrong-key", it.headers["Authorization"]) }
        http.close()
    }

    // ---- GET endpoints -----------------------------------------------------

    @Test
    fun healthOkSendsNoAuthHeader() = runTest {
        var seen: HttpRequestData? = null
        val c = clientFor { r ->
            seen = r
            jsonResp(200, """{"status":"ok"}""")
        }
        c.health()
        assertEquals("/health", seen!!.url.encodedPath)
        assertFalse(seen!!.headers.contains("Authorization"))
    }

    @Test
    fun healthNonOkBodyIsProtocolErrorGarbageToo() = runTest {
        val c1 = clientFor { jsonResp(200, """{"status":"down"}""") }
        assertFailsWithType<HermesProtocolError> { c1.health() }
        val c2 = clientFor { sse("<html>") }
        assertFailsWithType<HermesProtocolError> { c2.health() }
    }

    @Test
    fun capabilitiesParsesFlagsAndSendsBearer() = runTest {
        var seen: HttpRequestData? = null
        val c = clientFor { r ->
            seen = r
            jsonResp(
                200,
                """{"features":{"audio_api":true,"realtime_voice":false,""" +
                    """"session_chat_streaming":true,"run_stop":true}}""",
            )
        }
        val caps = c.capabilities()
        assertEquals("/v1/capabilities", seen!!.url.encodedPath)
        assertEquals("Bearer secret", seen!!.headers["Authorization"])
        assertTrue(caps.audioApi)
        assertFalse(caps.realtimeVoice)
        assertTrue(caps.chatStreaming)
        assertTrue(caps.runStop)
        assertFalse(caps.runSteer)
        assertTrue(caps.hasNativeVoice)
    }

    @Test
    fun checkAuthOk401403() = runTest {
        val ok = clientFor { jsonResp(200, """{"data":[]}""") }
        ok.checkAuth()
        for (st in listOf(401, 403)) {
            val c = clientFor { jsonResp(st, """{"error":{"message":"Invalid"}}""") }
            assertFailsWithType<HermesUnauthorized> { c.checkAuth() }
        }
    }

    @Test
    fun otherNon2xxCarriesServerMessage() = runTest {
        val c = clientFor { jsonResp(500, """{"error":{"message":"boom"}}""") }
        val e = assertFailsWithType<HermesHttpError> { c.capabilities() }
        assertEquals(500, e.statusCode)
        assertEquals("boom", e.message)
        val c2 = clientFor { jsonResp(502, """{"error":"plain"}""") }
        val e2 = assertFailsWithType<HermesHttpError> { c2.checkAuth() }
        assertEquals("plain", e2.message)
    }

    @Test
    fun connectionFailuresMapToHermesUnreachable() = runTest {
        // Network failures (socket, client, TLS handshake) are all IOExceptions.
        class HandshakeException(m: String) : IOException(m)
        val errors = listOf<Exception>(IOException("refused"), IOException("nope"), HandshakeException("tls"))
        for (err in errors) {
            val c = clientFor { throw err }
            assertFailsWithType<HermesUnreachable> { c.health() }
            assertFailsWithType<HermesUnreachable> { c.checkAuth() }
        }
    }

    // ---- streamChat --------------------------------------------------------

    @Test
    fun happyPathOrderKeepalivesSessionIdHeader() = runTest {
        val c = clientFor {
            sse(
                ": keepalive\n\n" + chunk("") + ": keepalive\n\n" + chunk("Hel") + chunk("lo") +
                    chunk("", finish = "stop") + "data: [DONE]\n\n",
                extra = mapOf("X-Hermes-Session-Id" to "sess-1"),
            )
        }
        val ev = c.streamChat(listOf(userMsg)).toList()
        assertIs<ChatStreamOpened>(ev.first())
        assertEquals("sess-1", (ev.first() as ChatStreamOpened).sessionId)
        assertIs<ChatStreamDone>(ev.last())
        assertEquals("stop", (ev.last() as ChatStreamDone).finishReason)
        assertEquals(2, ev.count { it is ChatKeepAlive })
        assertEquals(listOf("Hel", "lo"), ev.filterIsInstance<ChatTextDelta>().map { it.text })
        assertEquals(1, ev.count { it is ChatStreamOpened })
        assertEquals(1, ev.count { it is ChatStreamDone })
    }

    @Test
    fun metadataIsSentAsAFlatObjectAndLeftOutWhenEmpty() = runTest {
        val bodies = mutableListOf<JsonObject>()
        val c = clientFor { r ->
            bodies += r.bodyJson()
            sse("data: [DONE]\n\n")
        }
        c.streamChat(listOf(userMsg), metadata = mapOf("gateway" to "hermes-voice-proxy", "input_mode" to "speech")).toList()
        c.streamChat(listOf(userMsg)).toList()
        val meta = bodies[0]["metadata"]!!.jsonObject
        assertEquals("hermes-voice-proxy", meta["gateway"]!!.jsonPrimitive.content)
        assertEquals("speech", meta["input_mode"]!!.jsonPrimitive.content)
        assertFalse(bodies[1].containsKey("metadata"))
    }

    @Test
    fun firstTurnFullMessagesBearerNoSessionHeader() = runTest {
        var seen: HttpRequestData? = null
        var body: JsonObject? = null
        val c = clientFor { r ->
            seen = r
            body = r.bodyJson()
            sse("data: [DONE]\n\n")
        }
        // Only a DONE: nothing but Opened was received before DONE -> Done ok.
        val ev = c.streamChat(
            listOf(
                ChatTurnMessage("system", "be brief"),
                ChatTurnMessage("user", "one"),
                ChatTurnMessage("assistant", "a"),
                ChatTurnMessage("user", "two"),
            ),
        ).toList()
        assertIs<ChatStreamDone>(ev.last())
        assertEquals(HttpMethod.Post, seen!!.method)
        assertEquals("/v1/chat/completions", seen!!.url.encodedPath)
        assertEquals("Bearer secret", seen!!.headers["Authorization"])
        assertEquals("text/event-stream", seen!!.headers["Accept"])
        assertFalse(seen!!.headers.contains("X-Hermes-Session-Id"))
        assertEquals("application/json", seen!!.body.contentType.toString())
        assertEquals("hermes-agent", body!!["model"]!!.jsonPrimitive.content)
        assertEquals(true, body!!["stream"]!!.jsonPrimitive.boolean)
        assertEquals(
            listOf("be brief", "one", "a", "two"),
            body!!["messages"]!!.jsonArray.map { it.jsonObject["content"]!!.jsonPrimitive.content },
        )
        assertEquals(
            listOf("system", "user", "assistant", "user"),
            body!!["messages"]!!.jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content },
        )
    }

    @Test
    fun followUpTurnSessionHeaderAndOnlySystemPlusNewMessage() = runTest {
        var seen: HttpRequestData? = null
        var body: JsonObject? = null
        val c = clientFor { r ->
            seen = r
            body = r.bodyJson()
            sse(chunk("x") + "data: [DONE]\n\n", extra = mapOf("x-hermes-session-id" to "sess-1"))
        }
        val ev = c.streamChat(
            sessionId = "sess-1",
            messages = listOf(
                ChatTurnMessage("system", "be brief"),
                ChatTurnMessage("user", "one"),
                ChatTurnMessage("assistant", "a"),
                ChatTurnMessage("user", "two"),
            ),
        ).toList()
        assertEquals("sess-1", seen!!.headers["X-Hermes-Session-Id"])
        assertEquals(
            listOf("be brief", "two"),
            body!!["messages"]!!.jsonArray.map { it.jsonObject["content"]!!.jsonPrimitive.content },
        )
        assertEquals("sess-1", (ev.first() as ChatStreamOpened).sessionId)
    }

    @Test
    fun wholeReplyInOneBigChunkWithAllFrames() = runTest {
        val all = ": keepalive\n\n${chunk("Whole ")}${chunk("reply")}${chunk("", finish = "stop")}data: [DONE]\n\n"
        val c = clientFor { sse(all) }
        val ev = c.streamChat(listOf(userMsg)).toList()
        assertEquals(
            listOf(
                ChatStreamOpened::class,
                ChatKeepAlive::class,
                ChatTextDelta::class,
                ChatTextDelta::class,
                ChatStreamDone::class,
            ),
            ev.map { it::class },
        )
        assertNull((ev.first() as ChatStreamOpened).sessionId)
    }

    @Test
    fun toolProgressFrame() = runTest {
        val payload = buildJsonObject {
            put("tool", "web_search")
            put("emoji", "x")
            put("label", "search: cats")
            put("toolCallId", "c1")
            put("status", "running")
        }
        val frame = "event: hermes.tool.progress\ndata: $payload\n\n"
        val c = clientFor { sse("$frame${chunk("ok")}data: [DONE]\n\n") }
        val ev = c.streamChat(listOf(userMsg)).toList()
        val tp = ev.filterIsInstance<ChatToolProgress>().single()
        assertEquals("web_search", tp.toolName)
        assertEquals("running", tp.status)
        assertEquals("search: cats", tp.preview)
        // Tool frame must not be mistaken for text.
        assertEquals("ok", ev.filterIsInstance<ChatTextDelta>().single().text)
    }

    @Test
    fun http401OnStreamErrorsBeforeOpened() = runTest {
        val c = clientFor { jsonResp(401, """{"error":{"message":"Invalid gateway API key"}}""") }
        val (events, error) = c.streamChat(listOf(userMsg)).collectCatching()
        assertTrue(events.isEmpty())
        assertIs<HermesUnauthorized>(error)
    }

    @Test
    fun http500OnStreamIsHttpErrorWithMessageNoOpened() = runTest {
        val c = clientFor { jsonResp(500, """{"error":{"message":"kaput"}}""") }
        val (events, error) = c.streamChat(listOf(userMsg)).collectCatching()
        assertTrue(events.isEmpty())
        assertIs<HermesHttpError>(error)
        assertEquals(500, error.statusCode)
        assertEquals("kaput", error.message)
    }

    @Test
    fun connectionFailureIsHermesUnreachable() = runTest {
        val c = clientFor { throw IOException("x") }
        val (_, error) = c.streamChat(listOf(userMsg)).collectCatching()
        assertIs<HermesUnreachable>(error)
    }

    @Test
    fun errorObjectInAFrameBecomesAStreamError() = runTest {
        val err = buildJsonObject { putJsonObject("error") { put("message", "model exploded") } }
        val c = clientFor { sse("${chunk("partial")}data: $err\n\n") }
        val (events, error) = c.streamChat(listOf(userMsg)).collectCatching()
        assertEquals(1, events.count { it is ChatTextDelta })
        assertTrue(events.none { it is ChatStreamDone })
        assertIs<HermesException>(error)
        assertEquals("model exploded", error.message)
    }

    @Test
    fun malformedJsonFrameIsProtocolError() = runTest {
        val c = clientFor { sse("data: {not json\n\n") }
        val (_, error) = c.streamChat(listOf(userMsg)).collectCatching()
        assertIs<HermesProtocolError>(error)
    }

    @Test
    fun closeWithoutDoneAfterEventsIsDoneNull() = runTest {
        val c = clientFor { sse(chunk("abc")) }
        val ev = c.streamChat(listOf(userMsg)).toList()
        assertIs<ChatStreamDone>(ev.last())
        assertNull((ev.last() as ChatStreamDone).finishReason)
        assertEquals("abc", ev.filterIsInstance<ChatTextDelta>().single().text)
    }

    @Test
    fun closeWithoutDoneAndTrailingBlankLineStillParses() = runTest {
        val c = clientFor { sse(chunk("abc").trimEnd()) }
        val ev = c.streamChat(listOf(userMsg)).toList()
        assertEquals("abc", ev.filterIsInstance<ChatTextDelta>().single().text)
        assertIs<ChatStreamDone>(ev.last())
    }

    @Test
    fun closeWithNothingButOpenedIsProtocolError() = runTest {
        val c = clientFor { sse(ByteReadChannel(ByteArray(0))) }
        val (events, error) = c.streamChat(listOf(userMsg)).collectCatching()
        assertIs<ChatStreamOpened>(events.single())
        assertIs<HermesProtocolError>(error)
    }

    @Test
    fun idleTimeoutFiresWhenNothingArrives() = runTest {
        val ctrl = ByteChannel()
        val c = clientFor { sse(ctrl) }
        val (events, error) = c.streamChat(listOf(userMsg), idleTimeout = 50.milliseconds).collectCatching()
        assertIs<ChatStreamOpened>(events.single())
        assertIs<HermesTimeout>(error)
        ctrl.flushAndClose()
    }

    @Test
    fun keepalivesKeepTheStreamAlivePastTheIdleTimeout() = runTest {
        val ctrl = ByteChannel()
        val c = clientFor { sse(ctrl) }
        val events = mutableListOf<ChatStreamEvent>()
        val done = launch {
            c.streamChat(listOf(userMsg), idleTimeout = 80.milliseconds).collect { events.add(it) }
        }
        // 6 keepalives 30 ms apart = 180 ms > 80 ms idle timeout.
        repeat(6) {
            delay(30.milliseconds)
            ctrl.writeFully(b(": keepalive\n\n"))
            ctrl.flush()
        }
        ctrl.writeFully(b("${chunk("late")}data: [DONE]\n\n"))
        ctrl.flushAndClose()
        done.join()
        assertEquals(6, events.count { it is ChatKeepAlive })
        assertEquals("late", events.filterIsInstance<ChatTextDelta>().single().text)
        assertIs<ChatStreamDone>(events.last())
    }

    @Test
    fun partialBytesNoCompleteFrameAlsoResetTheIdleTimer() = runTest {
        val ctrl = ByteChannel()
        val c = clientFor { sse(ctrl) }
        val events = mutableListOf<ChatStreamEvent>()
        val done = launch {
            c.streamChat(listOf(userMsg), idleTimeout = 80.milliseconds).collect { events.add(it) }
        }
        val frame = b("${chunk("slow")}data: [DONE]\n\n")
        var i = 0
        while (i < frame.size) {
            val end = if (i + 20 > frame.size) frame.size else i + 20
            ctrl.writeFully(frame.copyOfRange(i, end))
            ctrl.flush()
            delay(30.milliseconds)
            i += 20
        }
        ctrl.flushAndClose()
        done.join()
        assertEquals("slow", events.filterIsInstance<ChatTextDelta>().single().text)
    }

    @Test
    fun cancellingTheCollectorCancelsTheUnderlyingByteStream() = runTest {
        val ctrl = ByteChannel()
        val c = clientFor { sse(ctrl) }
        val got = CompletableDeferred<Unit>()
        val job = launch {
            c.streamChat(listOf(userMsg)).collect {
                if (it is ChatTextDelta && !got.isCompleted) got.complete(Unit)
            }
        }
        delay(10.milliseconds)
        ctrl.writeFully(b(chunk("hi")))
        ctrl.flush()
        got.await()
        assertNull(ctrl.closedCause)
        job.cancel()
        job.join()
        awaitTrue("the response byte channel to be cancelled") { ctrl.closedCause != null }
    }

    @Test
    fun cancellingBeforeHeadersArriveAbortsTheRequest() = runTest {
        val started = CompletableDeferred<Unit>()
        val handlerCancelled = CompletableDeferred<Unit>()
        val c = clientFor {
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                handlerCancelled.complete(Unit)
            }
        }
        val job = launch { c.streamChat(listOf(userMsg)).collect { } }
        started.await()
        job.cancel()
        withContext(Dispatchers.Default) { withTimeout(5_000) { handlerCancelled.await() } }
        assertTrue(handlerCancelled.isCompleted)
    }

    @Test
    fun noApiKeyMeansNoAuthorizationHeader() = runTest {
        var seen: HttpRequestData? = null
        val c = clientFor(key = null) { r ->
            seen = r
            sse(chunk("x") + "data: [DONE]\n\n")
        }
        c.streamChat(listOf(userMsg)).toList()
        assertFalse(seen!!.headers.contains("Authorization"))
    }

    // ---- ownership of the Ktor client --------------------------------------

    @Test
    fun closeOnlyClosesAnOwnedClient() = runTest {
        val shared = HttpClient(MockEngine { jsonResp(200, "{}") })
        HermesHttpClient(ep(), shared).close()
        assertTrue(shared.isActive)
        val owned = HttpClient(MockEngine { jsonResp(200, "{}") })
        HermesHttpClient(ep(), owned, ownsClient = true).close()
        assertFalse(owned.isActive)
        val built = mutableListOf<HttpClient>()
        val api = hermesApiFactory { configure ->
            HttpClient(MockEngine { jsonResp(200, "{}") }, configure).also { built.add(it) }
        }(ep())
        api.close()
        assertEquals(1, built.size)
        assertFalse(built.single().isActive)
    }
}

private suspend inline fun <reified T : Throwable> assertFailsWithType(block: () -> Unit): T {
    try {
        block()
    } catch (e: Throwable) {
        if (e is T) return e
        throw AssertionError("Expected ${T::class.simpleName} but got $e", e)
    }
    throw AssertionError("Expected ${T::class.simpleName} but nothing was thrown")
}
