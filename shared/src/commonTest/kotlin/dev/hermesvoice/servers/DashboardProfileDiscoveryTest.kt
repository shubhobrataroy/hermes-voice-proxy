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
                    respond("""{"profiles":[{"name":"default"},{"name":"coding","display_name":"Coding"},{"name":"../bad"}]}""")
                }
            }) { install(HttpCookies); followRedirects = false }
        }
        val profiles = discovery.list("http://example.test:9119", "user", "synthetic")
        assertEquals(listOf("coding"), profiles.map { it.route })
        assertEquals("Coding", profiles.single().label)
        assertEquals(listOf("/auth/password-login", "/api/profiles"), paths)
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
