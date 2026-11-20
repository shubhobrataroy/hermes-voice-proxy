package dev.hermesvoice.hermes_voice_proxy.mcp

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.security.MessageDigest

/** The tools an [McpEndpoint] offers. */
interface ToolSet {
    /** Tool descriptors in MCP form: name, description, inputSchema. */
    fun list(): JSONArray

    /** Runs a tool. Returns null when there is no tool called [name]. */
    fun call(name: String, arguments: JSONObject): ToolResult?
}

class ToolResult(val text: String, val isError: Boolean = false)

/**
 * The Model Context Protocol over Streamable HTTP, reduced to what a tools-only server
 * needs: every POST is answered with one JSON body, there is no session and no
 * server-to-client stream. Every request must carry the bearer key.
 */
class McpEndpoint(
    private val key: () -> String,
    private val tools: ToolSet,
    private val version: String = "1.0.0",
) {
    fun handle(request: HttpRequest): HttpResponse {
        if (request.path != "/mcp" && request.path != "/mcp/") {
            return HttpResponse.json(404, """{"error":"not found"}""")
        }
        if (!authorised(request)) {
            return HttpResponse(
                401,
                """{"error":"missing or wrong access key"}""".toByteArray(),
                "application/json",
                mapOf("WWW-Authenticate" to "Bearer"),
            )
        }
        if (request.method != "POST") {
            // GET would open a server-to-client stream and DELETE would end a session; this server has neither.
            return HttpResponse(405, headers = mapOf("Allow" to "POST"))
        }
        val message = try {
            JSONTokener(String(request.body, Charsets.UTF_8)).nextValue()
        } catch (_: JSONException) {
            return HttpResponse.json(400, error(JSONObject.NULL, -32700, "Parse error").toString())
        }
        return when (message) {
            is JSONObject -> {
                val reply = answer(message) ?: return HttpResponse(202)
                HttpResponse.json(200, reply.toString())
            }
            is JSONArray -> {
                val replies = JSONArray()
                for (i in 0 until message.length()) {
                    val item = message.opt(i)
                    if (item is JSONObject) answer(item)?.let(replies::put)
                    else replies.put(error(JSONObject.NULL, -32600, "Invalid request"))
                }
                if (replies.length() == 0) HttpResponse(202) else HttpResponse.json(200, replies.toString())
            }
            else -> HttpResponse.json(400, error(JSONObject.NULL, -32600, "Invalid request").toString())
        }
    }

    private fun authorised(request: HttpRequest): Boolean {
        val expected = key()
        if (expected.isEmpty()) return false
        val header = request.headers["authorization"] ?: return false
        if (!header.startsWith("Bearer ", ignoreCase = true)) return false
        val given = header.substring(7).trim()
        return MessageDigest.isEqual(given.toByteArray(), expected.toByteArray())
    }

    /** The reply to one JSON-RPC message, or null when it needs none (notifications, client replies). */
    private fun answer(message: JSONObject): JSONObject? {
        val method = message.optString("method", "")
        if (method.isEmpty() || !message.has("id")) return null
        val id = message.get("id")
        val params = message.optJSONObject("params") ?: JSONObject()
        return when (method) {
            "initialize" -> result(id, initialize(params))
            "ping" -> result(id, JSONObject())
            "tools/list" -> result(id, JSONObject().put("tools", tools.list()))
            "tools/call" -> {
                val name = params.optString("name", "")
                val arguments = params.optJSONObject("arguments") ?: JSONObject()
                val outcome = try {
                    tools.call(name, arguments)
                } catch (t: Throwable) {
                    ToolResult("The phone could not do that: ${t.message ?: t.javaClass.simpleName}", isError = true)
                } ?: return error(id, -32602, "Unknown tool: $name")
                result(
                    id,
                    JSONObject()
                        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", outcome.text)))
                        .put("isError", outcome.isError),
                )
            }
            else -> error(id, -32601, "Method not found: $method")
        }
    }

    private fun initialize(params: JSONObject): JSONObject {
        val offered = params.optString("protocolVersion", "")
        return JSONObject()
            .put("protocolVersion", if (offered in PROTOCOL_VERSIONS) offered else PROTOCOL_VERSIONS.first())
            .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
            .put(
                "serverInfo",
                JSONObject().put("name", "hermes-voice-phone").put("title", "Hermes Voice phone").put("version", version),
            )
            .put("instructions", INSTRUCTIONS)
    }

    private fun result(id: Any, value: JSONObject) =
        JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", value)

    private fun error(id: Any, code: Int, message: String) =
        JSONObject().put("jsonrpc", "2.0").put("id", id)
            .put("error", JSONObject().put("code", code).put("message", message))

    companion object {
        /** Newest first; the first is offered when the client asks for one this server does not know. */
        val PROTOCOL_VERSIONS = listOf("2025-06-18", "2025-11-25", "2025-03-26", "2024-11-05")

        const val INSTRUCTIONS =
            "These tools act on the user's phone. Alarms ring until dismissed; reminders arrive as " +
                "notifications. Times are in the phone's own time zone: call get_phone_time when you need " +
                "the current date, time or zone before working out when something should happen."
    }
}
