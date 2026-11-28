package dev.hermesvoice.servers

import dev.hermesvoice.hermes.isValidProfileRoute
import dev.hermesvoice.hermes.parseServerUrl
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

class DashboardAuthenticationException : IllegalStateException("Dashboard sign-in failed.")

/** Reads the dashboard roster using the dashboard's own password session. */
class DashboardProfileDiscovery(private val client: () -> HttpClient) {
    suspend fun list(url: String, username: String, password: String): List<HermesProfile> =
        withDashboard(url, username, password) { http, baseUrl ->
            val response = http.get("$baseUrl/api/profiles")
            if (response.status.value == 401 || response.status.value == 403) throw DashboardAuthenticationException()
            check(response.status.value == 200) { "Could not read dashboard profiles." }
            val roster = Json.parseToJsonElement(response.bodyAsText()) as? JsonObject
            val profiles = roster?.get("profiles") as? JsonArray ?: error("Invalid dashboard response.")
            profiles.mapNotNull { item ->
                val profile = item as? JsonObject ?: return@mapNotNull null
                val name = profile.text("name") ?: return@mapNotNull null
                val route = when {
                    name == "default" -> ""
                    isValidProfileRoute(name) -> name
                    else -> return@mapNotNull null
                }
                val label = profile.text("display_name") ?: if (route.isEmpty()) "Default" else route
                HermesProfile(
                    route = route,
                    label = label,
                    description = profile.text("description")?.take(360),
                    model = profile.text("model"),
                    skillCount = (profile["skill_count"] as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 },
                    dashboardLabel = label,
                )
            }.distinctBy { it.route }
        }

    suspend fun details(url: String, username: String, password: String, profile: HermesProfile): HermesProfile =
        withDashboard(url, username, password) { http, baseUrl ->
            require(profile.route.isEmpty() || isValidProfileRoute(profile.route))
            coroutineScope {
                val persona = async {
                    optionalDetail {
                        val response = http.get("$baseUrl/api/profiles/${profile.id}/soul")
                        if (response.status.value != 200) return@optionalDetail null
                        val soul = Json.parseToJsonElement(response.bodyAsText()) as? JsonObject
                        soul?.text("content")?.let(::soulExcerpt)
                    }
                }
                val skills = async {
                    optionalDetail {
                        val response = http.get("$baseUrl/api/skills") { parameter("profile", profile.id) }
                        if (response.status.value != 200) return@optionalDetail null
                        val rows = Json.parseToJsonElement(response.bodyAsText()) as? JsonArray
                        rows?.mapNotNull { (it as? JsonObject)?.text("name") }?.distinct()
                    }
                }
                profile.copy(personaSummary = persona.await(), skills = skills.await())
            }
        }

    private suspend fun <T> withDashboard(
        url: String,
        username: String,
        password: String,
        read: suspend (HttpClient, String) -> T,
    ): T {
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
            return read(http, parsed.baseUrl)
        } finally {
            http.close()
        }
    }
}

private fun JsonObject.text(field: String): String? =
    (get(field) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

private fun soulExcerpt(content: String): String? = content
    .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
    .lineSequence()
    .map { it.trim().trimStart('#', '-', '*', '>').trim() }
    .filter { it.isNotEmpty() && it != "SOUL.md" }
    .take(3)
    .joinToString(" ")
    .takeIf { it.isNotEmpty() }
    ?.let { if (it.length <= 360) it else it.take(359).trimEnd() + "…" }

private suspend fun <T> optionalDetail(read: suspend () -> T?): T? = try {
    read()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}
