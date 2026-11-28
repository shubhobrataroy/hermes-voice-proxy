package dev.hermesvoice.servers

import dev.hermesvoice.connection.hostLabelOf
import dev.hermesvoice.hermes.parseServerUrl
import dev.hermesvoice.hermes.isValidProfileRoute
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
            // Older records carry root metadata on the server itself.
            val migrated = saved.copy(servers = saved.servers.map { server ->
                if (server.profiles == listOf(HermesProfile())) server.copy(
                    profiles = listOf(HermesProfile(hasApiKey = server.hasApiKey, lastSeen = server.lastSeen, capabilities = server.capabilities)),
                ) else server
            })
            commit(migrated)
            return
        }
        val parsed = legacyUrl?.let(::parseServerUrl)
        if (parsed == null) {
            _state.value = ServerList()
            return
        }
        val key = legacyKey()
        val root = HermesProfile(hasApiKey = parsed.route.isEmpty() && !key.isNullOrEmpty())
        val profiles = if (parsed.route.isEmpty()) listOf(root) else listOf(
            root, HermesProfile(route = parsed.route, label = parsed.route, hasApiKey = !key.isNullOrEmpty()),
        )
        val server = ServerProfile(
            id = newId(), name = defaultName(parsed.baseUrl), baseUrl = parsed.baseUrl,
            hasApiKey = root.hasApiKey, profiles = profiles, lastProfileRoute = parsed.route,
        )
        keys.write(keySlot(server.id, parsed.route), key)
        commit(ServerList(servers = listOf(server), activeId = server.id))
    }

    private fun keySlot(id: String, route: String): String = if (route.isEmpty()) id else "$id/profile/$route"

    suspend fun key(id: String, route: String = ""): String? = keys.read(keySlot(id, route))

    suspend fun dashboardLogin(id: String): String? = keys.read("$id/dashboard")

    suspend fun saveDashboard(id: String, url: String, login: String) {
        keys.write("$id/dashboard", login)
        update(id) { it.copy(dashboardUrl = url) }
    }

    suspend fun addDiscoveredProfiles(id: String, profiles: List<HermesProfile>) {
        update(id) { server ->
            val found = profiles.associateBy { it.route }
            val updated = server.profiles.map { saved ->
                val remote = found[saved.route] ?: return@map saved
                val defaultLabel = saved.route.ifEmpty { "Default" }
                val label = if (saved.label == defaultLabel || saved.label == saved.dashboardLabel) remote.label else saved.label
                saved.copy(
                    label = label,
                    description = remote.description,
                    model = remote.model,
                    skillCount = remote.skillCount,
                    dashboardLabel = remote.dashboardLabel,
                )
            }
            server.copy(profiles = updated + found.values.filter { server.profile(it.route) == null })
        }
    }

    suspend fun saveProfile(id: String, route: String, label: String, apiKey: String): HermesProfile {
        require(route.isEmpty() || isValidProfileRoute(route))
        val server = requireNotNull(_state.value.byId(id))
        val old = server.profile(route)
        val key = apiKey.trim()
        val profile = (old ?: HermesProfile(route = route)).copy(
            label = label.trim().ifEmpty { route.ifEmpty { "Default" } },
            hasApiKey = key.isNotEmpty(),
        )
        keys.write(keySlot(id, route), key.ifEmpty { null })
        update(id) { it.copy(hasApiKey = if (route.isEmpty()) key.isNotEmpty() else it.hasApiKey, profiles = it.profiles.map { p -> if (p.route == route) profile else p }.let { profiles -> if (old == null) profiles + profile else profiles }) }
        return profile
    }

    /**
     * Adds a server, or updates the one already saved under [id] or under the
     * same address. Returns the saved profile. [apiKey] replaces the stored key;
     * empty removes it.
     */
    suspend fun save(id: String?, name: String, baseUrl: String, apiKey: String): ServerProfile {
        val parsed = requireNotNull(parseServerUrl(baseUrl))
        require(parsed.route.isEmpty()) { "Save a host URL; use saveProfile for named routes." }
        val hostUrl = parsed.baseUrl
        val list = _state.value
        val previous = id?.let(list::byId)
        require(previous == null || list.byUrl(hostUrl)?.id.let { it == null || it == previous.id }) {
            "Another saved server already uses this address."
        }
        val hostChanged = previous != null && previous.baseUrl != hostUrl
        val existing = if (hostChanged) null else previous ?: list.byUrl(hostUrl)
        val key = apiKey.trim()
        val clash = list.byUrl(hostUrl)?.takeIf { it.id != existing?.id }
        val profile = (existing ?: ServerProfile(id = newId(), name = "", baseUrl = hostUrl)).copy(
            name = name.trim().ifEmpty { defaultName(hostUrl) },
            baseUrl = hostUrl,
            hasApiKey = key.isNotEmpty(),
            profiles = (existing?.profiles ?: listOf(HermesProfile())).map { if (it.route.isEmpty()) it.copy(hasApiKey = key.isNotEmpty()) else it },
        ).let { if (existing != null && existing.baseUrl != hostUrl) it.copy(capabilities = null, lastSeen = null) else it }
        keys.write(profile.id, key)
        val servers = list.servers
            .filter { it.id != clash?.id && (!hostChanged || it.id != previous?.id) }
            .let { rest -> if (existing == null) rest + profile else rest.map { if (it.id == profile.id) profile else it } }
        if (clash != null) clash.profiles.forEach { keys.write(keySlot(clash.id, it.route), null) }
        if (hostChanged && previous != null) {
            previous.profiles.forEach { keys.write(keySlot(previous.id, it.route), null) }
            keys.write("${previous.id}/dashboard", null)
        }
        val activeId = when {
            list.activeId == null -> profile.id
            list.activeId == clash?.id || (hostChanged && list.activeId == previous?.id) -> profile.id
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
        list.byId(id)?.profiles?.forEach { keys.write(keySlot(id, it.route), null) }
        keys.write("$id/dashboard", null)
        commit(
            list.copy(
                servers = list.servers.filter { it.id != id },
                activeId = list.activeId.takeIf { it != id },
            ),
        )
    }

    suspend fun setActive(id: String?, route: String = "") {
        val list = _state.value
        val target = list.byId(id.orEmpty())?.profile(route)
        if (id != null && target == null) return
        if (list.activeId == id && list.activeRoute == route && (target == null || target.lastUsed != null)) return
        val now = clock.now().toEpochMilliseconds()
        commit(list.copy(activeId = id, servers = list.servers.map { server ->
            if (server.id != id) server else server.copy(
                lastProfileRoute = route,
                profiles = server.profiles.map { if (it.route == route) it.copy(lastUsed = now) else it },
            )
        }))
    }

    suspend fun setProfileVoice(id: String, route: String, modelId: String?) = update(id) { server ->
        server.copy(profiles = server.profiles.map { if (it.route == route) it.copy(voiceModelId = modelId) else it })
    }

    suspend fun setConfirmVoiceProfileSwitch(confirm: Boolean) {
        val list = _state.value
        if (list.confirmVoiceProfileSwitch != confirm) commit(list.copy(confirmVoiceProfileSwitch = confirm))
    }

    suspend fun setAutoSwitch(on: Boolean) {
        if (_state.value.autoSwitch == on) return
        commit(_state.value.copy(autoSwitch = on))
    }

    /** Records a passed check: when, and what the server can do. */
    suspend fun recordSeen(id: String, capabilities: ServerCapabilities, route: String = "") {
        val now = clock.now().toEpochMilliseconds()
        update(id) { server -> server.copy(
            lastSeen = if (route.isEmpty()) now else server.lastSeen,
            capabilities = if (route.isEmpty()) capabilities else server.capabilities,
            profiles = server.profiles.map { if (it.route == route) it.copy(lastSeen = now, capabilities = capabilities) else it },
        ) }
    }

    /**
     * The app connected to [baseUrl] with [apiKey] (from the first-run Connect
     * screen, or a restore): make sure it is saved, keep its key, and mark it in
     * use. Returns its id.
     */
    suspend fun adopt(baseUrl: String, apiKey: String?): String {
        val parsed = requireNotNull(parseServerUrl(baseUrl)) { "Invalid server URL" }
        val host = parsed.baseUrl
        val route = parsed.route
        val list = _state.value
        val key = apiKey.orEmpty()
        val existing = list.byUrl(host)
        if (existing == null) {
            val server = save(null, "", host, if (route.isEmpty()) key else "")
            if (route.isNotEmpty()) saveProfile(server.id, route, route, key)
            setActive(server.id, route)
            return server.id
        }
        if (route.isNotEmpty()) {
            if (existing.profile(route) == null || this.key(existing.id, route).orEmpty() != key) {
                saveProfile(existing.id, route, existing.profile(route)?.label ?: route, key)
            }
        } else if (keys.read(existing.id).orEmpty() != key) {
            keys.write(existing.id, key)
            update(existing.id) { server -> server.copy(hasApiKey = key.isNotEmpty(), profiles = server.profiles.map { if (it.route.isEmpty()) it.copy(hasApiKey = key.isNotEmpty()) else it }) }
        }
        setActive(existing.id, route)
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
