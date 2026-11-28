package dev.hermesvoice.servers

import com.russhwolf.settings.MapSettings
import dev.hermesvoice.connection.ConnectionController
import dev.hermesvoice.connection.ConnectionStatus
import dev.hermesvoice.connection.ServerProbe
import dev.hermesvoice.hermes.HermesApiFactory
import dev.hermesvoice.hermes.HermesEndpoint
import dev.hermesvoice.hermes.HermesHttpError
import dev.hermesvoice.hermes.HermesUnauthorized
import dev.hermesvoice.hermes.HermesUnreachable
import dev.hermesvoice.settings.AppSettings
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.testing.FakeHermesApi
import dev.hermesvoice.testing.MemoryApiKeyStore
import dev.hermesvoice.testing.MemorySettingsStore
import dev.hermesvoice.testing.nativeVoiceCaps
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.http.HttpStatusCode

private class FakeDiscovery : ServerDiscovery {
    val announced = MutableStateFlow<List<DiscoveredServer>>(emptyList())
    override val found: StateFlow<List<DiscoveredServer>> = announced
    var running = false

    override fun start() {
        running = true
    }

    override fun stop() {
        running = false
    }
}

class ServersControllerTest {
    @Test
    fun findProfilesUsesSavedLoginAndDistinguishesAuthenticationFromNetworkFailure() = runTest {
        var status = HttpStatusCode.OK
        var requests = 0
        val dashboard = DashboardProfileDiscovery {
            HttpClient(MockEngine { request ->
                requests++
                if (request.url.encodedPath == "/auth/password-login") respond("{}", status)
                else respond("""{"profiles":[{"name":"coding"}]}""")
            }) { install(HttpCookies) }
        }
        val controller = make(dashboard = dashboard)
        val server = repo.save(null, "Home", "http://home:8642", "key")
        assertEquals(ProfileRefreshResult.signInRequired, controller.findProfiles(server.id))
        assertEquals(0, requests)
        repo.saveDashboard(server.id, "http://home:9119", """{"username":"user","password":"synthetic"}""")
        assertEquals(ProfileRefreshResult.refreshed, controller.findProfiles(server.id))
        assertNotNull(repo.state.value.byId(server.id)?.profile("coding"))
        status = HttpStatusCode.Unauthorized
        assertEquals(ProfileRefreshResult.signInRequired, controller.findProfiles(server.id))
        status = HttpStatusCode.ServiceUnavailable
        assertEquals(ProfileRefreshResult.unavailable, controller.findProfiles(server.id))
    }

    @Test
    fun savedLoginWithNoAddressCanBeRecoveredWithJustTheDashboardAddress() = runTest {
        val requests = mutableListOf<String>()
        val dashboard = DashboardProfileDiscovery {
            HttpClient(MockEngine { request ->
                requests += request.url.toString()
                if (request.url.encodedPath == "/auth/password-login") respond("{}")
                else respond("""{"profiles":[{"name":"coding"}]}""")
            }) { install(HttpCookies) }
        }
        val controller = make(dashboard = dashboard)
        val server = repo.save(null, "Home", "http://home:8642", "key")
        val loginSlot = "${server.id}/dashboard"
        val dashboardUrl = "https://dashboard.example.test"
        keys.write(loginSlot, """{"username":"synthetic","password":"synthetic"}""")

        assertEquals(ProfileRefreshResult.dashboardAddressRequired, controller.findProfiles(server.id))
        assertTrue(requests.isEmpty())
        assertTrue(controller.discoverWithSavedLogin(server.id, "$dashboardUrl/"))
        assertEquals(listOf("$dashboardUrl/auth/password-login", "$dashboardUrl/api/profiles"), requests)
        assertEquals(dashboardUrl, repo.state.value.byId(server.id)?.dashboardUrl)
        assertNotNull(repo.state.value.byId(server.id)?.profile("coding"))

        // The saved origin can restore the server record, but a different one needs a fresh login.
        val savedLogin = keys.read(loginSlot)
        assertNotNull(savedLogin)
        repo.saveDashboard(server.id, "", savedLogin)
        requests.clear()
        assertFalse(controller.discoverWithSavedLogin(server.id, "https://different.example.test"))
        assertTrue(requests.isEmpty())
        assertEquals(ProfileRefreshResult.refreshed, controller.findProfiles(server.id))
        assertEquals(dashboardUrl, repo.state.value.byId(server.id)?.dashboardUrl)
        assertEquals(listOf("$dashboardUrl/auth/password-login", "$dashboardUrl/api/profiles"), requests)
    }

