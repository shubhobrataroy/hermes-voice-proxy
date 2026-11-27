package dev.hermesvoice.testing

import dev.hermesvoice.chat.ConversationState
import dev.hermesvoice.chat.ConversationStore
import dev.hermesvoice.hermes.ChatKeepAlive
import dev.hermesvoice.hermes.ChatReasoningDelta
import dev.hermesvoice.hermes.ChatStatus
import dev.hermesvoice.hermes.ChatStreamDone
import dev.hermesvoice.hermes.ChatStreamEvent
import dev.hermesvoice.hermes.ChatStreamOpened
import dev.hermesvoice.hermes.ChatTextDelta
import dev.hermesvoice.hermes.ChatToolProgress
import dev.hermesvoice.hermes.ChatTurnMessage
import dev.hermesvoice.hermes.HermesApi
import dev.hermesvoice.hermes.HermesCapabilities
import dev.hermesvoice.hermes.HermesEndpoint
import dev.hermesvoice.hermes.HermesException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

/**
 * One call to [FakeHermesApi.streamChat]; the test drives it with [open],
 * [delta], [tool], [done], [fail] and so on. Events are buffered until the
 * controller collects them.
 */
class FakeTurn(
    val messages: List<ChatTurnMessage>,
    val sessionId: String?,
    val metadata: Map<String, String> = emptyMap(),
) {
    private val channel = Channel<ChatStreamEvent>(Channel.UNLIMITED)

    /** True once the collector of [events] was cancelled (the request was aborted). */
    var cancelled: Boolean = false
        private set

    /** The scripted stream handed to the code under test. Collect it at most once. */
    val events: Flow<ChatStreamEvent> = flow {
        try {
            for (event in channel) emit(event)
        } catch (e: CancellationException) {
            cancelled = true
            throw e
        }
    }

    /** Sends any event, e.g. a late one after the turn was cancelled. */
    fun emit(event: ChatStreamEvent) {
        channel.trySend(event)
    }

    fun open(session: String? = null) = emit(ChatStreamOpened(sessionId = session))

    fun delta(text: String) = emit(ChatTextDelta(text))

    fun tool(name: String, status: String? = null, preview: String? = null) =
        emit(ChatToolProgress(toolName = name, status = status, preview = preview))

    fun reasoning(text: String) = emit(ChatReasoningDelta(text))

    fun status(text: String, kind: String = "status") = emit(ChatStatus(kind = kind, text = text))

    fun keepAlive() = emit(ChatKeepAlive)

    /** Sends the final event and ends the stream normally. */
    fun done() {
        emit(ChatStreamDone())
        channel.close()
    }

    /** Ends the stream with [e] thrown to the collector. */
    fun fail(e: HermesException) {
        channel.close(e)
    }
}

/** Capabilities of a server that streams chat but has no Hermes-side voice. */
val streamingCaps = HermesCapabilities(
    audioApi = false,
    realtimeVoice = false,
    chatStreaming = true,
    runStop = false,
    runSteer = false,
)

/** Capabilities of a server that streams chat and has a Hermes-side voice. */
val nativeVoiceCaps = HermesCapabilities(
    audioApi = true,
    realtimeVoice = false,
    chatStreaming = true,
    runStop = false,
    runSteer = false,
)

/**
 * Scriptable [HermesApi]. Chat turns are recorded in [turns] and driven by the
 * test through [FakeTurn]. Make the probe calls fail with [healthError],
 * [authError] or [capsError]; hold [health] back with [gate]. [closed] turns
 * true after [close].
 */
class FakeHermesApi(
    override val endpoint: HermesEndpoint = HermesEndpoint(baseUrl = "http://localhost:8642"),
    val caps: HermesCapabilities = streamingCaps,
    val healthError: HermesException? = null,
    val authError: HermesException? = null,
    val capsError: HermesException? = null,
    val gate: CompletableDeferred<Unit>? = null,
) : HermesApi {
    val turns: MutableList<FakeTurn> = mutableListOf()

    val last: FakeTurn get() = turns.last()

    var closed: Boolean = false
        private set

    override suspend fun health() {
        gate?.await()
        healthError?.let { throw it }
    }

    override suspend fun capabilities(): HermesCapabilities {
        capsError?.let { throw it }
        return caps
    }

    override suspend fun checkAuth() {
        authError?.let { throw it }
    }

    override fun streamChat(
        messages: List<ChatTurnMessage>,
        sessionId: String?,
        idleTimeout: Duration,
        metadata: Map<String, String>,
    ): Flow<ChatStreamEvent> {
        val turn = FakeTurn(messages.toList(), sessionId, metadata)
        turns.add(turn)
        return turn.events
    }

    override fun close() {
        closed = true
    }
}

/** [ConversationStore] that keeps the last saved state in [saved] and counts saves. */
class InMemoryConversationStore(var saved: ConversationState? = null) : ConversationStore {
    var saves: Int = 0
        private set

    override suspend fun load(): ConversationState? = saved

    override suspend fun save(state: ConversationState) {
        saved = state
        saves++
    }
}

/** [Clock] that returns [current] and moves only when a test changes it. */
class FakeClock(var current: Instant = Instant.parse("2026-01-01T00:00:00Z")) : Clock {
    override fun now(): Instant = current
}

/**
 * What a test saw on a reply flow: the text pieces (and `error:<Type>` entries)
 * in order, whether it completed, and the error that ended it.
 */
class StreamRecorder {
    val events: MutableList<String> = mutableListOf()
    var closed: Boolean = false
        internal set
    var error: Throwable? = null
        internal set
}

/** Collects [flow] in this scope (start it with `runCurrent()`), recording into a [StreamRecorder]. */
fun CoroutineScope.record(flow: Flow<String>): StreamRecorder {
    val recorder = StreamRecorder()
    launch {
        try {
            flow.collect { recorder.events.add(it) }
            recorder.closed = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            recorder.error = e
            recorder.events.add("error:${e::class.simpleName}")
            recorder.closed = true
        }
    }
    return recorder
}
