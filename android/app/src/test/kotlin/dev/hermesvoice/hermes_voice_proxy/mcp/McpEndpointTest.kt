package dev.hermesvoice.hermes_voice_proxy.mcp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZoneId
import java.time.ZonedDateTime

/** The endpoint over a real socket, as Hermes reaches it. */
class McpEndpointTest {
    private val schedule = MemorySchedule()
    private val now = ZonedDateTime.of(2026, 11, 21, 22, 15, 0, 0, ZoneId.of("Asia/Dhaka"))
    private val server = HttpServer(
        McpEndpoint({ "secret-key" }, ScheduleTools(schedule, now = { now }, newId = { "k1" }))::handle,
    )
    private var port = 0

    @Before fun start() { port = server.start(0) }

    @After fun stop() = server.stop()

    private class Reply(val status: Int, val body: String, val contentType: String?)

    private fun send(
        body: String?,
        method: String = "POST",
        key: String? = "secret-key",
        path: String = "/mcp",
        chunked: Boolean = false,
    ): Reply {
        val connection = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.setRequestProperty("Accept", "application/json, text/event-stream")
        if (key != null) connection.setRequestProperty("Authorization", "Bearer $key")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            if (chunked) connection.setChunkedStreamingMode(7)
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = connection.responseCode
        val stream = if (status >= 400) connection.errorStream else connection.inputStream
        val text = stream?.use { String(it.readBytes()) } ?: ""
        return Reply(status, text, connection.contentType)
    }

    private fun rpc(method: String, params: JSONObject? = null, id: Any = 1, chunked: Boolean = false): JSONObject {
        val message = JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method)
        if (params != null) message.put("params", params)
        val reply = send(message.toString(), chunked = chunked)
        assertEquals(200, reply.status)
        assertEquals("application/json", reply.contentType)
        return JSONObject(reply.body)
    }

    @Test fun `initialize echoes a known protocol version`() {
        val reply = rpc("initialize", JSONObject().put("protocolVersion", "2025-03-26"), id = "_probe")
        assertEquals("_probe", reply.getString("id"))
        val result = reply.getJSONObject("result")
        assertEquals("2025-03-26", result.getString("protocolVersion"))
        assertTrue(result.getJSONObject("capabilities").has("tools"))
        assertEquals("hermes-voice-phone", result.getJSONObject("serverInfo").getString("name"))
    }

    @Test fun `initialize offers its own version for one it does not know`() {
        val result = rpc("initialize", JSONObject().put("protocolVersion", "2099-01-01")).getJSONObject("result")
        assertEquals(McpEndpoint.PROTOCOL_VERSIONS.first(), result.getString("protocolVersion"))
    }

    @Test fun `notifications are accepted without a body`() {
        val reply = send("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        assertEquals(202, reply.status)
        assertEquals("", reply.body)
    }

    @Test fun `tools are listed and callable, also with a chunked body`() {
        val tools = rpc("tools/list").getJSONObject("result").getJSONArray("tools")
        assertEquals(5, tools.length())

        val params = JSONObject().put("name", "set_alarm")
            .put("arguments", JSONObject().put("time", "07:30").put("label", "Wake up"))
        val result = rpc("tools/call", params, id = 7, chunked = true).getJSONObject("result")
        assertFalse(result.getBoolean("isError"))
        val content = result.getJSONArray("content").getJSONObject(0)
        assertEquals("text", content.getString("type"))
        assertTrue(content.getString("text").contains("Alarm set for Sunday 22 November 2026 at 07:30"))
        assertEquals("Wake up", schedule.items.single().text)
    }

    @Test fun `a tool refusal is a result with isError, not a protocol error`() {
        val params = JSONObject().put("name", "set_alarm").put("arguments", JSONObject())
        val reply = rpc("tools/call", params)
        assertTrue(reply.getJSONObject("result").getBoolean("isError"))
    }

    @Test fun `unknown tools and methods are protocol errors`() {
        val unknownTool = rpc("tools/call", JSONObject().put("name", "nope"))
        assertEquals(-32602, unknownTool.getJSONObject("error").getInt("code"))
        assertEquals(-32601, rpc("resources/list").getJSONObject("error").getInt("code"))
        assertTrue(rpc("ping").getJSONObject("result").length() == 0)
    }

    @Test fun `a batch gets one reply per request`() {
        val batch = JSONArray()
            .put(JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "ping"))
            .put(JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized"))
            .put(JSONObject().put("jsonrpc", "2.0").put("id", 2).put("method", "tools/list"))
        val replies = JSONArray(send(batch.toString()).body)
        assertEquals(2, replies.length())
    }

    @Test fun `nothing works without the right key`() {
        val body = """{"jsonrpc":"2.0","id":1,"method":"tools/list"}"""
        assertEquals(401, send(body, key = null).status)
        assertEquals(401, send(body, key = "wrong").status)
        assertEquals(401, send(body, key = "secret-key-and-more").status)
        assertEquals(200, send(body).status)
    }

    @Test fun `other paths, methods and broken json are turned away`() {
        assertEquals(404, send(null, method = "GET", path = "/").status)
        assertEquals(405, send(null, method = "GET").status)
        assertEquals(405, send(null, method = "DELETE").status)
        assertEquals(400, send("{not json").status)
    }

    @Test fun `an oversized body is refused`() {
        val reply = send("x".repeat(HttpServer.MAX_BODY_BYTES + 1))
        assertEquals(413, reply.status)
    }
}