    @Test
    fun discoveredProfilesSwitchUsingTheirOwnStoredKeyOrWithoutOne() = runTest {
        val c = make()
        val server = repo.save(null, "Home", "http://home:8642", "root-key")
        repo.addDiscoveredProfiles(server.id, listOf(HermesProfile(route = "coding"), HermesProfile(route = "open")))
        keys.write("${server.id}/profile/coding", "coding-key")
        val coding = "${server.baseUrl}/p/coding"
        val open = "${server.baseUrl}/p/open"
        online(coding)
        online(open)
        assertFalse(repo.state.value.byId(server.id)!!.profile("coding")!!.hasApiKey)
        assertTrue(c.selectProfile(server.id, "coding"))
        assertEquals(HermesEndpoint(coding, "coding-key"), connection.activeEndpoint.value)
        assertTrue(c.selectProfile(server.id, "open"))
        assertEquals(HermesEndpoint(open, null), connection.activeEndpoint.value)
    }

    @Test
    fun pastedNamedProfileDoesNotReplaceRootCredential() = runTest {
        online("http://a:1")
        online("http://a:1/p/coding")
        val c = make()
        val a = repo.save(null, "A", "http://a:1", "root-key")
        assertNull(c.save(a.id, "A", "http://a:1/p/coding", "named-key"))
        runCurrent()
        assertEquals("root-key", repo.key(a.id))
        assertEquals("named-key", repo.key(a.id, "coding"))
        assertEquals(HermesEndpoint("http://a:1/p/coding", "named-key"), connection.activeEndpoint.value)
    }
    @Test
    fun automaticFallbackUsesRememberedNamedProfileAndItsKey() = runTest {
        online("http://a:1")
        online("http://b:1/p/coding")
        val c = make()
        val a = repo.save(null, "A", "http://a:1", "ka")
        val b = repo.save(null, "B", "http://b:1", "root")
        repo.saveProfile(b.id, "coding", "Coding", "named")
        repo.setActive(b.id, "coding")
        assertTrue(c.select(a.id))
        repo.setAutoSwitch(true)
        failures.emit(HermesUnreachable())
        runCurrent()
        assertEquals(HermesEndpoint("http://b:1/p/coding", "named"), connection.activeEndpoint.value)
        assertEquals("coding", repo.state.value.activeRoute)
        assertTrue(made.none { it.endpoint.baseUrl == "http://b:1" })
    }
    /** How each address answers; anything not listed is unreachable. */
    private val behaviour = mutableMapOf<String, (HermesEndpoint) -> FakeHermesApi>()
    private val made = mutableListOf<FakeHermesApi>()
    private val factory: HermesApiFactory = { e ->
        (behaviour[e.baseUrl] ?: { FakeHermesApi(it, healthError = HermesUnreachable()) })(e).also { made += it }
    }
    private val busy = MutableStateFlow(false)
    private val failures = MutableSharedFlow<Throwable>(extraBufferCapacity = 8)
    private val discovery = FakeDiscovery()
    private val keys = InMemoryServerKeyStore()
    private var ids = 0
    private lateinit var repo: ServerRepository
    private lateinit var connection: ConnectionController

    private fun online(url: String, caps: dev.hermesvoice.hermes.HermesCapabilities = nativeVoiceCaps) {
        behaviour[url] = { FakeHermesApi(it, caps = caps) }
    }

    private suspend fun TestScope.make(scope: CoroutineScope = backgroundScope, dashboard: DashboardProfileDiscovery? = null): ServersController {
        repo = ServerRepository(PrefsServerStore(MapSettings()), keys, newId = { "id${++ids}" })
        repo.load(null) { null }
        connection = ConnectionController(
            SettingsController(AppSettings(), MemorySettingsStore()),
            MemoryApiKeyStore(),
            factory,
        )
        val c = ServersController(
            repository = repo,
            connection = connection,
            probe = ServerProbe(factory, log = {}),
            discovery = discovery,
            busy = busy,
            turnFailures = failures,
            scope = scope,
            healthTimeout = 4.seconds,
            log = {},
            dashboard = dashboard,
        )
        c.start()
        runCurrent()
        return c
    }

