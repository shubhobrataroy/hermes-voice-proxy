package dev.hermesvoice.settings

import com.russhwolf.settings.MapSettings
import dev.hermesvoice.testing.MemorySettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class SettingsStoreTest {
    @Test
    fun roundTripsEveryField() = runTest {
        val store = PrefsSettingsStore(MapSettings())
        val saved = AppSettings(
            serverUrl = "http://10.0.0.2:8642",
            voiceRoute = VoiceRoutePreference.hermes,
            handsFree = false,
            interruptBySpeaking = false,
            keepScreenAwake = true,
            spokenLanguage = "hi-IN",
        )
        store.save(saved)
        val loaded = store.load()
        assertEquals("http://10.0.0.2:8642", loaded.serverUrl)
        assertEquals(VoiceRoutePreference.hermes, loaded.voiceRoute)
        assertFalse(loaded.handsFree)
        assertFalse(loaded.interruptBySpeaking)
        assertTrue(loaded.keepScreenAwake)
        assertEquals("hi-IN", loaded.spokenLanguage)
    }

    @Test
    fun missingDataGivesDefaults() = runTest {
        val s = PrefsSettingsStore(MapSettings()).load()
        assertNull(s.serverUrl)
        assertEquals(VoiceRoutePreference.automatic, s.voiceRoute)
        assertTrue(s.handsFree)
    }

    private suspend fun assertCorruptGivesDefaults(bad: String) {
        val s = PrefsSettingsStore(MapSettings("app_settings_v1" to bad)).load()
        assertNull(s.serverUrl)
        assertEquals(VoiceRoutePreference.automatic, s.voiceRoute)
    }

    @Test
    fun corruptNotJsonGivesDefaults() = runTest { assertCorruptGivesDefaults("{not json") }

    @Test
    fun corruptArrayGivesDefaults() = runTest { assertCorruptGivesDefaults("[1,2]") }

    @Test
    fun corruptStringGivesDefaults() = runTest { assertCorruptGivesDefaults("\"text\"") }

    @Test
    fun corruptEmptyGivesDefaults() = runTest { assertCorruptGivesDefaults("") }

    @Test
    fun wronglyTypedFieldsGiveDefaultsInsteadOfThrowing() = runTest {
        val store = PrefsSettingsStore(
            MapSettings("app_settings_v1" to """{"handsFree": "yes", "voiceRoute": 7}"""),
        )
        val s = store.load()
        assertTrue(s.handsFree)
        assertEquals(VoiceRoutePreference.automatic, s.voiceRoute)
    }

    @Test
    fun savesUnderTheStorageKey() = runTest {
        val prefs = MapSettings()
        PrefsSettingsStore(prefs).save(AppSettings(serverUrl = "http://h:1"))
        assertTrue(prefs.getString("app_settings_v1", "").contains("http://h:1"))
    }

    @Test
    fun inMemoryApiKeyStoreTreatsEmptyAsDeleted() = runTest {
        val keys = InMemoryApiKeyStore()
        assertNull(keys.read())
        keys.write("secret")
        assertEquals("secret", keys.read())
        keys.write("")
        assertNull(keys.read())
    }

    @Test
    fun controllerUpdatesStateAndSaves() = runTest {
        val store = MemorySettingsStore()
        val controller = SettingsController(AppSettings(handsFree = true), store)
        controller.update { it.copy(handsFree = false, serverUrl = "http://h:1") }
        assertFalse(controller.state.value.handsFree)
        assertEquals("http://h:1", store.saved.serverUrl)
        assertEquals(1, store.saves)
    }
}
