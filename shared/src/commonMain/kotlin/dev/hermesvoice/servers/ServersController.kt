package dev.hermesvoice.servers

import dev.hermesvoice.connection.ConnectionController
import dev.hermesvoice.connection.ConnectionStatus
import dev.hermesvoice.connection.ServerProbe
import dev.hermesvoice.hermes.HermesTimeout
import dev.hermesvoice.hermes.HermesUnreachable
import dev.hermesvoice.hermes.normalizeServerUrl
import dev.hermesvoice.hermes.profileUrl
import dev.hermesvoice.hermes.isValidProfileRoute
import dev.hermesvoice.hermes.parseServerUrl
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private class DashboardLogin(val username: String, val password: String, val address: String? = null)

enum class ProfileRefreshResult { refreshed, signInRequired, dashboardAddressRequired, unavailable }

private enum class ProfileConnection { switch, startup, recovery }

/** How a saved server looked at its last check. */
enum class ServerStatus { unknown, checking, online, needsKey, offline }

data class ServerHealth(
    val status: ServerStatus = ServerStatus.unknown,
    val capabilities: ServerCapabilities? = null,
    val pingMs: Long? = null,
)

/**
 * Manages the saved servers: health checks, which one is in use, the Connect
 * form opened from Servers, LAN discovery and switching automatically when
 * the server in use drops.
 *
 * The server in use is the one [ConnectionController] is bound to; the API
 * client every turn uses (the OpenAI-compatible `engine:remote` tier) follows
 * [ConnectionController.activeEndpoint], so [select] rebinds it by switching
 * the connection.
 *
 * @param busy true while a voice or chat turn runs; switching waits for it.
 * @param turnFailures errors that ended a turn, to notice the server dropping.
 */