    @Test
    fun healthCheckSortsServersIntoOnlineNeedsKeyAndOffline() = runTest {
        online("http://a:1")
        behaviour["http://b:1"] = { FakeHermesApi(it, authError = HermesUnauthorized()) }
        behaviour["http://d:1"] = { FakeHermesApi(it, healthError = HermesHttpError(500)) }
        val c = make()
        val a = repo.save(null, "A", "http://a:1", "")
        val b = repo.save(null, "B", "http://b:1", "")
        val gone = repo.save(null, "C", "http://c:1", "")
        val broken = repo.save(null, "D", "http://d:1", "")
        c.checkAll()
        val h = c.health.value
        assertEquals(ServerStatus.online, h[a.id]!!.status)
        assertTrue(h[a.id]!!.capabilities!!.serverVoice)
        assertTrue(h[a.id]!!.pingMs != null)
        assertEquals(ServerStatus.needsKey, h[b.id]!!.status)
        assertEquals(ServerStatus.offline, h[gone.id]!!.status)
        assertEquals(ServerStatus.offline, h[broken.id]!!.status)
        assertTrue(repo.state.value.byId(a.id)!!.lastSeen != null)
    }

    @Test
    fun checksRunInParallelAndTimeOut() = runTest {
        val never = CompletableDeferred<Unit>()
        behaviour["http://slow1:1"] = { FakeHermesApi(it, gate = never) }
        behaviour["http://slow2:1"] = { FakeHermesApi(it, gate = never) }
        val c = make()
        val s1 = repo.save(null, "S1", "http://slow1:1", "")
        val s2 = repo.save(null, "S2", "http://slow2:1", "")
        val started = testScheduler.currentTime
        c.checkAll()
        // Both waited out one timeout together, not one after the other.
        assertEquals(4_000, testScheduler.currentTime - started)
        assertEquals(ServerStatus.offline, c.health.value[s1.id]!!.status)
        assertEquals(ServerStatus.offline, c.health.value[s2.id]!!.status)
    }

    @Test
    fun theStoredKeyIsSentWithTheCheck() = runTest {
        behaviour["http://k:1"] = { e ->
            FakeHermesApi(e, authError = if (e.apiKey == "right") null else HermesUnauthorized())
        }
        val c = make()
        val k = repo.save(null, "K", "http://k:1", "right")
        assertEquals(ServerStatus.online, c.check(k.id).status)
    }

    @Test
    fun selectingRebindsTheConnectionToThatServerAndKey() = runTest {
        online("http://a:1")
        online("http://b:1")
        val c = make()
        val a = repo.save(null, "A", "http://a:1", "ka")
        val b = repo.save(null, "B", "http://b:1", "kb")
        assertTrue(c.select(a.id))
        assertEquals(HermesEndpoint("http://a:1", "ka"), connection.activeEndpoint.value)
        assertTrue(c.select(b.id))
        runCurrent()
        assertEquals(b.id, repo.state.value.activeId)
        assertEquals(HermesEndpoint("http://b:1", "kb"), connection.activeEndpoint.value)
    }

    @Test
    fun noSwitchingWhileATurnRuns() = runTest {
        online("http://a:1")
        online("http://b:1")
        val c = make()
        val a = repo.save(null, "A", "http://a:1", "")
        val b = repo.save(null, "B", "http://b:1", "")
        c.select(a.id)
        busy.value = true
        runCurrent()
        assertTrue(c.switchBlocked.value)
        assertFalse(c.select(b.id))
        assertEquals(a.id, repo.state.value.activeId)
        assertEquals("http://a:1", connection.activeEndpoint.value!!.baseUrl)
    }

    @Test
    fun anOfflineServerCannotBeSelected() = runTest {
        val c = make()
        val gone = repo.save(null, "Gone", "http://gone:1", "")
        c.checkAll()
        assertFalse(c.select(gone.id))
    }

    @Test
    fun autoSwitchMovesToTheNextOnlineServerInListOrderAndSaysSo() = runTest {
        online("http://a:1")
        online("http://c:1")
        val c = make()
        val a = repo.save(null, "Home lab", "http://a:1", "")
        repo.save(null, "Old laptop", "http://b:1", "")
        val third = repo.save(null, "Office", "http://c:1", "")
        c.select(a.id)
        c.setAutoSwitch(true)
        // Home lab drops.
        behaviour.remove("http://a:1")
        failures.emit(HermesUnreachable())
        runCurrent()
        assertEquals(third.id, repo.state.value.activeId)
        assertEquals("http://c:1", connection.activeEndpoint.value!!.baseUrl)
        assertEquals("Home lab stopped answering. Now using Office.", c.notice.value)
        advanceTimeBy(ServersController.NOTICE_DURATION + 1.seconds)
        assertNull(c.notice.value)
    }

