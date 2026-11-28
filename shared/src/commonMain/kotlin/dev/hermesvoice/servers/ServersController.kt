package dev.hermesvoice.servers

import dev.hermesvoice.connection.ConnectionController
import dev.hermesvoice.connection.ConnectionStatus
import dev.hermesvoice.connection.ServerProbe
import dev.hermesvoice.hermes.HermesTimeout
import dev.hermesvoice.hermes.HermesUnreachable
import dev.hermesvoice.hermes.normalizeServerUrl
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
) {
    val list: StateFlow<ServerList> get() = repository.state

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
    private val watchers = mutableListOf<Job>()

    /** Starts following the connection and turn failures. Call once, after the list is loaded. */
    fun start() {
        watchers += scope.launch(start = CoroutineStart.UNDISPATCHED) {
            connection.activeEndpoint.collect { endpoint ->
                if (endpoint == null) return@collect
                // Connected from first-run Connect, a restore or a switch: keep the list in step.
                val id = repository.adopt(endpoint.baseUrl, endpoint.apiKey)
                val caps = connection.activeCapabilities.value
                if (caps != null) {
                    val mine = ServerCapabilities.from(caps)
                    repository.recordSeen(id, mine)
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
        return connection.connect(active.baseUrl, repository.key(active.id).orEmpty())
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
        val key = repository.key(id).orEmpty()
        val result = withTimeoutOrNull(healthTimeout) { probe.probe(profile.baseUrl, key) }
        val caps = result?.capabilities
        val next = when {
            result == null -> ServerHealth(ServerStatus.offline)
            caps != null -> ServerHealth(ServerStatus.online, ServerCapabilities.from(caps), result.pingMs)
            result.needsKey -> ServerHealth(ServerStatus.needsKey, pingMs = result.pingMs)
            else -> ServerHealth(ServerStatus.offline)
        }
        if (repository.state.value.byId(id) == null) return next
        setHealth(id, next)
        if (next.capabilities != null) repository.recordSeen(id, next.capabilities)
        if (next.status == ServerStatus.online) reconnect(id)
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
            state.serverUrl == server.baseUrl &&
            // An address that does not parse keeps the previous URL in the state.
            state.error != ServerProbe.INVALID_ADDRESS
    }

    /**
     * Connects again to [id] if it is still the server in use and the
     * connection to it is in the failed state. Runs on [scope], so leaving the screen
     * that asked for the check does not leave the connection half done.
     */
    private fun reconnect(id: String) {
        scope.launch {
            val active = repository.state.value.active?.takeIf { it.id == id } ?: return@launch
            val key = repository.key(id).orEmpty()
            // Read after the key: a switch or another reconnect may have started meanwhile.
            if (repository.state.value.activeId != id) return@launch
            if (!connectionFailed(active)) return@launch
            log("server in use answers again, reconnecting")
            connection.connect(active.baseUrl, key)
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
        return switchTo(id)
    }

    private suspend fun switchTo(id: String): Boolean {
        val profile = repository.state.value.byId(id) ?: return false
        repository.setActive(id)
        log("switching server")
        val ok = connection.switchTo(profile.baseUrl, repository.key(id).orEmpty())
        if (!ok) check(id)
        return ok
    }

    suspend fun setAutoSwitch(on: Boolean) = repository.setAutoSwitch(on)

    suspend fun rename(id: String, name: String) = repository.rename(id, name)

    /**
     * Removes a server. When it was in use, the next server in the list that
     * is not known to be offline takes over; when none is left, the app
     * forgets the connection.
     */
    suspend fun remove(id: String) {
        val wasActive = repository.state.value.activeId == id
        repository.remove(id)
        _health.value = _health.value - id
        if (!wasActive) return
        val next = repository.state.value.servers.firstOrNull { _health.value[it.id]?.status != ServerStatus.offline }
        if (next != null) switchTo(next.id) else connection.forget()
    }

    /**
     * Saves the Connect form opened from Servers: adds the server, or updates
     * [id]. A change to the server in use reconnects to it. Returns an error
     * to show, or null when saved.
     */
    suspend fun save(id: String?, name: String, url: String, apiKey: String): String? {
        val base = normalizeServerUrl(url) ?: return ServerProbe.INVALID_ADDRESS
        val wasEmpty = repository.state.value.servers.isEmpty()
        val profile = repository.save(id, name, base, apiKey)
        val inUse = repository.state.value.activeId == profile.id
        if (inUse && (wasEmpty || id != null)) {
            scope.launch { connection.switchTo(profile.baseUrl, apiKey.trim()) }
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
                if (switchTo(candidate.id)) {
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
