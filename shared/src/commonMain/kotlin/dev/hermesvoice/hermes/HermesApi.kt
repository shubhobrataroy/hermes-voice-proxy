package dev.hermesvoice.hermes

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.Flow

/**
 * Client for one Hermes Agent API server.
 *
 * All methods throw a [HermesException] subtype on failure; nothing else
 * should leak out (no raw socket or HTTP client exceptions).
 */
interface HermesApi {
    val endpoint: HermesEndpoint

    /**
     * `GET /health` (no auth). Returns when the server says it is ok.
     * Throws [HermesUnreachable] / [HermesHttpError].
     */
    suspend fun health()

    /** `GET /v1/capabilities`. */
    suspend fun capabilities(): HermesCapabilities

    /**
     * Verifies the API key with an authenticated cheap call (`GET /v1/models`).
     * Throws [HermesUnauthorized] when the key is rejected.
     */
    suspend fun checkAuth()

    /**
     * Streams one chat turn via `POST /v1/chat/completions` with `stream: true`.
     *
     * * [messages] is the conversation so far, ending with the new user turn.
     * * [sessionId] is the `X-Hermes-Session-Id` from an earlier turn, if any.
     * * [metadata] is sent as the body's `metadata` object (flat strings); the
     *   app uses it for the gateway context (see `GatewayContext`).
     *
     * Event order: exactly one [ChatStreamOpened], then any number of
     * [ChatTextDelta] / [ChatToolProgress] / [ChatKeepAlive], then exactly one
     * [ChatStreamDone]. Failures are thrown from the flow ([HermesException]).
     *
     * The server may be silent (apart from keepalives) for minutes. The stream
     * must only time out when *nothing at all* arrives for [idleTimeout].
     *
     * Cancelling the collector aborts the HTTP request.
     */
    fun streamChat(
        messages: List<ChatTurnMessage>,
        sessionId: String? = null,
        idleTimeout: Duration = 120.seconds,
        metadata: Map<String, String> = emptyMap(),
    ): Flow<ChatStreamEvent>

    /** Releases the underlying HTTP client. */
    fun close()
}

/** Builds a [HermesApi] for an endpoint. Overridable in tests. */
typealias HermesApiFactory = (HermesEndpoint) -> HermesApi