    @Test
    fun withAutoSwitchOffAFailureOnlyMarksTheServerOffline() = runTest {
        online("http://a:1")
        online("http://b:1")
        val c = make()
        val a = repo.save(null, "A", "http://a:1", "")
        repo.save(null, "B", "http://b:1", "")
        c.select(a.id)
        failures.emit(HermesUnreachable())
        runCurrent()
        assertEquals(a.id, repo.state.value.activeId)
        assertEquals(ServerStatus.offline, c.health.value[a.id]!!.status)
        assertNull(c.notice.value)
    }

    @Test
    fun aRejectedKeyIsNotADroppedServer() = runTest {
        online("http://a:1")
        online("http://b:1")
        val c = make()
        val a = repo.save(null, "A", "http://a:1", "")
        repo.save(null, "B", "http://b:1", "")
        c.select(a.id)
        c.setAutoSwitch(true)
        failures.emit(HermesUnauthorized())
        runCurrent()
        assertEquals(a.id, repo.state.value.activeId)
    }

    @Test
    fun firstRunConnectAddsTheServerToTheList() = runTest {
        online("http://a:1")
        make()
        connection.connect("http://a:1", "key")
        runCurrent()
        val only = repo.state.value.servers.single()
        assertEquals(only.id, repo.state.value.activeId)
        assertEquals("key", repo.key(only.id))
    }

    @Test
    fun restoreConnectsToTheServerInUseWithItsKey() = runTest {
        online("http://b:1")
        val c = make()
        repo.save(null, "A", "http://a:1", "")
        val b = repo.save(null, "B", "http://b:1", "kb")
        repo.setActive(b.id)
        assertTrue(c.restore())
        assertEquals(HermesEndpoint("http://b:1", "kb"), connection.activeEndpoint.value)
    }

    @Test
    fun recoveryUsesTheSelectedProfileAndItsCredential() = runTest {
        val controller = make()
        val root = "http://home:8642"
        val named = "$root/p/coding"
        val server = repo.save(null, "Home", root, "root-key")
        repo.saveProfile(server.id, "coding", "Coding", "coding-key")
        repo.setActive(server.id, "coding")
        assertFalse(controller.restore())
        assertEquals(named, connection.state.value.serverUrl)

        online(named)
        assertEquals(ServerStatus.online, controller.check(server.id).status)
        runCurrent()
        assertEquals(HermesEndpoint(named, "coding-key"), connection.activeEndpoint.value)
        assertEquals("coding", repo.state.value.activeRoute)
        assertTrue(made.all { it.endpoint.baseUrl == named })
    }

    @Test
    fun removingTheServerInUseMovesToTheNextOneOrForgets() = runTest {
        online("http://a:1")
        online("http://b:1")
        val c = make()
        val a = repo.save(null, "A", "http://a:1", "")
        val b = repo.save(null, "B", "http://b:1", "")
        c.select(a.id)
        c.remove(a.id)
        runCurrent()
        assertEquals(b.id, repo.state.value.activeId)
        assertEquals("http://b:1", connection.activeEndpoint.value!!.baseUrl)
        c.remove(b.id)
        assertTrue(repo.state.value.servers.isEmpty())
        assertNull(connection.activeEndpoint.value)
    }

    @Test
    fun savingFromServersAddsWithoutSwitchingAndRejectsBadAddresses() = runTest {
        online("http://a:1")
        online("http://b:1")
        val c = make()
        val a = repo.save(null, "A", "http://a:1", "")
        c.select(a.id)
        assertEquals(ServerProbe.INVALID_ADDRESS, c.save(null, "x", "not a url", ""))
        assertNull(c.save(null, "Office", "b:1", "kb"))
        runCurrent()
        assertEquals(listOf("A", "Office"), repo.state.value.servers.map { it.name })
        assertEquals(a.id, repo.state.value.activeId)
        val office = repo.state.value.servers.last()
        assertEquals("kb", c.storedKey(office.id))
        assertEquals(ServerStatus.online, c.health.value[office.id]!!.status)
    }

