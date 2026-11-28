package dev.hermesvoice.servers

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DashboardProfileDiscoveryTest {
    @Test
    fun loginCookieIsUsedForRosterAndInvalidNamesAreIgnored() = runTest {
        val paths = mutableListOf<String>()
        val discovery = DashboardProfileDiscovery {
            HttpClient(MockEngine { request ->
                paths.add(request.url.encodedPath)
                if (request.url.encodedPath == "/auth/password-login") {
                    respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.SetCookie, "session=synthetic; Path=/"))
                } else {
                    assertEquals("session=synthetic", request.headers[HttpHeaders.Cookie])
                    respond("""{"profiles":[{"name":"default","model":null},{"name":"coding","display_name":"Coding","description":"Reviews code","model":"provider/model","skill_count":12},{"name":"../bad"}]}""")
                }
            }) { install(HttpCookies); followRedirects = false }
        }
        val profiles = discovery.list("http://example.test:9119", "user", "synthetic")
        assertEquals(listOf("", "coding"), profiles.map { it.route })
        assertEquals("default", profiles.first().id)
        assertEquals(null, profiles.first().model)
        val coding = profiles.last()
        assertEquals("Coding", coding.label)
        assertEquals("Reviews code", coding.description)
        assertEquals("provider/model", coding.model)
        assertEquals(12, coding.skillCount)
        assertEquals(listOf("/auth/password-login", "/api/profiles"), paths)
    }

    @Test
    fun detailsUsesTheSameLoginAndScopesBothReadsToTheProfile() = runTest {
        val discovery = DashboardProfileDiscovery {
            HttpClient(MockEngine { request ->
                when (request.url.encodedPath) {
                    "/auth/password-login" -> respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.SetCookie, "session=synthetic; Path=/"))
                    "/api/profiles/coding/soul" -> {
                        assertEquals("session=synthetic", request.headers[HttpHeaders.Cookie])
                        respond("""{"content":"# SOUL.md\n\nReviews code.","exists":true}""")
                    }
                    "/api/skills" -> {
                        assertEquals("session=synthetic", request.headers[HttpHeaders.Cookie])
                        assertEquals("coding", request.url.parameters["profile"])
                        respond("""[{"name":"git"},{"name":"terminal"}]""")
                    }
                    else -> error("Unexpected path ${request.url.encodedPath}")
                }
            }) { install(HttpCookies); followRedirects = false }
        }
        val details = discovery.details("http://example.test:9119", "user", "synthetic", HermesProfile(route = "coding"))
        assertEquals("Reviews code.", details.personaSummary)
        assertEquals(listOf("git", "terminal"), details.skills)
    }

    @Test
    fun rejectedLoginNeverRequestsRoster() = runTest {
        val paths = mutableListOf<String>()
        val discovery = DashboardProfileDiscovery {
            HttpClient(MockEngine { request ->
                paths.add(request.url.encodedPath)
                respond("{}", HttpStatusCode.Unauthorized)
            }) { install(HttpCookies) }
        }
        assertFailsWith<IllegalStateException> { discovery.list("http://example.test:9119", "user", "wrong") }
        assertEquals(listOf("/auth/password-login"), paths)
    }
}
