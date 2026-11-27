package dev.hermesvoice.settings

import com.russhwolf.settings.Settings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Stores [AppSettings] as one JSON string in a [Settings] (platform preferences). */
class PrefsSettingsStore(private val settings: Settings) : SettingsStore {
    override suspend fun load(): AppSettings {
        val raw = settings.getStringOrNull(STORAGE_KEY)
        if (raw.isNullOrEmpty()) return AppSettings()
        return try {
            val decoded = Json.parseToJsonElement(raw) as? JsonObject ?: return AppSettings()
            AppSettings.fromJson(decoded)
        } catch (_: Exception) {
            AppSettings()
        }
    }

    override suspend fun save(settings: AppSettings) {
        this.settings.putString(STORAGE_KEY, settings.toJson().toString())
    }

    companion object {
        const val STORAGE_KEY = "app_settings_v1"
    }
}

/**
 * Keeps the API key in memory only, for platforms without a keystore (it is
 * gone when the process ends).
 */
class InMemoryApiKeyStore(initial: String? = null) : ApiKeyStore {
    private var key: String? = initial?.takeIf { it.isNotEmpty() }

    override suspend fun read(): String? = key

    override suspend fun write(key: String?) {
        this.key = key?.takeIf { it.isNotEmpty() }
    }
}
