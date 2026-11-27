package dev.hermesvoice.testing

import dev.hermesvoice.settings.ApiKeyStore
import dev.hermesvoice.settings.AppSettings
import dev.hermesvoice.settings.SettingsStore

/** [SettingsStore] that keeps the last saved settings in [saved] and counts saves. */
class MemorySettingsStore(var saved: AppSettings = AppSettings()) : SettingsStore {
    var saves: Int = 0
        private set

    override suspend fun load(): AppSettings = saved

    override suspend fun save(settings: AppSettings) {
        saved = settings
        saves++
    }
}

/** Alias of [MemorySettingsStore] under the name the chat fakes used. */
typealias InMemorySettingsStore = MemorySettingsStore

/** [ApiKeyStore] holding the key in [key]; an empty key counts as none. */
class MemoryApiKeyStore(var key: String? = null) : ApiKeyStore {
    override suspend fun read(): String? = key

    override suspend fun write(key: String?) {
        this.key = if (key.isNullOrEmpty()) null else key
    }
}
