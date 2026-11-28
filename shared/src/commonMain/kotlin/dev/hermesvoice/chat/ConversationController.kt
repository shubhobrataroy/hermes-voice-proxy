package dev.hermesvoice.chat

import dev.hermesvoice.chat.a2ui.ReplyDecoder
import dev.hermesvoice.gateway.GatewayContext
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
import dev.hermesvoice.hermes.HermesException
import dev.hermesvoice.hermes.HermesProtocolError
import dev.hermesvoice.hermes.HermesHttpError
import dev.hermesvoice.hermes.HermesTimeout
import dev.hermesvoice.hermes.HermesUnauthorized
import dev.hermesvoice.hermes.HermesUnreachable
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The single local conversation: runs chat turns against Hermes, keeps the
 * transcript in memory and persists it.
 *
 * [scope] must run on a single thread (the main dispatcher in the app): the
 * turn bookkeeping assumes callbacks never interleave.
 *
 * @param initial the conversation loaded before start-up; its `busy` flag is cleared.
 * @param api returns the API client for the active endpoint, or null while not connected.
 * @param newId builds a message id from a prefix (`u`, `a`, `t`); defaults to prefix + time + sequence.
 * @param gatewayContext describes what the app does for a turn whose user message came in the
 *   given way; it is sent to Hermes as a system note and as request metadata. Null sends neither.
 */