    @Test
    fun editingTheServerInUseReconnectsWithTheNewKey() = runTest {
        online("http://a:1")
        val c = make()
        val a = repo.save(null, "A", "http://a:1", "old")
        c.select(a.id)
        c.save(a.id, "A", "http://a:1", "new")
        runCurrent()
        assertEquals(HermesEndpoint("http://a:1", "new"), connection.activeEndpoint.value)
    }

    /** A server in use whose connection failed because it was down. */
    private suspend fun TestScope.downAtStart(): Pair<ServersController, ServerProfile> {
        val c = make()
        val a = repo.save(null, "A", "http://a:1", "ka")
        repo.setActive(a.id)
        assertFalse(c.restore())
        assertEquals(ConnectionStatus.failed, connection.state.value.status)
        return c to a
    }

    @Test
    fun aCheckThatFindsTheServerInUseBackReconnects() = runTest {
        val (c, a) = downAtStart()
        online("http://a:1")
        c.check(a.id)
        runCurrent()
        assertEquals(ConnectionStatus.connected, connection.state.value.status)
        assertEquals(HermesEndpoint("http://a:1", "ka"), connection.activeEndpoint.value)
    }

    @Test
    fun aCheckOfAnotherServerDoesNotReconnect() = runTest {
        val (c, _) = downAtStart()
        online("http://b:1")
        val b = repo.save(null, "B", "http://b:1", "")
        c.check(b.id)
        runCurrent()
        assertEquals(ConnectionStatus.failed, connection.state.value.status)
        assertNull(connection.activeEndpoint.value)
    }

    @Test
    fun aCheckAfterAnExplicitDisconnectDoesNotReconnect() = runTest {
        online("http://a:1")
        val c = make()
        val a = repo.save(null, "A", "http://a:1", "")
        c.select(a.id)
        connection.disconnect()
        c.check(a.id)
        runCurrent()
        assertEquals(ConnectionStatus.disconnected, connection.state.value.status)
    }

    @Test
    fun retriesReconnectOnceTheServerIsBack() = runTest {
        val (c, _) = downAtStart()
        val retries = backgroundScope.launch { c.keepReconnecting() }
        runCurrent()
        assertEquals(ConnectionStatus.failed, connection.state.value.status)
        online("http://a:1")
        advanceTimeBy(ServersController.RETRY_INTERVAL + 1.seconds)
        runCurrent()
        assertEquals(ConnectionStatus.connected, connection.state.value.status)
        // Nothing left to retry: no more requests while connected.
        val requests = made.size
        advanceTimeBy(ServersController.RETRY_INTERVAL * 3)
        runCurrent()
        assertEquals(requests, made.size)
        retries.cancel()
    }

    @Test
    fun aFailedTestOfAnotherAddressIsNotReplacedByAReconnect() = runTest {
        online("http://a:1")
        val c = make()
        connection.connect("http://a:1", "ka")
        runCurrent()
        // First-run Connect: the user goes on to try an address that does not answer.
        assertFalse(connection.connect("http://b:1", ""))
        val retries = backgroundScope.launch { c.keepReconnecting() }
        advanceTimeBy(ServersController.RETRY_INTERVAL + 1.seconds)
        c.checkAll()
        runCurrent()
        assertEquals(ConnectionStatus.failed, connection.state.value.status)
        assertEquals("http://b:1", connection.state.value.serverUrl)
        retries.cancel()
    }

    @Test
    fun anInvalidAddressErrorIsNotReplacedByAReconnect() = runTest {
        online("http://a:1")
        val c = make()
        connection.connect("http://a:1", "")
        runCurrent()
        assertFalse(connection.connect("not a url", ""))
        val retries = backgroundScope.launch { c.keepReconnecting() }
        advanceTimeBy(ServersController.RETRY_INTERVAL + 1.seconds)
        runCurrent()
        assertEquals(ServerProbe.INVALID_ADDRESS, connection.state.value.error)
        retries.cancel()
    }

    @Test
    fun discoveryLeavesOutSavedServers() = runTest {
        val c = make()
        repo.save(null, "Home", "http://192.168.1.10:8642", "")
        c.startDiscovery()
        assertTrue(discovery.running)
        discovery.announced.value = listOf(
            DiscoveredServer("home", "http://192.168.1.10:8642"),
            DiscoveredServer("hermes-pi", "http://192.168.1.20:8642"),
        )
        runCurrent()
        assertEquals(listOf("hermes-pi"), c.found.value.map { it.name })
        c.stopDiscovery()
        assertFalse(discovery.running)
    }
}
