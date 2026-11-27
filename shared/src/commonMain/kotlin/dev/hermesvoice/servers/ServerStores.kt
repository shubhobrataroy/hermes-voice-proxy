package dev.hermesvoice.servers

import com.russhwolf.settings.Settings
import kotlinx.serialization.json.Json

/** Plain-preferences persistence for [ServerList]. Holds no API keys. */
interface ServerStore {
    suspend fun load(): ServerList?

    suspend fun save(list: ServerList)
}

/**
 * Secure persistence for each server's API key, keyed by [ServerProfile.id]:
 * the Android Keystore, the iOS Keychain, or memory where there is neither.
 */
interface ServerKeyStore {
    suspend fun read(serverId: String): String?

    /** Null or empty deletes the key. */
    suspend fun write(serverId: String, key: String?)
}

/** Stores [ServerList] as one JSON string in the app's preferences. */
class PrefsServerStore(private val settings: Settings) : ServerStore {
    override suspend fun load(): ServerList? {
        val raw = settings.getStringOrNull(STORAGE_KEY)
        if (raw.isNullOrEmpty()) return null
        return try {
            json.decodeFromString(ServerList.serializer(), raw)
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun save(list: ServerList) {
        settings.putString(STORAGE_KEY, json.encodeToString(ServerList.serializer(), list))
    }

    companion object {
        const val STORAGE_KEY = "servers_v1"
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}

/** Keys in memory only, for platforms without a keystore; gone when the process ends. */
class InMemoryServerKeyStore : ServerKeyStore {
    private val keys = mutableMapOf<String, String>()

    override suspend fun read(serverId: String): String? = keys[serverId]

    override suspend fun write(serverId: String, key: String?) {
        if (key.isNullOrEmpty()) keys.remove(serverId) else keys[serverId] = key
    }
}
