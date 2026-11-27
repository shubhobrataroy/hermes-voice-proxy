package dev.hermesvoice.servers

import dev.hermesvoice.connection.hostLabelOf
import dev.hermesvoice.hermes.normalizeServerUrl
import kotlin.random.Random
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The saved servers. Every change is persisted at once: the list in plain
 * preferences ([ServerStore]), each API key in secure storage
 * ([ServerKeyStore]). Like the other controllers it assumes a single-threaded
 * caller.
 */
class ServerRepository(
    private val store: ServerStore,
    private val keys: ServerKeyStore,
    private val clock: Clock = Clock.System,
    private val newId: () -> String = { "s" + Random.nextLong().toULong().toString(36) },
) {
    private val _state = MutableStateFlow(ServerList())
    val state: StateFlow<ServerList> = _state.asStateFlow()

    /**
     * Loads the saved list. When there is none yet and an earlier version of
     * the app saved a single server ([legacyUrl], with its key from
     * [legacyKey]), that server becomes the first entry and the one in use.
     */
    suspend fun load(legacyUrl: String?, legacyKey: suspend () -> String?) {
        val saved = store.load()
        if (saved != null) {
            _state.value = saved
            return
        }
        val url = legacyUrl?.let(::normalizeServerUrl)
        if (url == null) {
            _state.value = ServerList()
            return
        }
        val key = legacyKey()
        val profile = ServerProfile(
            id = newId(),
            name = defaultName(url),
            baseUrl = url,
            hasApiKey = !key.isNullOrEmpty(),
        )
        keys.write(profile.id, key)
        commit(ServerList(servers = listOf(profile), activeId = profile.id))
    }

    suspend fun key(id: String): String? = keys.read(id)

    /**
     * Adds a server, or updates the one already saved under [id] or under the
     * same address. Returns the saved profile. [apiKey] replaces the stored key;
     * empty removes it.
     */
    suspend fun save(id: String?, name: String, baseUrl: String, apiKey: String): ServerProfile {
        val list = _state.value
        val existing = id?.let(list::byId) ?: list.byUrl(baseUrl)
        val key = apiKey.trim()
        val clash = list.byUrl(baseUrl)?.takeIf { it.id != existing?.id }
        val profile = (existing ?: ServerProfile(id = newId(), name = "", baseUrl = baseUrl)).copy(
            name = name.trim().ifEmpty { defaultName(baseUrl) },
            baseUrl = baseUrl,
            hasApiKey = key.isNotEmpty(),
        ).let { if (existing != null && existing.baseUrl != baseUrl) it.copy(capabilities = null, lastSeen = null) else it }
        keys.write(profile.id, key)
        val servers = list.servers
            .filter { it.id != clash?.id }
            .let { rest -> if (existing == null) rest + profile else rest.map { if (it.id == profile.id) profile else it } }
        if (clash != null) keys.write(clash.id, null)
        val activeId = when {
            list.activeId == null -> profile.id
            list.activeId == clash?.id -> profile.id
            else -> list.activeId
        }
        commit(list.copy(servers = servers, activeId = activeId))
        return profile
    }

    suspend fun rename(id: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        update(id) { it.copy(name = trimmed) }
    }

    /** Removes a server and its key. If it was in use, nothing is until [setActive]. */
    suspend fun remove(id: String) {
        val list = _state.value
        if (list.byId(id) == null) return
        keys.write(id, null)
        commit(
            list.copy(
                servers = list.servers.filter { it.id != id },
                activeId = list.activeId.takeIf { it != id },
            ),
        )
    }

    suspend fun setActive(id: String?) {
        val list = _state.value
        if (id != null && list.byId(id) == null) return
        if (list.activeId == id) return
        commit(list.copy(activeId = id))
    }

    suspend fun setAutoSwitch(on: Boolean) {
        if (_state.value.autoSwitch == on) return
        commit(_state.value.copy(autoSwitch = on))
    }

    /** Records a passed check: when, and what the server can do. */
    suspend fun recordSeen(id: String, capabilities: ServerCapabilities) {
        update(id) { it.copy(lastSeen = clock.now().toEpochMilliseconds(), capabilities = capabilities) }
    }

    /**
     * The app connected to [baseUrl] with [apiKey] (from the first-run Connect
     * screen, or a restore): make sure it is saved, keep its key, and mark it in
     * use. Returns its id.
     */
    suspend fun adopt(baseUrl: String, apiKey: String?): String {
        val list = _state.value
        val key = apiKey.orEmpty()
        val existing = list.byUrl(baseUrl)
        if (existing == null) return save(null, "", baseUrl, key).id.also { setActive(it) }
        if (keys.read(existing.id).orEmpty() != key) {
            keys.write(existing.id, key)
            update(existing.id) { it.copy(hasApiKey = key.isNotEmpty()) }
        }
        setActive(existing.id)
        return existing.id
    }

    private suspend fun update(id: String, change: (ServerProfile) -> ServerProfile) {
        val list = _state.value
        if (list.byId(id) == null) return
        commit(list.copy(servers = list.servers.map { if (it.id == id) change(it) else it }))
    }

    private suspend fun commit(next: ServerList) {
        _state.value = next
        store.save(next)
    }

    companion object {
        /** A server added without a name is called by its address. */
        fun defaultName(baseUrl: String): String = hostLabelOf(baseUrl)
    }
}
