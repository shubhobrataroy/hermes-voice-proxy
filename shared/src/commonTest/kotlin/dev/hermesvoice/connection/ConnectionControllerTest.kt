package dev.hermesvoice.connection

import dev.hermesvoice.hermes.normalizeServerUrl
import dev.hermesvoice.hermes.HermesApiFactory
import dev.hermesvoice.hermes.HermesEndpoint
import dev.hermesvoice.hermes.HermesProtocolError
import dev.hermesvoice.hermes.HermesUnauthorized
import dev.hermesvoice.hermes.HermesUnreachable
import dev.hermesvoice.settings.AppSettings
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.settings.ApiKeyStore
import dev.hermesvoice.testing.FakeHermesApi
import dev.hermesvoice.testing.MemoryApiKeyStore
import dev.hermesvoice.testing.MemorySettingsStore
import dev.hermesvoice.testing.nativeVoiceCaps
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest

class ConnectionControllerTest {
    @Test
    fun storageFailureDoesNotActivateTheTargetConversation() = runTest {
        val store = MemorySettingsStore()
        val keyStore = object : ApiKeyStore {
            override suspend fun read(): String? = null
            override suspend fun write(key: String?) { error("storage unavailable") }
        }
        val controller = ConnectionController(SettingsController(AppSettings(), store), keyStore) { FakeHermesApi(it) }
        var activated = false
        assertFalse(controller.switchTo("http://example.invalid", "synthetic") { activated = true; true })
        assertFalse(activated)
        assertNull(controller.activeEndpoint.value)
    }
    @Test
    fun failedKeyPersistenceReportsFailureWithoutSavingUrl() = runTest {
        val store = MemorySettingsStore()
        val keyStore = object : ApiKeyStore {
            override suspend fun read(): String? = null
            override suspend fun write(key: String?) { error("storage unavailable") }
        }
        val controller = ConnectionController(SettingsController(AppSettings(), store), keyStore) { FakeHermesApi(it) }
        assertFalse(controller.connect("http://example.invalid", "synthetic"))
        assertNull(store.saved.serverUrl)
        assertEquals(ConnectionStatus.failed, controller.state.value.status)
    }
    private val keys = MemoryApiKeyStore()
    private val made = mutableListOf<FakeHermesApi>()
    private lateinit var settings: MemorySettingsStore

    private fun make(
        initial: AppSettings = AppSettings(),
        build: (HermesEndpoint) -> FakeHermesApi,
    ): ConnectionController {
        settings = MemorySettingsStore(initial)
        val factory: HermesApiFactory = { e ->
            build(e).also { made.add(it) }
        }
        return ConnectionController(SettingsController(initial, settings), keys, factory)
    }

    @Test
    fun successSetsEndpointCapabilitiesSavesUrlAndKey() = runTest {
        val c = make { FakeHermesApi(it) }
        val ok = c.connect(url = " 192.168.1.10:8642/ ", apiKey = " secret ")
        assertTrue(ok)
        val s = c.state.value
        assertEquals(ConnectionStatus.connected, s.status)
        assertEquals("http://192.168.1.10:8642", s.serverUrl)
        assertEquals(true, s.reachable)
        assertEquals(true, s.authorized)
        assertEquals("192.168.1.10:8642", s.hostLabel)
        assertEquals("secret", c.activeEndpoint.value!!.apiKey)
        assertTrue(c.activeCapabilities.value!!.chatStreaming)
        assertEquals("http://192.168.1.10:8642", settings.saved.serverUrl)
        assertEquals("secret", keys.key)
        assertTrue(made.single().closed)
    }

    @Test
    fun emptyKeyDeletesTheStoredKey() = runTest {
        keys.key = "old"
        val c = make { FakeHermesApi(it) }
        c.connect(url = "http://h:1", apiKey = "")
        assertNull(keys.key)
        assertNull(c.activeEndpoint.value!!.apiKey)
    }

    @Test
    fun unreachable() = runTest {
        val c = make { FakeHermesApi(it, healthError = HermesUnreachable()) }
        val ok = c.connect(url = "http://h:1", apiKey = "")
        assertFalse(ok)
        val s = c.state.value
        assertEquals(ConnectionStatus.failed, s.status)
        assertEquals(false, s.reachable)
        assertNull(s.authorized)
        assertTrue(s.error!!.contains("Could not reach"))
        assertNull(c.activeEndpoint.value)
        assertNull(keys.key)
        assertNull(settings.saved.serverUrl)
        assertTrue(made.single().closed)
    }

    @Test
    fun a401WithAKeyIsRejectedAndReachable() = runTest {
        val c = make { FakeHermesApi(it, authError = HermesUnauthorized()) }
        c.connect(url = "http://h:1", apiKey = "bad")
        val s = c.state.value
        assertEquals(ConnectionStatus.failed, s.status)
        assertEquals(true, s.reachable)
        assertEquals(false, s.authorized)
        assertEquals("The server rejected the API key.", s.error)
    }

    @Test
    fun a401WithoutAKeyMeansKeyRequired() = runTest {
        val c = make { FakeHermesApi(it, authError = HermesUnauthorized()) }
        c.connect(url = "http://h:1", apiKey = "")
        assertEquals("This server requires an API key.", c.state.value.error)
    }