class ConversationController(
    initial: ConversationState,
    private val api: () -> HermesApi?,
    private var store: ConversationStore,
    private val scope: CoroutineScope,
    private val clock: Clock = Clock.System,
    newId: ((String) -> String)? = null,
    private val gatewayContext: (MessageOrigin) -> GatewayContext? = { null },
) : ConversationActions {
    private val _state = MutableStateFlow(initial.copy(busy = false))
    val state: StateFlow<ConversationState> = _state.asStateFlow()

    private val _activity = MutableSharedFlow<AgentActivity>(
        extraBufferCapacity = 1024,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )
    override val activity: SharedFlow<AgentActivity> = _activity.asSharedFlow()

    private val _failures = MutableSharedFlow<Throwable>(
        extraBufferCapacity = 16,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )

    /** The error that ended each failed turn, after the turn is marked failed. */
    val failures: SharedFlow<Throwable> = _failures.asSharedFlow()

    private var job: Job? = null
    private var out: Channel<String>? = null
    private var decoder: ReplyDecoder? = null
    private var turnEndpoint: String? = null

    /** Id of the pending assistant message; non-null exactly while a turn runs. */
    private var assistantId: String? = null

    /** Bumped whenever a turn starts or is aborted; stale callbacks compare it. */
    private var turn = 0
    private var idSeq = 0

    /** Tool names whose row for the current invocation was already inserted. */
    private val openTools = mutableSetOf<String>()

    private val saveLock = Mutex()

    /** Blocks new sends while a profile switch is staged. */
    var switching: Boolean = false
        private set

    fun beginSwitch(): Boolean {
        if (switching || _state.value.busy) return false
        switching = true
        return true
    }

    fun endSwitch() { switching = false }

    suspend fun loadForSwitch(store: ConversationStore): ConversationState =
        saveLock.withLock { store.load() ?: ConversationState() }

    /** Install an already-loaded conversation while sends are gated. */
    fun activate(store: ConversationStore, initial: ConversationState) {
        check(switching && !_state.value.busy)
        turn++
        this.store = store
        _state.value = initial.copy(busy = false)
    }

    private val newId: (String) -> String = newId ?: { prefix ->
        val now = clock.now()
        val micros = now.epochSeconds * 1_000_000L + now.nanosecondsOfSecond / 1000
        var id: String
        do {
            id = "$prefix${micros}_${idSeq++}"
        } while (_state.value.messages.any { it.id == id })
        id
    }

    // ---------------------------------------------------------------- commands

    override fun send(text: String, origin: MessageOrigin): Flow<String> {
        return startTurn(text, origin, null)
    }

    private fun startTurn(
        text: String,
        origin: MessageOrigin,
        actionContent: String?,
        selectedClient: HermesApi? = null,
    ): Flow<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || switching) return emptyFlow()

        abortNow()

        val now = clock.now()
        val user = ChatMessage(
            id = newId("u"),
            role = MessageRole.user,
            text = trimmed,
            createdAt = now,
            origin = origin,
            actionContent = actionContent,
        )
        val assistant = ChatMessage(
            id = newId("a"),
            role = MessageRole.assistant,
            text = "",
            createdAt = now,
            status = MessageStatus.pending,
        )
        _state.value = _state.value.copy(messages = _state.value.messages + user + assistant, busy = true)
        assistantId = assistant.id
        openTools.clear()
        val channel = Channel<String>(Channel.UNLIMITED)
        out = channel
        val thisTurn = ++turn
        if (actionContent == null) persist()

        val client = selectedClient ?: api()
        turnEndpoint = client?.endpoint?.baseUrl
        if (client == null) {
            fail(thisTurn, NOT_CONNECTED_MESSAGE, IllegalStateException(NOT_CONNECTED_MESSAGE))
        } else {
            val snapshot = _state.value
            val started = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                if (actionContent != null) {
                    try {
                        saveLock.withLock { store.save(snapshot) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        fail(thisTurn, ACTION_SAVE_FAILED_MESSAGE, e)
                        return@launch
                    }
                    // Saving can suspend while another command cancels or supersedes this turn.
                    if (thisTurn != turn || assistantId == null) return@launch
                }
                runTurn(client, thisTurn)
            }
            if (thisTurn == turn && assistantId != null) job = started
        }
        return channel.receiveAsFlow()
    }

    override suspend fun cancel() {
        if (assistantId == null) return
        val running = abortNow()
        persist()
        running?.join()
    }

    override suspend fun newConversation() {
        if (switching) return
        val running = abortNow()
        _state.value = ConversationState()
        save()
        running?.join()
    }

    /** Called with sends reserved. No destination means the currently bound conversation. */
    internal suspend fun clearProfileHistory(destination: ConversationStore?) {
        check(switching && !_state.value.busy)
        val empty = ConversationState()
        saveLock.withLock { (destination ?: store).save(empty) }
        if (destination == null) activate(store, empty)
    }

    /**
     * Re-sends the last user message when its reply failed or was cancelled.
     * Returns the new reply flow, or an empty flow when nothing applies.
     */
    fun retryLast(): Flow<String> {
        if (switching) return emptyFlow()
        val messages = _state.value.messages
        if (_state.value.busy || messages.isEmpty()) return emptyFlow()
        val last = messages.last()
        if (last.role != MessageRole.assistant ||
            (last.status != MessageStatus.failed && last.status != MessageStatus.cancelled)
        ) {
            return emptyFlow()
        }
        val userIndex = messages.indexOfLast { it.role == MessageRole.user }
        if (userIndex < 0) return emptyFlow()
        val user = messages[userIndex]
        if (user.actionContent != null) return emptyFlow()
        _state.value = _state.value.copy(messages = messages.subList(0, userIndex).toList())
        return send(user.text, user.origin)
    }

    /** Stops any running turn without saving. Call when the owner goes away. */
    fun dispose() {
        turn++
        assistantId = null
        job?.cancel()
        job = null
        out?.close()
        out = null
    }

    // ------------------------------------------------------------------- turn

    private suspend fun runTurn(client: HermesApi, thisTurn: Int) {
        var retried = false
        while (true) {
            val id = assistantId ?: return
            val messages = _state.value.messages
            val index = messages.indexOfFirst { it.id == id }
            val before = if (index < 0) messages else messages.subList(0, index)
            val context = describeTurn(before.lastOrNull { it.role == MessageRole.user }?.origin)
            val history = listOfNotNull(context?.let { ChatTurnMessage(role = "system", content = it.systemNote()) }) +
                history(before)
            val sentSession = _state.value.sessionId
            openTools.clear()
            decoder = ReplyDecoder()
            val actionTurn = before.lastOrNull { it.role == MessageRole.user }?.actionContent != null
            try {
                client.streamChat(
                    messages = history,
                    sessionId = sentSession,
                    metadata = context?.metadata() ?: emptyMap(),
                ).collect { onEvent(thisTurn, it) }
                complete(thisTurn)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (thisTurn != turn) return
                val sessionGone = e is HermesHttpError &&
                    (e.statusCode == 404 || e.statusCode == 410) &&
                    sentSession != null &&
                    !retried &&
                    (assistant()?.text?.isEmpty() ?: true)
                if (sessionGone && !actionTurn) {
                    _state.value = _state.value.copy(sessionId = null)
                    retried = true
                } else {
                    fail(thisTurn, if (actionTurn) {
                        if (sessionGone) ACTION_SESSION_EXPIRED_MESSAGE else ACTION_FAILED_MESSAGE
                    } else describe(e), e)
                    return
                }
            }
        }
    }

    private fun onEvent(thisTurn: Int, event: ChatStreamEvent) {
        if (thisTurn != turn) return
        when (event) {
            is ChatStreamOpened -> {
                val sid = event.sessionId
                if (!sid.isNullOrEmpty()) _state.value = _state.value.copy(sessionId = sid)
            }
            is ChatTextDelta -> {
                if (event.text.isEmpty()) return
                emitProse(decoder?.push(event.text).orEmpty())
            }
            is ChatToolProgress -> {
                onTool(event.toolName, event.status)
                if (event.toolName.isNotEmpty() && !event.toolName.startsWith("_")) {
                    val finished = FINISHED_STATUSES.contains((event.status ?: "").lowercase())
                    _activity.tryEmit(
                        if (finished) {
                            AgentToolFinished(tool = event.toolName)
                        } else {
                            AgentToolStarted(tool = event.toolName, label = event.preview)
                        },
                    )
                }
            }
            is ChatReasoningDelta -> _activity.tryEmit(AgentReasoning(event.text))
            is ChatStatus -> _activity.tryEmit(AgentStatusNote(event.text))
            ChatKeepAlive -> Unit
            is ChatStreamDone -> when (event.finishReason?.lowercase()) {
                "cancelled" -> {
                    updateAssistant { it.copy(status = MessageStatus.cancelled) }
                    endTurn()?.close()
                    persist()
                }
                "error" -> fail(thisTurn, "Hermes could not complete the reply.", HermesProtocolError("Hermes could not complete the reply."))
                else -> complete(thisTurn)
            }
        }
    }

    private fun onTool(name: String, status: String?) {
        if (name.isEmpty() || name.startsWith("_")) return
        val finished = status != null && FINISHED_STATUSES.contains(status.lowercase())
        if (openTools.contains(name)) {
            if (finished) openTools.remove(name)
            return
        }
        if (!finished) openTools.add(name)
        val id = assistantId ?: return
        val row = ChatMessage(
            id = newId("t"),
            role = MessageRole.tool,
            text = "",
            createdAt = clock.now(),
            toolName = name,
        )
        val messages = _state.value.messages.toMutableList()
        val at = messages.indexOfFirst { it.id == id }
        messages.add(if (at < 0) messages.size else at, row)
        _state.value = _state.value.copy(messages = messages)
    }

    private fun complete(thisTurn: Int) {
        if (thisTurn != turn || assistantId == null) return
        emitProse(decoder?.finish().orEmpty())
        val surface = decoder?.surface
        if (surface != null) {
            if (assistant()?.text?.trim().isNullOrEmpty()) emitProse(surface.summary)
            updateAssistant { it.copy(surface = surface, surfaceSessionId = _state.value.sessionId, surfaceEndpoint = turnEndpoint) }
        }
        val empty = assistant()?.text?.trim()?.isEmpty() ?: true
        if (empty) {
            val isAction = _state.value.messages.lastOrNull { it.role == MessageRole.user }?.actionContent != null
            updateAssistant { it.copy(status = MessageStatus.failed, error = if (isAction) ACTION_FAILED_MESSAGE else EMPTY_REPLY_MESSAGE) }
        } else {
            updateAssistant { it.copy(status = MessageStatus.complete) }
        }
        endTurn()?.close()
        persist()
    }

    private fun fail(thisTurn: Int, message: String, error: Throwable) {
        if (thisTurn != turn || assistantId == null) return
        updateAssistant { it.copy(status = MessageStatus.failed, error = message) }
        endTurn()?.close(error)
        persist()
        _failures.tryEmit(error)
    }

    /**
     * Marks the turn as over (no longer in flight) and hands back the output
     * channel for the caller to finish.
     */
    private fun endTurn(): Channel<String>? {
        assistantId = null
        decoder = null
        turnEndpoint = null
        job = null
        val channel = out
        out = null
        _state.value = _state.value.copy(busy = false)
        return channel
    }

    /**
     * Stops the running turn (if any): cancels the HTTP request, marks the
     * assistant message cancelled and closes the output flow cleanly. Returns
     * the cancelled job so callers can wait for the request to unwind.
     */
    private fun abortNow(): Job? {
        if (assistantId == null) return null
        turn++
        updateAssistant { if (it.status == MessageStatus.pending) it.copy(status = MessageStatus.cancelled) else it }
        val running = job
        endTurn()?.close()
        running?.cancel()
        return running
    }

    // ---------------------------------------------------------------- helpers

    private fun emitProse(text: String) {
        if (text.isEmpty()) return
        updateAssistant { it.copy(text = it.text + text) }
        out?.trySend(text)
    }

    fun selectReplyChoice(messageId: String, componentId: String) {
        val state = _state.value
        if (state.busy) return
        val message = state.messages.lastOrNull() ?: return
        if (message.id != messageId || message.role != MessageRole.assistant ||
            message.status != MessageStatus.complete || message.choicesConsumed ||
            state.sessionId == null || state.sessionId != message.surfaceSessionId
        ) return
        val client = api() ?: return
        if (client.endpoint.baseUrl != message.surfaceEndpoint) return
        val surface = message.surface ?: return
        val text = surface.choiceLabel(componentId) ?: return
        val action = surface.action(componentId, clock.now().toString()) ?: return
        _state.value = state.copy(messages = state.messages.map {
            if (it.id == messageId) it.copy(choicesConsumed = true) else it
        })
        startTurn(text, MessageOrigin.choice, action, client)
    }

    private fun assistant(): ChatMessage? {
        val id = assistantId ?: return null
        return _state.value.messages.firstOrNull { it.id == id }
    }

    private fun updateAssistant(change: (ChatMessage) -> ChatMessage) {
        val id = assistantId ?: return
        _state.value = _state.value.copy(
            messages = _state.value.messages.map { if (it.id == id) change(it) else it },
        )
    }

    private fun history(messages: List<ChatMessage>): List<ChatTurnMessage> {
        val reversed = mutableListOf<ChatTurnMessage>()
        var nextNonTool: ChatMessage? = null
        for (m in messages.asReversed()) {
            when {
                m.role == MessageRole.user -> {
                    // A failed or cancelled action may have reached the server. Retain
                    // its visible selection without sending that event a second time.
                    val reply = nextNonTool
                    val content = if (reply?.role == MessageRole.assistant && reply.status != MessageStatus.complete) {
                        m.text
                    } else m.actionContent ?: m.text
                    reversed.add(ChatTurnMessage(role = "user", content = content))
                }
                m.role == MessageRole.assistant &&
                    m.status == MessageStatus.complete &&
                    m.text.trim().isNotEmpty() -> reversed.add(ChatTurnMessage(role = "assistant", content = m.text))
            }
            if (m.role != MessageRole.tool) nextNonTool = m
        }
        return reversed.asReversed()
    }

    /** The gateway context for this turn; a failure here never stops the turn. */
    private fun describeTurn(origin: MessageOrigin?): GatewayContext? = try {
        gatewayContext(origin ?: MessageOrigin.typed)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun describe(e: Throwable): String = when (e) {
        is HermesUnauthorized -> "Hermes rejected the API key."
        is HermesUnreachable -> "Could not reach Hermes."
        is HermesTimeout -> "Hermes stopped responding."
        is HermesException -> e.message
        else -> "Something went wrong talking to Hermes."
    }

    /** Persistence is best effort; the in-memory conversation is intact. */
    private fun persist() {
        val snapshot = _state.value
        val destination = store
        scope.launch(start = CoroutineStart.UNDISPATCHED) { saveSnapshot(snapshot, destination) }
    }

    private suspend fun save() = saveSnapshot(_state.value)

    private suspend fun saveSnapshot(snapshot: ConversationState, destination: ConversationStore = store) {
        try {
            saveLock.withLock { destination.save(snapshot) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    companion object {
        /** Shown when a turn is started without a server connection. */
        const val NOT_CONNECTED_MESSAGE = "Not connected to a Hermes server."

        /** Shown when Hermes finished without producing any text. */
        const val EMPTY_REPLY_MESSAGE = "Hermes returned an empty reply."
        const val ACTION_SESSION_EXPIRED_MESSAGE = "This session expired. Ask Hermes for fresh choices."
        const val ACTION_FAILED_MESSAGE = "Could not confirm that choice. Continue with a typed follow-up."
        const val ACTION_SAVE_FAILED_MESSAGE = "Could not save that choice. Please continue with a typed follow-up."

        private val FINISHED_STATUSES = setOf(
            "completed",
            "complete",
            "done",
            "finished",
            "failed",
            "error",
            "success",
            "ok",
        )
    }
}
