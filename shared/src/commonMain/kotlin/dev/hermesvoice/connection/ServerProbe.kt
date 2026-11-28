package dev.hermesvoice.connection

import dev.hermesvoice.hermes.HermesApiFactory
import dev.hermesvoice.hermes.HermesCapabilities
import dev.hermesvoice.hermes.HermesEndpoint
import dev.hermesvoice.hermes.HermesException
import dev.hermesvoice.hermes.HermesHttpError
import dev.hermesvoice.hermes.HermesTimeout
import dev.hermesvoice.hermes.HermesUnauthorized
import dev.hermesvoice.hermes.HermesUnreachable
import dev.hermesvoice.hermes.normalizeServerUrl
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What one probe of a server found. */
data class ProbeResult(
    /** Normalised URL that was probed; null when the address was not valid. */
    val serverUrl: String?,
    val reachable: Boolean? = null,
    /** False when the server answered 401/403: it needs a (different) key. */
    val authorized: Boolean? = null,
    /** Set only when every step passed. */
    val capabilities: HermesCapabilities? = null,
    /** Short human-readable reason when the probe did not pass. */
    val error: String? = null,
    /** How long `GET /health` took, when it answered. */
    val pingMs: Long? = null,
) {
    val ok: Boolean get() = capabilities != null
    val needsKey: Boolean get() = authorized == false

    /** The same result in the shape the Connect screen draws. */
    fun toState(): ServerConnectionState = ServerConnectionState(
        status = if (ok) ConnectionStatus.connected else ConnectionStatus.failed,
        serverUrl = serverUrl,
        reachable = reachable,
        authorized = authorized,
        capabilities = capabilities,
        error = error,
    )
}

/**
 * The connection test: `GET /health`, an authenticated `GET /v1/models`, then
 * `GET /v1/capabilities`. Used by Connect (through [ConnectionController] and
 * [ServerTester]) and by the health checks on the Servers screen, so both
 * describe a server the same way.
 */
class ServerProbe(
    private val apiFactory: HermesApiFactory,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val log: (String) -> Unit = { println("HermesConnection: $it") },
) {
    suspend fun probe(url: String, apiKey: String): ProbeResult {
        val base = normalizeServerUrl(url)
            ?: return ProbeResult(serverUrl = null, error = INVALID_ADDRESS)
        val key = apiKey.trim()

        val api = apiFactory(HermesEndpoint(baseUrl = base, apiKey = key.ifEmpty { null }))
        var reachable: Boolean? = null
        var authorized: Boolean? = null
        var caps: HermesCapabilities? = null
        var error: String? = null
        var pingMs: Long? = null
        var stage = "health"
        try {
            val started = timeSource.markNow()
            api.health()
            pingMs = started.elapsedNow().inWholeMilliseconds
            reachable = true
            stage = "authentication"
            api.checkAuth()
            authorized = true
            stage = "capabilities"
            caps = api.capabilities()
        } catch (e: CancellationException) {
            log("probe cancelled stage=$stage")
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
        if (caps == null) log("probe failed stage=$stage reachable=$reachable authorized=$authorized")
        return ProbeResult(
            serverUrl = base,
            reachable = reachable,
            authorized = authorized,
            capabilities = caps,
            error = error,
            pingMs = pingMs,
        )
    }

    companion object {
        const val INVALID_ADDRESS = "That is not a valid server address. " +
            "Use a form like http://192.168.1.10:8642."
    }
}

/**
 * Tests a server without connecting to it: the Connect screen opened from
 * Servers uses this, so trying an address never changes the server in use.
 */
class ServerTester(private val probe: ServerProbe) {
    private val _state = MutableStateFlow(ServerConnectionState())
    val state: StateFlow<ServerConnectionState> = _state.asStateFlow()
    private var generation = 0

    suspend fun test(url: String, apiKey: String) {
        val mine = ++generation
        _state.value = ServerConnectionState(status = ConnectionStatus.checking, serverUrl = normalizeServerUrl(url))
        val result = probe.probe(url, apiKey)
        if (mine == generation) _state.value = result.toState()
    }

    /** Forgets the last result (a new form was opened). */
    fun reset() {
        generation++
        _state.value = ServerConnectionState()
    }
}

/** Host and non-default port of [url] for labels, e.g. `192.168.20.166:8642`; [url] itself when it does not parse. */
fun hostLabelOf(url: String): String = ServerConnectionState(serverUrl = url).hostLabel