    @Test
    fun unexpectedResponse() = runTest {
        val c = make { FakeHermesApi(it, capsError = HermesProtocolError()) }
        c.connect(url = "http://h:1", apiKey = "")
        val s = c.state.value
        assertEquals(ConnectionStatus.failed, s.status)
        assertEquals(true, s.reachable)
        assertEquals(true, s.authorized)
        assertTrue(s.error!!.contains("unexpected response"))
    }

    @Test
    fun badUrlFailsWithoutCreatingAClient() = runTest {
        val c = make { FakeHermesApi(it) }
        val ok = c.connect(url = "ftp://x y", apiKey = "")
        assertFalse(ok)
        assertEquals(ConnectionStatus.failed, c.state.value.status)
        assertTrue(c.state.value.error!!.contains("not a valid"))
        assertTrue(made.isEmpty())
    }

    @Test
    fun failureKeepsTheWorkingConnection() = runTest {
        var fail = false
        val c = make { FakeHermesApi(it, healthError = if (fail) HermesUnreachable() else null) }
        c.connect(url = "http://a:1", apiKey = "")
        fail = true
        c.connect(url = "http://b:2", apiKey = "")
        assertEquals("http://a:1", c.activeEndpoint.value!!.baseUrl)
        c.connect(url = "http://a:1", apiKey = "")
        assertEquals("http://a:1", c.activeEndpoint.value!!.baseUrl)
        assertTrue(c.activeCapabilities.value != null)
    }

    @Test
    fun failedProfileSwitchKeepsActiveConnectionAndItsState() = runTest {
        var fail = false
        val c = make { FakeHermesApi(it, healthError = if (fail) HermesUnauthorized() else null) }
        assertTrue(c.connect("http://a:1", "root"))
        val before = c.state.value
        fail = true
        assertFalse(c.switchTo("http://a:1/p/coding", "bad"))
        assertEquals(before, c.state.value)
        assertEquals("http://a:1", c.activeEndpoint.value!!.baseUrl)
    }

    @Test
    fun restoreWithoutSavedUrlDoesNothing() = runTest {
        val c = make { FakeHermesApi(it) }
        assertFalse(c.restore())
        assertEquals(ConnectionStatus.disconnected, c.state.value.status)
        assertTrue(made.isEmpty())
    }

    @Test
    fun restoreWithSavedUrlConnectsUsingTheStoredKey() = runTest {
        keys.key = "k"
        val c = make(initial = AppSettings(serverUrl = "http://h:8642")) {
            FakeHermesApi(it, caps = nativeVoiceCaps)
        }
        assertEquals("http://h:8642", c.state.value.serverUrl)
        assertEquals(ConnectionStatus.disconnected, c.state.value.status)
        assertTrue(c.restore())
        assertEquals("k", made.single().endpoint.apiKey)
        assertTrue(c.activeCapabilities.value!!.hasNativeVoice)
    }

    @Test
    fun latestCallWins() = runTest {
        val slow = CompletableDeferred<Unit>()
        val c = make {
            if (it.baseUrl.contains("slow")) {
                FakeHermesApi(it, gate = slow)
            } else {
                FakeHermesApi(it, caps = nativeVoiceCaps)
            }
        }
        val first = async { c.connect(url = "http://slow:1", apiKey = "") }
        val second = async { c.connect(url = "http://fast:1", apiKey = "") }
        assertTrue(second.await())
        slow.complete(Unit)
        assertFalse(first.await())
        val s = c.state.value
        assertEquals("http://fast:1", s.serverUrl)
        assertEquals("http://fast:1", c.activeEndpoint.value!!.baseUrl)
        assertEquals("http://fast:1", settings.saved.serverUrl)
    }

    @Test
    fun disconnectClearsEndpointButKeepsUrl() = runTest {
        val c = make { FakeHermesApi(it) }
        c.connect(url = "http://h:1", apiKey = "k")
        c.disconnect()
        assertNull(c.activeEndpoint.value)
        assertEquals(ConnectionStatus.disconnected, c.state.value.status)
        assertEquals("http://h:1", c.state.value.serverUrl)
        assertEquals("k", keys.key)
    }

    @Test
    fun normalizeAddsSchemeAndRejectsUnsupportedPaths() {
        assertEquals("http://192.168.1.5:8642", normalizeServerUrl("  192.168.1.5:8642 "))
        assertEquals("http://localhost:8642", normalizeServerUrl("localhost:8642/"))
        assertNull(normalizeServerUrl("http://host:8642/v1"))
        assertEquals("https://example.com/p/coding", normalizeServerUrl("https://example.com/p/coding/"))
        assertEquals("http://host:1", normalizeServerUrl("HTTP://Host:1//"))
        assertEquals("http://myhost", normalizeServerUrl("myhost"))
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
    fun hostLabelOmitsMissingPortAndIsEmptyWithoutUrl() {
        assertEquals("", ServerConnectionState().hostLabel)
        assertEquals("example.com", ServerConnectionState(serverUrl = "https://example.com").hostLabel)
        assertNotNull(ServerConnectionState(serverUrl = "garbage").hostLabel)
    }
}
