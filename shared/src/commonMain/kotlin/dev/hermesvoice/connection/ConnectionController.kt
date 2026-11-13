package dev.hermesvoice.connection

import dev.hermesvoice.hermes.HermesApiFactory
import dev.hermesvoice.hermes.HermesCapabilities
import dev.hermesvoice.hermes.HermesEndpoint
import dev.hermesvoice.hermes.HermesException
import dev.hermesvoice.hermes.HermesHttpError
import dev.hermesvoice.hermes.HermesTimeout
import dev.hermesvoice.hermes.HermesUnauthorized
import dev.hermesvoice.hermes.HermesUnreachable
import dev.hermesvoice.settings.ApiKeyStore
import dev.hermesvoice.settings.SettingsController
import kotlin.coroutines.cancellation.CancellationException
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
    private val apiFactory: HermesApiFactory,
) {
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
        generation++
        _activeEndpoint.value = null
        _activeCapabilities.value = null
        _state.value = ServerConnectionState(serverUrl = _state.value.serverUrl)
    }

    suspend fun connect(url: String, apiKey: String): Boolean {
        val mine = ++generation
        fun stale() = mine != generation

        val base = normalizeServerUrl(url)
        if (base == null) {
            _state.value = ServerConnectionState(
                status = ConnectionStatus.failed,
                serverUrl = _state.value.serverUrl,
                error = "That is not a valid server address. " +
                    "Use a form like http://192.168.1.10:8642.",
            )
            return false
        }
        val key = apiKey.trim()

        _state.value = ServerConnectionState(
            status = ConnectionStatus.checking,
            serverUrl = base,
        )

        val api = apiFactory(HermesEndpoint(baseUrl = base, apiKey = key.ifEmpty { null }))
        var reachable: Boolean? = null
        var authorized: Boolean? = null
        var caps: HermesCapabilities? = null
        var error: String? = null
        try {
            api.health()
            reachable = true
            api.checkAuth()
            authorized = true
            caps = api.capabilities()
        } catch (e: CancellationException) {
            throw e
        } catch (_: HermesUnauthorized) {
            authorized = false
            error = if (key.isEmpty()) {
                "This server requires an API key."
            } else {
                "The server rejected the API key."
            }
        } catch (_: HermesUnreachable) {
            reachable = false
            error = "Could not reach the server. Check the address and that this " +
                "phone is on the same network."
        } catch (_: HermesTimeout) {
            reachable = false
            error = "The server did not answer in time."
        } catch (e: HermesHttpError) {
            if (reachable == null) reachable = true
            error = "The server answered with an unexpected response " +
                "(HTTP ${e.statusCode})."
        } catch (_: HermesException) {
            if (reachable == null) reachable = true
            error = "The server answered with an unexpected response."
        } catch (_: Throwable) {
            error = "Something went wrong while checking the server."
        } finally {
            api.close()
        }

        if (stale()) return false

        if (caps != null) {
            settings.update { it.copy(serverUrl = base) }
            apiKeys.write(key.ifEmpty { null })
            if (stale()) return false
            _activeEndpoint.value = HermesEndpoint(baseUrl = base, apiKey = key.ifEmpty { null })
            _activeCapabilities.value = caps
            _state.value = ServerConnectionState(
                status = ConnectionStatus.connected,
                serverUrl = base,
                reachable = true,
                authorized = true,
                capabilities = caps,
            )
            return true
        }

        dropEndpointIfSameServer(base)
        _state.value = ServerConnectionState(
            status = ConnectionStatus.failed,
            serverUrl = base,
            reachable = reachable,
            authorized = authorized,
            error = error,
        )
        return false
    }

    /**
     * A failed test of the server we are already connected to means that
     * connection can no longer be trusted; a different server is left alone.
     */
    private fun dropEndpointIfSameServer(tested: String) {
        val active = _activeEndpoint.value ?: return
        if (active.baseUrl == tested) {
            _activeEndpoint.value = null
            _activeCapabilities.value = null
        }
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

private const val HOST_PUNCTUATION = "-._~%!$&'()*+,;="

/**
 * Turns what a user typed into a base URL (`scheme://host[:port]`), or null.
 *
 * Trims, assumes `http://` when no scheme was typed, drops any path
 * (`/v1`, trailing slashes), query and fragment, lowercases the scheme and
 * host, and omits the scheme's default port.
 */
internal fun normalizeServerUrl(input: String): String? {
    var s = input.trim()
    if (s.isEmpty() || s.any { it.isWhitespace() }) return null
    if (!s.contains("://")) s = "http://$s"
    val parsed = splitServerUrl(s) ?: return null
    val scheme = parsed.scheme.lowercase()
    if (scheme != "http" && scheme != "https") return null
    val ipv6 = s.substringAfter("://").substringAfterLast('@').startsWith("[")
    if (!ipv6 && !parsed.host.all { it.isLetterOrDigit() && it.code < 128 || it in HOST_PUNCTUATION }) return null
    val port = parsed.port
    if (port != null && (port <= 0 || port > 65535)) return null
    val host = parsed.host.lowercase().let { if (ipv6) "[$it]" else it }
    val defaultPort = if (scheme == "http") 80 else 443
    return if (port == null || port == defaultPort) "$scheme://$host" else "$scheme://$host:$port"
}
