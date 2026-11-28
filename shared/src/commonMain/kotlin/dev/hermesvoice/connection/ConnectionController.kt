package dev.hermesvoice.connection

import kotlinx.coroutines.CancellationException

import dev.hermesvoice.hermes.HermesApiFactory
import dev.hermesvoice.hermes.HermesCapabilities
import dev.hermesvoice.hermes.HermesEndpoint
import dev.hermesvoice.hermes.normalizeServerUrl
import dev.hermesvoice.settings.ApiKeyStore
import dev.hermesvoice.settings.SettingsController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ConnectionStatus { disconnected, checking, connected, failed }

/** Immutable snapshot of the last server check. */
data class ServerConnectionState(
    val status: ConnectionStatus = ConnectionStatus.disconnected,
    /** Normalised URL last tested/connected. */
    val serverUrl: String? = null,
    /** Null = not checked yet. */
    val reachable: Boolean? = null,
    /** Null = not checked / not reached. */
    val authorized: Boolean? = null,
    val capabilities: HermesCapabilities? = null,
    /** Short human-readable reason when [status] is failed. */
    val error: String? = null,
) {
    /**
     * Host (and non-default port) for chips, e.g. `192.168.20.166:8642`.
     * Empty when no URL is known.
     */
    val hostLabel: String
        get() {
            val url = serverUrl ?: return ""
            val parsed = splitServerUrl(url) ?: return url
            return if (parsed.port != null) "${parsed.host}:${parsed.port}" else parsed.host
        }
}

/**
 * Probes a Hermes server and holds the result of the last connection attempt.
 *
 * It also owns the app-wide "active" connection: [activeEndpoint] and
 * [activeCapabilities] are set only after a successful probe and cleared on
 * [disconnect] or when the same server later fails a test.
 */
class ConnectionController(
    private val settings: SettingsController,
    private val apiKeys: ApiKeyStore,
    /** The connection test, shared with the health checks on the Servers screen. */
    private val probe: ServerProbe,
) {
    constructor(settings: SettingsController, apiKeys: ApiKeyStore, apiFactory: HermesApiFactory) :
        this(settings, apiKeys, ServerProbe(apiFactory))

    private fun log(message: String) = println("HermesConnection: $message")
    private var generation = 0

    private val _state = MutableStateFlow(ServerConnectionState(serverUrl = settings.state.value.serverUrl))
    val state: StateFlow<ServerConnectionState> = _state.asStateFlow()

    private val _activeEndpoint = MutableStateFlow<HermesEndpoint?>(null)

    /** The endpoint the app is currently connected to, or null. */
    val activeEndpoint: StateFlow<HermesEndpoint?> = _activeEndpoint.asStateFlow()

    private val _activeCapabilities = MutableStateFlow<HermesCapabilities?>(null)

    /** Capabilities probed from the active endpoint, or null. */
    val activeCapabilities: StateFlow<HermesCapabilities?> = _activeCapabilities.asStateFlow()

    /** Reads the stored key (to prefill the Connect form). */
    suspend fun storedApiKey(): String? = apiKeys.read()

    suspend fun restore(): Boolean {
        val url = settings.state.value.serverUrl
        if (url.isNullOrEmpty()) return false
        val key = storedApiKey()
        return connect(url = url, apiKey = key ?: "")
    }

    fun disconnect() {
        log("connection explicitly disconnected")
        generation++
        _activeEndpoint.value = null
        _activeCapabilities.value = null
        _state.value = ServerConnectionState(serverUrl = _state.value.serverUrl)
    }

    /**
     * Probes the target before replacing the current connection.
     */
    suspend fun switchTo(url: String, apiKey: String, beforeActivate: suspend () -> Boolean = { true }): Boolean {
        return connectInternal(url, apiKey, beforeActivate, preserveStateOnFailure = true)
    }

    /** Disconnects and forgets the saved server and key (the last server was removed). */
    suspend fun forget() {
        disconnect()
        settings.update { it.copy(serverUrl = null) }
        apiKeys.write(null)
        _state.value = ServerConnectionState()
    }

    suspend fun connect(url: String, apiKey: String, beforeActivate: suspend () -> Boolean = { true }): Boolean =
        connectInternal(url, apiKey, beforeActivate, preserveStateOnFailure = false)

    private suspend fun connectInternal(url: String, apiKey: String, beforeActivate: suspend () -> Boolean, preserveStateOnFailure: Boolean): Boolean {
        val previous = _state.value
        val mine = ++generation
        fun stale() = mine != generation

        val base = normalizeServerUrl(url)
        if (base == null) {
            log("connection rejected invalid server address")
            _state.value = ServerConnectionState(
                status = ConnectionStatus.failed,
                serverUrl = _state.value.serverUrl,
                error = ServerProbe.INVALID_ADDRESS,
            )
            if (preserveStateOnFailure) _state.value = previous
            return false
        }
        val key = apiKey.trim()

        _state.value = ServerConnectionState(
            status = ConnectionStatus.checking,
            serverUrl = base,
        )

        log("connection check started")
        val result = probe.probe(base, key)

        if (stale()) return false

        val caps = result.capabilities
        if (caps != null) {
            log("connection check succeeded")
            try {
                if (!base.substringAfter("://").contains("/p/")) apiKeys.write(key.ifEmpty { null })
                settings.update { it.copy(serverUrl = base) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.value = if (preserveStateOnFailure) previous else ServerConnectionState(
                    status = ConnectionStatus.failed,
                    serverUrl = _activeEndpoint.value?.baseUrl,
                    error = "Could not save the connection. Please try again.",
                )
                return false
            }
            if (stale()) return false
            if (!beforeActivate()) {
                if (!stale() && preserveStateOnFailure) _state.value = previous
                return false
            }
            if (stale()) return false
            _activeEndpoint.value = HermesEndpoint(baseUrl = base, apiKey = key.ifEmpty { null })
            _activeCapabilities.value = caps
            _state.value = result.toState()
            return true
        }

        _state.value = if (preserveStateOnFailure) previous else result.toState()
        return false
    }


}

private class ServerAddress(val scheme: String, val host: String, val port: Int?)

/** Splits `scheme://[user@]host[:port][/...]`; null when it does not look like that. */
private fun splitServerUrl(url: String): ServerAddress? {
    val sep = url.indexOf("://")
    if (sep <= 0) return null
    val scheme = url.substring(0, sep)
    val rest = url.substring(sep + 3)
    val authority = rest.takeWhile { it != '/' && it != '?' && it != '#' }
    val hostPort = authority.substringAfterLast('@')
    val host: String
    val portText: String?
    if (hostPort.startsWith("[")) {
        val end = hostPort.indexOf(']')
        if (end < 0) return null
        host = hostPort.substring(1, end)
        val after = hostPort.substring(end + 1)
        portText = when {
            after.isEmpty() -> null
            after.startsWith(":") -> after.substring(1)
            else -> return null
        }
    } else {
        val colon = hostPort.lastIndexOf(':')
        if (colon >= 0) {
            host = hostPort.substring(0, colon)
            portText = hostPort.substring(colon + 1)
        } else {
            host = hostPort
            portText = null
        }
    }
    if (host.isEmpty()) return null
    val port = if (portText.isNullOrEmpty()) {
        null
    } else {
        if (!portText.all { it in '0'..'9' } || portText.length > 6) return null
        portText.toInt()
    }
    return ServerAddress(scheme, host, port)
}