class ServersController(
    private val repository: ServerRepository,
    private val connection: ConnectionController,
    private val probe: ServerProbe,
    private val discovery: ServerDiscovery,
    busy: Flow<Boolean>,
    private val turnFailures: Flow<Throwable>,
    private val scope: CoroutineScope,
    private val healthTimeout: Duration = HEALTH_TIMEOUT,
    private val noticeDuration: Duration = NOTICE_DURATION,
    private val retryInterval: Duration = RETRY_INTERVAL,
    private val log: (String) -> Unit = { println("HermesServers: $it") },
    private val beginSwitch: () -> Boolean = { true },
    private val endSwitch: () -> Unit = {},
    private val prepareSwitch: suspend (ServerProfile, String) -> (() -> Boolean) = { _, _ -> { true } },
    private val initiallyBound: Pair<String, String>? = null,
    private val dashboard: DashboardProfileDiscovery? = null,
    private val clearHistory: suspend (ServerProfile, String, Boolean) -> Unit = { _, _, _ -> },
    private val stopVoice: suspend () -> Unit = {},
) {
    val list: StateFlow<ServerList> get() = repository.state

    suspend fun discoverProfiles(id: String, url: String, username: String, password: String): Boolean =
        discoverProfiles(id, url, DashboardLogin(username, password))

    suspend fun discoverWithSavedLogin(id: String, url: String): Boolean {
        val login = dashboardLogin(id) ?: return false
        val address = dashboardAddress(url) ?: return false
        if (login.address != null && login.address != address) return false
        return discoverProfiles(id, address, login)
    }

    private suspend fun discoverProfiles(id: String, url: String, login: DashboardLogin): Boolean {
        val server = list.value.byId(id) ?: return false
        val address = dashboardAddress(url) ?: return false
        return try {
            refreshFromDashboard(server, address, login)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    suspend fun refreshProfiles(id: String): Boolean {
        return findProfiles(id) == ProfileRefreshResult.refreshed
    }

    suspend fun findProfiles(id: String): ProfileRefreshResult {
        val server = repository.state.value.byId(id) ?: return ProfileRefreshResult.unavailable
        val login = dashboardLogin(id) ?: return ProfileRefreshResult.signInRequired
        val address = login.address ?: dashboardAddress(server.dashboardUrl)
            ?: return ProfileRefreshResult.dashboardAddressRequired
        return try {
            if (refreshFromDashboard(server, address, login)) ProfileRefreshResult.refreshed
            else ProfileRefreshResult.unavailable
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: DashboardAuthenticationException) {
            ProfileRefreshResult.signInRequired
        } catch (_: Exception) {
            ProfileRefreshResult.unavailable
        }
    }

    private suspend fun refreshFromDashboard(server: ServerProfile, address: String, login: DashboardLogin): Boolean {
        val discovery = dashboard ?: return false
        val profiles = discovery.list(address, login.username, login.password)
        if (list.value.byId(server.id)?.baseUrl != server.baseUrl) return false
        if (login.address != address || server.dashboardUrl != address) {
            val record = buildJsonObject {
                put("username", login.username)
                put("password", login.password)
                put("dashboardUrl", address)
            }.toString()
            repository.saveDashboard(server.id, address, record)
        }
        repository.addDiscoveredProfiles(server.id, profiles)
        return true
    }

    suspend fun profileDetails(id: String, route: String): HermesProfile? {
        val server = list.value.byId(id) ?: return null
        val profile = server.profile(route) ?: return null
        val discovery = dashboard ?: return null
        return try {
            val login = dashboardLogin(id) ?: return null
            val address = login.address ?: dashboardAddress(server.dashboardUrl) ?: return null
            discovery.details(address, login.username, login.password, profile)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun dashboardLogin(id: String): DashboardLogin? {
        return try {
            val saved = repository.dashboardLogin(id) ?: return null
            val json = Json.parseToJsonElement(saved) as? JsonObject ?: return null
            fun field(name: String) = (json[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val username = field("username") ?: return null
            val password = field("password") ?: return null
            DashboardLogin(username, password, field("dashboardUrl")?.let(::dashboardAddress))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun dashboardAddress(url: String): String? = parseServerUrl(url)?.takeIf { it.route.isEmpty() }?.baseUrl

    private val _health = MutableStateFlow<Map<String, ServerHealth>>(emptyMap())
    val health: StateFlow<Map<String, ServerHealth>> = _health.asStateFlow()

    /** True while a turn runs: the radios are disabled and say why. */
    val switchBlocked: StateFlow<Boolean> = busy.stateIn(scope, SharingStarted.Eagerly, false)

    /** Servers announced on this network that are not saved yet. */
    val found: StateFlow<List<DiscoveredServer>> = combine(discovery.found, repository.state) { found, list ->
        val saved = list.servers.map { it.baseUrl }.toSet()
        found
            .filter { (normalizeServerUrl(it.baseUrl) ?: it.baseUrl) !in saved }
            .distinctBy { normalizeServerUrl(it.baseUrl) ?: it.baseUrl }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _notice = MutableStateFlow<String?>(null)

    /** A short message after switching automatically; clears itself. */
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private var noticeJob: Job? = null
    private var autoSwitching = false
    private val switchLock = Mutex()
    private var bound = initiallyBound
    private val watchers = mutableListOf<Job>()

    /** Starts following the connection and turn failures. Call once, after the list is loaded. */
    fun start() {
        watchers += scope.launch(start = CoroutineStart.UNDISPATCHED) {
            connection.activeEndpoint.collect { endpoint ->
                if (endpoint == null) return@collect
                // Connected from first-run Connect, a restore or a switch: keep the list in step.
                val matchingBinding = bound?.takeIf { (id, route) ->
                    val server = repository.state.value.byId(id)
                    server != null && profileUrl(server.baseUrl, route) == endpoint.baseUrl
                }
                val id = matchingBinding?.first ?: repository.adopt(endpoint.baseUrl, endpoint.apiKey)
                val active = repository.state.value.byId(id)
                val route = matchingBinding?.second ?: active?.lastProfileRoute.orEmpty()
                if (active != null && bound != (id to route) && beginSwitch()) {
                    try {
                        if (prepareSwitch(active, route)()) bound = id to route
                    } finally { endSwitch() }
                }
                val caps = connection.activeCapabilities.value
                if (caps != null) {
                    val mine = ServerCapabilities.from(caps)
                    repository.recordSeen(id, mine, route)
                    setHealth(id, ServerHealth(ServerStatus.online, mine, _health.value[id]?.pingMs))
                }
            }
        }
        watchers += scope.launch { turnFailures.collect { onTurnFailed(it) } }
    }

    fun dispose() {
        watchers.forEach { it.cancel() }
        watchers.clear()
        discovery.stop()
    }

    /** Connects to the server in use at start-up. False when there is none. */
    suspend fun restore(): Boolean {
        val active = repository.state.value.active ?: return connection.restore()
        return switchTo(active.id, active.lastProfileRoute, mode = ProfileConnection.startup)
    }

    // ------------------------------------------------------------- health

    /** Checks every saved server at once, each with a short timeout. */
    suspend fun checkAll() {
        val servers = repository.state.value.servers
        coroutineScope { servers.map { async { check(it.id) } }.awaitAll() }
    }

    /**
     * Checks one server. When it is the server in use, it answers, and the
     * last connection to it had failed, the connection is made again.
     */
    suspend fun check(id: String): ServerHealth {
        val profile = repository.state.value.byId(id) ?: return ServerHealth()
        setHealth(id, _health.value[id]?.copy(status = ServerStatus.checking) ?: ServerHealth(ServerStatus.checking))
        val route = profile.lastProfileRoute
        val key = repository.key(id, route).orEmpty()
        val result = withTimeoutOrNull(healthTimeout) { probe.probe(profileUrl(profile.baseUrl, route), key) }
        val caps = result?.capabilities
        val next = when {
            result == null -> ServerHealth(ServerStatus.offline)
            caps != null -> ServerHealth(ServerStatus.online, ServerCapabilities.from(caps), result.pingMs)
            result.needsKey -> ServerHealth(ServerStatus.needsKey, pingMs = result.pingMs)
            else -> ServerHealth(ServerStatus.offline)
        }
        if (repository.state.value.byId(id) == null) return next
        setHealth(id, next)
        if (next.capabilities != null) repository.recordSeen(id, next.capabilities, route)
        if (next.status == ServerStatus.online) reconnect(id, route)
        return next
    }

    // ------------------------------------------------------------- recovery

    /**
     * While the connection to the server in use has failed, checks it every
     * [retryInterval] so the app reconnects once it is back. Runs until
     * cancelled: call it only while the app is in the foreground.
     */
    suspend fun keepReconnecting() {
        while (true) {
            val active = repository.state.value.active
            if (active != null && connectionFailed(active)) check(active.id)
            delay(retryInterval)
        }
    }

    /**
     * True when the last connection failed and it was a connection to [server].
     * A failed test of another address (first-run Connect) is left on screen.
     */
    private fun connectionFailed(server: ServerProfile): Boolean {
        val state = connection.state.value
        return state.status == ConnectionStatus.failed &&
            state.serverUrl == profileUrl(server.baseUrl, server.lastProfileRoute) &&
            // An address that does not parse keeps the previous URL in the state.
            state.error != ServerProbe.INVALID_ADDRESS
    }

    /**
     * Connects again to [id] and [route] if that profile is still in use and its
     * connection is in the failed state. Runs on [scope], so leaving the screen
     * that asked for the check does not leave the connection half done.
     */
    private fun reconnect(id: String, route: String) {
        scope.launch {
            switchTo(id, route, mode = ProfileConnection.recovery)
        }
    }

    private fun setHealth(id: String, health: ServerHealth) {
        _health.value = _health.value + (id to health)
    }

    // ------------------------------------------------------------ switching

    /**
     * Makes [id] the server in use and rebinds the connection to it. Refused
     * (false) while a turn runs, or when the server is known to be offline.
     */
    suspend fun select(id: String): Boolean {
        if (switchBlocked.value) return false
        if (_health.value[id]?.status == ServerStatus.offline) return false
        return switchTo(id, repository.state.value.byId(id)?.lastProfileRoute ?: "")
    }

    suspend fun selectProfile(id: String, route: String, endVoice: Boolean = false): Boolean = switchTo(id, route, endVoice)

    /** First-run Connect uses the same gate and binds history before publishing the endpoint. */
    suspend fun connect(url: String, key: String): Boolean = switchLock.withLock {
        if (switchBlocked.value || !beginSwitch()) return@withLock false
        try {
            connection.connect(url, key) {
                val normalized = normalizeServerUrl(url) ?: return@connect false
                val id = repository.adopt(normalized, key.trim())
                val server = repository.state.value.byId(id) ?: return@connect false
                val route = server.lastProfileRoute
                prepareSwitch(server, route)().also { if (it) bound = id to route }
            }
        } finally { endSwitch() }
    }

    private suspend fun switchTo(
        id: String,
        route: String,
        endVoice: Boolean = false,
        mode: ProfileConnection = ProfileConnection.switch,
    ): Boolean = switchLock.withLock {
        val current = repository.state.value
        val server = current.byId(id) ?: return@withLock false
        if (server.profile(route) == null) return@withLock false
        if (mode == ProfileConnection.recovery) {
            if (current.activeId != id || current.activeRoute != route || !connectionFailed(server)) return@withLock false
            log("profile in use answers again, reconnecting")
        }
        if (endVoice) stopVoice() else if (switchBlocked.value) return@withLock false
        if (!beginSwitch()) return@withLock false
        try {
            val activate = prepareSwitch(server, route)
            val url = profileUrl(server.baseUrl, route)
            val key = repository.key(id, route).orEmpty()
            val beforeActivate = suspend {
                activate().also { if (it) bound = id to route }
            }
            val connected = if (mode == ProfileConnection.startup) {
                connection.connect(url, key, beforeActivate)
            } else {
                connection.switchTo(url, key, beforeActivate)
            }
            if (connected) repository.setActive(id, route)
            connected
        } finally {
            endSwitch()
        }
    }

    suspend fun saveProfile(serverId: String, route: String, label: String, key: String): Boolean {
        val server = repository.state.value.byId(serverId) ?: return false
        if (route.isNotEmpty() && !isValidProfileRoute(route)) return false
        val url = profileUrl(server.baseUrl, route)
        if (repository.state.value.activeId == serverId && repository.state.value.activeRoute == route) {
            return switchLock.withLock {
                if (switchBlocked.value || !beginSwitch()) return@withLock false
                try {
                    connection.switchTo(url, key) {
                        repository.saveProfile(serverId, route, label, key)
                        true
                    }
                } finally { endSwitch() }
            }
        }
        if (!probe.probe(url, key).ok) return false
        repository.saveProfile(serverId, route, label, key)
        return true
    }

    suspend fun storedProfileKey(serverId: String, route: String): String? = repository.key(serverId, route)

    suspend fun setProfileVoice(id: String, route: String, modelId: String?): Boolean = switchLock.withLock {
        if (list.value.byId(id)?.profile(route) == null || switchBlocked.value || !beginSwitch()) return@withLock false
        try {
            repository.setProfileVoice(id, route, modelId)
            true
        } finally {
            endSwitch()
        }
    }

    suspend fun clearProfileHistory(id: String, route: String): Boolean = switchLock.withLock {
        val server = list.value.byId(id) ?: return@withLock false
        if (server.profile(route) == null || switchBlocked.value || !beginSwitch()) return@withLock false
        try {
            clearHistory(server, route, bound == (id to route))
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        } finally {
            endSwitch()
        }
    }

    suspend fun setConfirmVoiceProfileSwitch(confirm: Boolean) = repository.setConfirmVoiceProfileSwitch(confirm)

    suspend fun setAutoSwitch(on: Boolean) = repository.setAutoSwitch(on)

    suspend fun rename(id: String, name: String) = repository.rename(id, name)

    /**
     * Removes a server. When it was in use, the next server in the list that
     * is not known to be offline takes over; when none is left, the app
     * forgets the connection.
     */
    suspend fun remove(id: String) {
        val wasActive = repository.state.value.activeId == id
        if (wasActive) {
            val next = repository.state.value.servers.firstOrNull {
                it.id != id && _health.value[it.id]?.status != ServerStatus.offline
            }
            if (next != null) {
                if (!switchTo(next.id, next.lastProfileRoute)) return
            } else {
                if (switchBlocked.value || !beginSwitch()) return
                try { connection.forget() } finally { endSwitch() }
            }
        }
        repository.remove(id)
        _health.value = _health.value - id
    }

    /**
     * Saves the Connect form opened from Servers: adds the server, or updates
     * [id]. A change to the server in use reconnects to it. Returns an error
     * to show, or null when saved.
     */
    suspend fun save(id: String?, name: String, url: String, apiKey: String): String? {
        val parsed = parseServerUrl(url) ?: return ServerProbe.INVALID_ADDRESS
        val base = parsed.baseUrl
        val wasEmpty = repository.state.value.servers.isEmpty()
        val existing = repository.state.value.byUrl(base)
        if (existing != null && id != null && existing.id != id) return "A server with this address already exists."
        if (id != null && repository.state.value.activeId == id) {
            return switchLock.withLock {
                if (switchBlocked.value || !beginSwitch()) return@withLock "Finish the current turn before changing servers."
                try {
                    val ok = connection.switchTo(parsed.url, apiKey) {
                        val rootKey = if (parsed.route.isEmpty()) apiKey else existing?.let { repository.key(it.id) }.orEmpty()
                        val server = repository.save(id, name, base, rootKey)
                        if (parsed.route.isNotEmpty()) repository.saveProfile(server.id, parsed.route, parsed.route, apiKey)
                        val activate = prepareSwitch(server, parsed.route)
                        if (!activate()) return@switchTo false
                        repository.setActive(server.id, parsed.route)
                        bound = server.id to parsed.route
                        true
                    }
                    if (ok) null else "Could not connect to this server. Check its address and key."
                } finally { endSwitch() }
            }
        }
        if ((parsed.route.isNotEmpty() || (id != null && repository.state.value.activeId == id)) &&
            !probe.probe(parsed.url, apiKey).ok) {
            return "Could not connect to this server. Check its address and key."
        }
        val rootKey = if (parsed.route.isEmpty()) apiKey else existing?.let { repository.key(it.id) }.orEmpty()
        val profile = try { repository.save(id, name, base, rootKey) } catch (_: IllegalArgumentException) {
            return "A server with this address already exists."
        }
        if (parsed.route.isNotEmpty()) repository.saveProfile(profile.id, parsed.route, parsed.route, apiKey)
        val inUse = repository.state.value.activeId == profile.id
        if (inUse && (wasEmpty || id != null)) {
            scope.launch { switchTo(profile.id, parsed.route) }
        } else {
            scope.launch { check(profile.id) }
        }
        return null
    }

    /** The stored key of [id], to prefill the Connect form. */
    suspend fun storedKey(id: String): String? = repository.key(id)

    // ------------------------------------------------------------ discovery

    fun startDiscovery() = discovery.start()

    fun stopDiscovery() = discovery.stop()

    // ---------------------------------------------------------- auto-switch

    private suspend fun onTurnFailed(error: Throwable) {
        if (error !is HermesUnreachable && error !is HermesTimeout) return
        val list = repository.state.value
        val dropped = list.active ?: return
        setHealth(dropped.id, ServerHealth(ServerStatus.offline))
        if (!list.autoSwitch || autoSwitching) return
        autoSwitching = true
        try {
            val at = list.servers.indexOfFirst { it.id == dropped.id }
            val order = list.servers.drop(at + 1) + list.servers.take(at)
            for (candidate in order) {
                if (check(candidate.id).status != ServerStatus.online) continue
                // Still the same server in use, and the user has not switched meanwhile.
                if (repository.state.value.activeId != dropped.id) return
                if (switchTo(candidate.id, candidate.lastProfileRoute)) {
                    log("switched automatically")
                    showNotice("${dropped.name} stopped answering. Now using ${candidate.name}.")
                    return
                }
            }
            showNotice("${dropped.name} stopped answering, and no other server is online.")
        } finally {
            autoSwitching = false
        }
    }

    private fun showNotice(text: String) {
        noticeJob?.cancel()
        _notice.value = text
        noticeJob = scope.launch {
            delay(noticeDuration)
            _notice.value = null
        }
    }

    fun dismissNotice() {
        noticeJob?.cancel()
        _notice.value = null
    }

    companion object {
        val HEALTH_TIMEOUT: Duration = 4.seconds
        val NOTICE_DURATION: Duration = 5.seconds
        val RETRY_INTERVAL: Duration = 5.seconds
    }
}
