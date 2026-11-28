package dev.hermesvoice.servers

import dev.hermesvoice.hermes.isValidProfileRoute
import dev.hermesvoice.hermes.parseServerUrl
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DashboardAuthenticationException : IllegalStateException("Dashboard sign-in failed.")

/** Reads the dashboard roster using the dashboard's own password session. */
class DashboardProfileDiscovery(private val client: () -> HttpClient) {
    suspend fun list(url: String, username: String, password: String): List<HermesProfile> {
        val parsed = requireNotNull(parseServerUrl(url))
        require(parsed.route.isEmpty())
        val http = client()
        try {
            val body = buildJsonObject {
                put("provider", "basic")
                put("username", username)
                put("password", password)
            }.toString()
            val login = http.post(parsed.baseUrl + "/auth/password-login") {
                setBody(TextContent(body, ContentType.Application.Json))
            }
            if (login.status.value == 401 || login.status.value == 403) throw DashboardAuthenticationException()
            check(login.status.value == 200) { "Dashboard sign-in failed." }
            val response = http.get(parsed.baseUrl + "/api/profiles")
            if (response.status.value == 401 || response.status.value == 403) throw DashboardAuthenticationException()
            check(response.status.value == 200) { "Could not read dashboard profiles." }
            val roster = Json.parseToJsonElement(response.bodyAsText()) as? JsonObject
            val profiles = roster?.get("profiles") as? JsonArray ?: error("Invalid dashboard response.")
            return profiles.mapNotNull { item ->
                val profile = item as? JsonObject ?: return@mapNotNull null
                val route = (profile["name"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                if (!isValidProfileRoute(route)) return@mapNotNull null
                val label = (profile["display_name"] as? JsonPrimitive)?.content.orEmpty().ifBlank { route }
                HermesProfile(route = route, label = label)
            }.distinctBy { it.route }
        } finally {
            http.close()
        }
    }
}
