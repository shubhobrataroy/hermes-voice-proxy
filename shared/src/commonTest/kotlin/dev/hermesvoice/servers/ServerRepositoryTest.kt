package dev.hermesvoice.servers

import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class ServerRepositoryTest {
    private val prefs = MapSettings()
    private val keys = InMemoryServerKeyStore()
    private var ids = 0

    private fun repo() = ServerRepository(PrefsServerStore(prefs), keys, newId = { "id${++ids}" })

    @Test
    fun discoveryPreservesExistingCredentialsAndStoresDashboardLoginSeparately() = runTest {
        val r = repo()
        r.load(null) { null }
        val home = r.save(null, "Home", "http://home", "root-key")
        r.saveProfile(home.id, "coding", "My coding", "coding-key")
        r.saveDashboard(home.id, "http://home:9119", "synthetic-login")
        r.addDiscoveredProfiles(home.id, listOf(HermesProfile("coding", "Changed"), HermesProfile("work", "Work")))
        assertEquals("My coding", r.state.value.byId(home.id)!!.profile("coding")!!.label)
        assertEquals("coding-key", r.key(home.id, "coding"))
        assertEquals("root-key", r.key(home.id))
        assertEquals("synthetic-login", r.dashboardLogin(home.id))
        val reloaded = repo()
        reloaded.load(null) { null }
        assertEquals("http://home:9119", reloaded.state.value.byId(home.id)!!.dashboardUrl)
        assertEquals("Work", reloaded.state.value.byId(home.id)!!.profile("work")!!.label)
        r.remove(home.id)
        assertNull(r.dashboardLogin(home.id))
    }

    @Test
    fun dashboardRefreshUpdatesMetadataAndPreservesLocalProfilePreferences() = runTest {
        val r = repo()
        r.load(null) { null }
        val server = r.save(null, "Home", "http://home", "root-key")
        val coding = HermesProfile(route = "coding", label = "Coding", dashboardLabel = "Coding", skillCount = 2)
        r.addDiscoveredProfiles(server.id, listOf(coding))
        r.saveProfile(server.id, "coding", "Coding", "coding-key")
        r.setProfileVoice(server.id, "coding", "")
        r.setConfirmVoiceProfileSwitch(false)
        r.setActive(server.id, "coding")
        val lastUsed = r.state.value.active!!.profile("coding")!!.lastUsed
        r.addDiscoveredProfiles(server.id, listOf(
            coding.copy(label = "Coder", dashboardLabel = "Coder", model = "provider/model", skillCount = 8),
            HermesProfile(description = "Server default", dashboardLabel = "Default"),
        ))

        val reloaded = repo().also { it.load(null) { null } }
        val current = reloaded.state.value.active!!.profile("coding")!!
        assertEquals("Coder", current.label)
        assertEquals("provider/model", current.model)
        assertEquals(8, current.skillCount)
        assertEquals("", current.voiceModelId)
        assertNull(current.resolvedVoiceModelId("app-default"))
        assertTrue(lastUsed != null)
        assertEquals(lastUsed, current.lastUsed)
        assertEquals("coding-key", reloaded.key(server.id, "coding"))
        assertEquals("Server default", reloaded.state.value.active!!.profile("")!!.description)
        assertFalse(reloaded.state.value.confirmVoiceProfileSwitch)
    }

    @Test
    fun profileKeysAndSelectionsAreScopedToServerAndRoute() = runTest {
        val r = repo()
        r.load(null) { null }
        val home = r.save(null, "Home", "http://home", "root-key")
        val office = r.save(null, "Office", "http://office", "office-key")
        r.saveProfile(home.id, "coding", "Coding", "home-coding")
        r.saveProfile(office.id, "coding", "Coding", "office-coding")
        r.setActive(home.id, "coding")
        assertEquals("home-coding", r.key(home.id, "coding"))
        assertEquals("office-coding", r.key(office.id, "coding"))
        assertEquals("root-key", r.key(home.id))
        assertEquals("coding", r.state.value.activeRoute)
        r.adopt("http://home/p/coding", "home-coding")
        assertEquals("root-key", r.key(home.id))
        val reloaded = repo()
        reloaded.load(null) { null }
        assertEquals("coding", reloaded.state.value.activeRoute)
    }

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
    fun editingOntoAnotherHostIsRejectedWithoutChangingAnyProfilesOrKeys() = runTest {
        val r = repo()
        r.load(null) { null }
        val home = r.save(null, "Home", "http://h:1", "home-root")
        val office = r.save(null, "Office", "http://o:1", "office-root")
        r.saveProfile(office.id, "coding", "Coding", "office-coding")
        assertFailsWith<IllegalArgumentException> { r.save(home.id, "Home", "http://o:1", "new-key") }
        assertEquals(listOf(home.id, office.id), r.state.value.servers.map { it.id })
        assertEquals("home-root", r.key(home.id))
        assertEquals("office-root", r.key(office.id))
        assertEquals("office-coding", r.key(office.id, "coding"))
    }

    @Test
    fun legacyNamedUrlMigratesIntoNamedSlotOnly() = runTest {
        val r = repo()
        r.load("http://h:1/p/coding") { "coding-key" }
        val server = r.state.value.active!!
        assertEquals("http://h:1", server.baseUrl)
        assertEquals("coding", r.state.value.activeRoute)
        assertNull(r.key(server.id))
        assertEquals("coding-key", r.key(server.id, "coding"))
        assertEquals("coding", repo().also { it.load(null) { null } }.state.value.activeRoute)
    }

    @Test
    fun saveRejectsProfileUrlsBeforeChangingRootKey() = runTest {
        val r = repo()
        r.load(null) { null }
        val server = r.save(null, "Home", "http://h:1", "root-key")
        assertFailsWith<IllegalArgumentException> { r.save(server.id, "Home", "http://h:1/p/coding", "coding-key") }
        assertEquals("root-key", r.key(server.id))
        assertNull(r.key(server.id, "coding"))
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
