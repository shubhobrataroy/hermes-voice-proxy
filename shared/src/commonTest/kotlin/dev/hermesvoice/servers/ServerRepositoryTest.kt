package dev.hermesvoice.servers

import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class ServerRepositoryTest {
    private val prefs = MapSettings()
    private val keys = InMemoryServerKeyStore()
    private var ids = 0

    private fun repo() = ServerRepository(PrefsServerStore(prefs), keys, newId = { "id${++ids}" })

    @Test
    fun migratesTheOneSavedServerAsActiveWithItsKey() = runTest {
        val r = repo()
        r.load("http://192.168.1.10:8642") { "secret" }
        val list = r.state.value
        val only = list.servers.single()
        assertEquals(only.id, list.activeId)
        assertEquals("http://192.168.1.10:8642", only.baseUrl)
        assertEquals("192.168.1.10:8642", only.name)
        assertTrue(only.hasApiKey)
        assertEquals("secret", r.key(only.id))
    }

    @Test
    fun noLegacyServerMeansAnEmptyList() = runTest {
        val r = repo()
        r.load(null) { "ignored" }
        assertTrue(r.state.value.servers.isEmpty())
        assertNull(r.state.value.activeId)
    }

    @Test
    fun aSavedListWinsOverTheLegacyServer() = runTest {
        repo().apply { load(null) { null }; save(null, "Office", "http://10.0.0.42:8642", "") }
        val again = repo()
        again.load("http://192.168.1.10:8642") { "secret" }
        assertEquals(listOf("Office"), again.state.value.servers.map { it.name })
    }

    @Test
    fun keysNeverReachThePlainPreferences() = runTest {
        val r = repo()
        r.load(null) { null }
        r.save(null, "Cloud", "https://hermes.example.com", "top-secret-key")
        val stored = prefs.getStringOrNull(PrefsServerStore.STORAGE_KEY)!!
        assertFalse(stored.contains("top-secret-key"))
        assertTrue(stored.contains("Cloud"))
        assertEquals("top-secret-key", r.key(r.state.value.servers.single().id))
    }

    @Test
    fun firstSavedServerBecomesActiveLaterOnesDoNot() = runTest {
        val r = repo()
        r.load(null) { null }
        val first = r.save(null, "Home", "http://h:1", "")
        val second = r.save(null, "Office", "http://o:1", "")
        assertEquals(first.id, r.state.value.activeId)
        assertEquals(listOf(first.id, second.id), r.state.value.servers.map { it.id })
    }

    @Test
    fun savingAnAddressAlreadySavedUpdatesThatServer() = runTest {
        val r = repo()
        r.load(null) { null }
        val first = r.save(null, "Home", "http://h:1", "a")
        val again = r.save(null, "Home lab", "http://h:1", "")
        assertEquals(first.id, again.id)
        assertEquals("Home lab", r.state.value.servers.single().name)
        assertFalse(r.state.value.servers.single().hasApiKey)
        assertNull(r.key(first.id))
    }

    @Test
    fun editingAnAddressOntoAnotherServerMergesThem() = runTest {
        val r = repo()
        r.load(null) { null }
        val home = r.save(null, "Home", "http://h:1", "")
        val office = r.save(null, "Office", "http://o:1", "k")
        r.save(home.id, "Home", "http://o:1", "")
        assertEquals(listOf(home.id), r.state.value.servers.map { it.id })
        assertNull(r.key(office.id))
    }

    @Test
    fun renameRemoveAndActive() = runTest {
        val r = repo()
        r.load(null) { null }
        val a = r.save(null, "A", "http://a:1", "k")
        val b = r.save(null, "B", "http://b:1", "")
        r.rename(b.id, "  Office  ")
        r.rename(b.id, "   ")
        assertEquals("Office", r.state.value.byId(b.id)!!.name)
        r.remove(a.id)
        assertNull(r.state.value.activeId)
        assertNull(r.key(a.id))
        r.setActive(b.id)
        assertEquals(b.id, r.state.value.activeId)
    }

    @Test
    fun adoptAddsAnUnknownServerAndMarksItInUse() = runTest {
        val r = repo()
        r.load(null) { null }
        val a = r.save(null, "A", "http://a:1", "")
        val id = r.adopt("http://b:2", "kb")
        assertEquals(id, r.state.value.activeId)
        assertEquals("b:2", r.state.value.byId(id)!!.name)
        assertEquals("kb", r.key(id))
        assertEquals(id, r.adopt("http://b:2", "kb"))
        r.adopt("http://a:1", "new")
        assertEquals(a.id, r.state.value.activeId)
        assertEquals("new", r.key(a.id))
        assertTrue(r.state.value.byId(a.id)!!.hasApiKey)
    }

    @Test
    fun autoSwitchAndSeenSurviveAReload() = runTest {
        val r = repo()
        r.load(null) { null }
        val a = r.save(null, "A", "http://a:1", "")
        r.setAutoSwitch(true)
        r.recordSeen(a.id, ServerCapabilities(agentChat = true, streaming = true, serverVoice = false))
        val again = repo()
        again.load(null) { null }
        assertTrue(again.state.value.autoSwitch)
        assertEquals(true, again.state.value.byId(a.id)!!.capabilities!!.streaming)
        assertTrue(again.state.value.byId(a.id)!!.lastSeen != null)
    }
}
