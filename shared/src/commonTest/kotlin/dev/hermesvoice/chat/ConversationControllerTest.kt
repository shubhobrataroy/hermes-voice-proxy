package dev.hermesvoice.chat

import dev.hermesvoice.hermes.ChatTextDelta
import dev.hermesvoice.hermes.ChatStreamDone
import dev.hermesvoice.hermes.HermesException
import dev.hermesvoice.hermes.HermesHttpError
import dev.hermesvoice.hermes.HermesTimeout
import dev.hermesvoice.hermes.HermesUnauthorized
import dev.hermesvoice.hermes.HermesUnreachable
import dev.hermesvoice.gateway.GatewayContext
import dev.hermesvoice.testing.FakeClock
import dev.hermesvoice.testing.FakeHermesApi
import dev.hermesvoice.testing.InMemoryConversationStore
import dev.hermesvoice.testing.record
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class ConversationControllerTest {
    @Test

    fun aDelayedSaveFinishesInTheOriginalStoreBeforeAnotherProfileOpens() = runTest {
        val release = CompletableDeferred<Unit>()
        val saved = InMemoryConversationStore()
        val slow = object : ConversationStore {
            override suspend fun load() = saved.load()
            override suspend fun save(state: ConversationState) {
                release.await()
                saved.save(state)
            }
        }
        val other = InMemoryConversationStore()
        val ctl = ConversationController(ConversationState(), { api }, slow, backgroundScope, FakeClock())
        backgroundScope.record(ctl.send("Personal marker"))
        api.last.open("personal-session")
        api.last.delta("First reply")
        api.last.done()
        runCurrent()

        assertTrue(ctl.beginSwitch())
        val loading = async { ctl.loadForSwitch(other) }
        runCurrent()
        assertFalse(loading.isCompleted)
        release.complete(Unit)
        ctl.activate(other, loading.await())
        ctl.endSwitch()

        assertTrue(ctl.state.value.messages.isEmpty())
        assertNull(other.load())
        assertEquals("personal-session", saved.load()?.sessionId)
        assertEquals(listOf("Personal marker", "First reply"), saved.load()?.messages?.map { it.text })
    }

    @Test
    fun switchingRestoresOwnHistoryAndSessionAndBlocksSendsDuringTransition() = runTest {
        val a = InMemoryConversationStore()
        val b = InMemoryConversationStore()
        val ctl = ConversationController(ConversationState(), { api }, a, backgroundScope, FakeClock())
        backgroundScope.record(ctl.send("personal"))
        api.last.open("same")
        api.last.delta("personal reply")
        api.last.done()
        runCurrent()
        assertTrue(ctl.beginSwitch())
        assertTrue(ctl.send("blocked").toList().isEmpty())
        ctl.activate(b, ctl.loadForSwitch(b))
        ctl.endSwitch()
        backgroundScope.record(ctl.send("coding"))
        assertNull(api.last.sessionId)
        assertEquals(listOf("coding"), api.last.messages.map { it.content })
        api.last.open("same")
        api.last.delta("coding reply")
        api.last.done()
        runCurrent()
        assertTrue(ctl.beginSwitch())
        ctl.activate(a, ctl.loadForSwitch(a))
        ctl.endSwitch()
        backgroundScope.record(ctl.send("followup"))
        assertEquals("same", api.last.sessionId)
        assertEquals(listOf("personal", "personal reply", "followup"), api.last.messages.map { it.content })
    }

    @Test
    fun cancelledAndFailedServerTurnsKeepTheirPartialText() = runTest {
        for ((reason, status) in listOf("cancelled" to MessageStatus.cancelled, "error" to MessageStatus.failed)) {
            val ctl = make()
            ctl.send("Question")
            api.last.delta("Partial reply")
            api.last.emit(ChatStreamDone(reason))
            api.last.done()
            runCurrent()
            assertEquals(status, ctl.state.value.messages.last().status)
            assertEquals("Partial reply", ctl.state.value.messages.last().text)
        }

    }
    private val api = FakeHermesApi()
    private val store = InMemoryConversationStore()

    private fun TestScope.make(
        api: FakeHermesApi? = this@ConversationControllerTest.api,
        initial: ConversationState = ConversationState(),
        gatewayContext: (MessageOrigin) -> GatewayContext? = { null },
    ) = ConversationController(
        initial = initial,
        api = { api },
        store = store,
        scope = backgroundScope,
        clock = FakeClock(),
        gatewayContext = gatewayContext,
    )

    private fun ConversationState.roles() = messages.map { it.role }

    @Test
    fun happyPathMessagesDeltasSessionIdAndHistory() = runTest {
        val ctl = make()
        val reply = backgroundScope.record(ctl.send("  Hello  ", MessageOrigin.typed))

        var s = ctl.state.value
        assertTrue(s.busy)
        assertEquals(listOf("Hello", ""), s.messages.map { it.text })
        assertEquals(MessageStatus.pending, s.messages.last().status)
        assertEquals(MessageOrigin.typed, s.messages.first().origin)
        assertNull(api.last.sessionId)
        assertEquals(listOf("user:Hello"), api.last.messages.map { "${it.role}:${it.content}" })

        api.last.open("sess-1")
        api.last.delta("Hi ")
        api.last.delta("there")
        runCurrent()
        s = ctl.state.value
        assertEquals("sess-1", s.sessionId)
        assertEquals("Hi there", s.messages.last().text)
        assertEquals(listOf("Hi ", "there"), reply.events)

        api.last.done()
        runCurrent()
        s = ctl.state.value
        assertFalse(s.busy)
        assertEquals(MessageStatus.complete, s.messages.last().status)
        assertTrue(reply.closed)
        assertEquals(MessageStatus.complete, store.saved!!.messages.last().status)
        assertEquals("sess-1", store.saved!!.sessionId)

        backgroundScope.record(ctl.send("And now?", MessageOrigin.spoken))
        assertEquals("sess-1", api.last.sessionId)
        assertEquals(
            listOf("user:Hello", "assistant:Hi there", "user:And now?"),
            api.last.messages.map { "${it.role}:${it.content}" },
        )
        assertEquals(MessageOrigin.spoken, ctl.state.value.messages[2].origin)
        api.last.done()
        runCurrent()
    }

    @Test
    fun gatewayContextGoesFirstAsSystemNoteAndAsMetadata() = runTest {
        val asked = mutableListOf<MessageOrigin>()
        val ctl = make(
            gatewayContext = { origin ->
                asked += origin
                GatewayContext("Android", GatewayContext.Input.Typed, GatewayContext.Output.Screen)
            },
        )
        backgroundScope.record(ctl.send("Hello", MessageOrigin.typed))
        val first = api.last
        assertEquals(listOf("system", "user"), first.messages.map { it.role })
        assertTrue(first.messages.first().content.startsWith("[hermes-voice-proxy"))
        assertEquals("typed", first.metadata["input_mode"])
        first.open("sess-1")
        first.delta("Hi")
        first.done()
        runCurrent()

        backgroundScope.record(ctl.send("Again", MessageOrigin.spoken))
        // One note per request, built for the newest user message; old notes are never kept.
        assertEquals(listOf("system", "user", "assistant", "user"), api.last.messages.map { it.role })
        assertEquals(listOf(MessageOrigin.typed, MessageOrigin.spoken), asked)
        api.last.done()
        runCurrent()
    }

    @Test
    fun aFailingGatewayContextDoesNotStopTheTurn() = runTest {
        val ctl = make(gatewayContext = { error("boom") })
        backgroundScope.record(ctl.send("Hello", MessageOrigin.typed))
        assertEquals(listOf("user:Hello"), api.last.messages.map { "${it.role}:${it.content}" })
        assertTrue(api.last.metadata.isEmpty())
        api.last.done()
        runCurrent()
    }

    @Test
    fun emptyTextIsIgnored() = runTest {
        val ctl = make()
        assertTrue(ctl.send("  ", MessageOrigin.typed).toList().isEmpty())
        assertTrue(ctl.state.value.messages.isEmpty())
        assertTrue(api.turns.isEmpty())
    }

    @Test
    fun singleChunkReplyAfterKeepalives() = runTest {
        val ctl = make()
        val reply = backgroundScope.record(ctl.send("Q", MessageOrigin.typed))
        api.last.open("s")
        api.last.keepAlive()
        api.last.keepAlive()
        runCurrent()
        assertEquals("", ctl.state.value.messages.last().text)
        assertTrue(ctl.state.value.busy)
        api.last.delta("The whole answer.")
        api.last.done()
        runCurrent()
        val s = ctl.state.value
        assertEquals(listOf("The whole answer."), reply.events)
        assertEquals(MessageStatus.complete, s.messages.last().status)
        assertFalse(s.busy)
    }

    @Test
    fun toolProgressAddsOneRowPerInvocationBeforeTheReply() = runTest {
        val ctl = make()
        backgroundScope.record(ctl.send("Q", MessageOrigin.typed))
        api.last.open("s")
        api.last.tool("_thinking", "started")
        api.last.tool("read_file", "started")
        api.last.tool("read_file", "completed")
        api.last.tool("terminal", "started")
        api.last.tool("terminal", "running")
        api.last.tool("terminal", "completed")
        api.last.tool("read_file", "started")
        api.last.delta("done")
        api.last.done()
        runCurrent()
        val s = ctl.state.value
        assertEquals(
            listOf(
                MessageRole.user,
                MessageRole.tool,
                MessageRole.tool,
                MessageRole.tool,
                MessageRole.assistant,
            ),
            s.roles(),
        )
        assertEquals(
            listOf("read_file", "terminal", "read_file"),
            s.messages.filter { it.role == MessageRole.tool }.map { it.toolName },
        )
        // Tool rows are not sent back as history.
        backgroundScope.record(ctl.send("next", MessageOrigin.typed))
        assertEquals(listOf("user", "assistant", "user"), api.last.messages.map { it.role })
        api.last.done()
        runCurrent()
    }

    @Test
    fun activityReportsToolsReasoningAndStatus() = runTest {
        val ctl = make()
        val seen = mutableListOf<AgentActivity>()
        backgroundScope.launch(Dispatchers.Unconfined) { ctl.activity.collect { seen.add(it) } }
        backgroundScope.record(ctl.send("Q", MessageOrigin.typed))
        api.last.open("s")
        api.last.tool("_thinking", "started")
        api.last.tool("read_file", "started", preview = "a.txt")
        api.last.tool("read_file", "Completed")
        api.last.reasoning("hmm")
        api.last.status("waiting for provider")
        runCurrent()
        assertEquals(
            listOf(
                AgentToolStarted("read_file", "a.txt"),
                AgentToolFinished("read_file"),
                AgentReasoning("hmm"),
                AgentStatusNote("waiting for provider"),
            ),
            seen,
        )
    }

    private suspend fun TestScope.errorMapping(message: String, error: HermesException) {
        val ctl = make()
        val reply = backgroundScope.record(ctl.send("Q", MessageOrigin.typed))
        api.last.open("s")
        api.last.delta("partial")
        runCurrent()
        api.last.fail(error)
        runCurrent()
        val s = ctl.state.value
        assertFalse(s.busy)
        assertEquals(MessageStatus.failed, s.messages.last().status)
        assertEquals("partial", s.messages.last().text)
        assertEquals(message, s.messages.last().error)
        assertEquals(listOf("partial", "error:${error::class.simpleName}"), reply.events)
        assertTrue(reply.closed)
        assertEquals(MessageStatus.failed, store.saved!!.messages.last().status)
    }

    @Test
    fun errorMappingUnauthorized() = runTest { errorMapping("Hermes rejected the API key.", HermesUnauthorized()) }

    @Test
    fun errorMappingUnreachable() = runTest { errorMapping("Could not reach Hermes.", HermesUnreachable()) }

    @Test
    fun errorMappingTimeout() = runTest { errorMapping("Hermes stopped responding.", HermesTimeout()) }

    @Test
    fun errorMappingHttpError() = runTest { errorMapping("Server returned HTTP 500.", HermesHttpError(500)) }

    @Test
    fun cancelAbortsTheRequestAndClosesTheFlowCleanly() = runTest {
        val ctl = make()
        val reply = backgroundScope.record(ctl.send("Q", MessageOrigin.typed))
        api.last.open("s")
        api.last.delta("part")
        runCurrent()

        ctl.cancel()
        runCurrent()
        val s = ctl.state.value
        assertTrue(api.last.cancelled)
        assertFalse(s.busy)
        assertEquals(MessageStatus.cancelled, s.messages.last().status)
        assertEquals("part", s.messages.last().text)
        assertTrue(reply.closed)
        assertNull(reply.error)
        assertEquals(MessageStatus.cancelled, store.saved!!.messages.last().status)

        // Idle: no-op.
        val saves = store.saves
        ctl.cancel()
        assertEquals(saves, store.saves)
    }

    @Test
    fun sendWhileBusyCancelsTheFirstTurn() = runTest {
        val ctl = make()
        val first = backgroundScope.record(ctl.send("one", MessageOrigin.typed))
        api.last.open("s")
        runCurrent()
        val firstTurn = api.last

        backgroundScope.record(ctl.send("two", MessageOrigin.typed))
        runCurrent()
        assertTrue(firstTurn.cancelled)
        assertTrue(first.closed)
        val s = ctl.state.value
        assertTrue(s.busy)
        assertEquals(
            listOf(
                MessageStatus.complete,
                MessageStatus.cancelled,
                MessageStatus.complete,
                MessageStatus.pending,
            ),
            s.messages.map { it.status },
        )
        // The cancelled reply is not part of the history.
        assertEquals(listOf("one", "two"), api.last.messages.map { it.content })

        // Late events of the first turn are ignored.
        firstTurn.emit(ChatTextDelta("stale"))
        api.last.delta("fresh")
        api.last.done()
        runCurrent()
        assertEquals("fresh", ctl.state.value.messages.last().text)
    }

    @Test
    fun notConnectedFailsTheReplyAndTheFlow() = runTest {
        val ctl = make(api = null)
        val reply = backgroundScope.record(ctl.send("Q", MessageOrigin.typed))
        runCurrent()
        val error = assertNotNull(reply.error)
        assertIs<IllegalStateException>(error)
        assertEquals("Not connected to a Hermes server.", error.message)
        assertTrue(reply.closed)
        val s = ctl.state.value
        assertFalse(s.busy)
        assertEquals(MessageStatus.failed, s.messages.last().status)
        assertEquals("Not connected to a Hermes server.", s.messages.last().error)
        assertEquals(MessageStatus.failed, store.saved!!.messages.last().status)
    }

    @Test
    fun emptyReplyIsAFailure() = runTest {
        val ctl = make()
        backgroundScope.record(ctl.send("Q", MessageOrigin.typed))
        api.last.open("s")
        api.last.keepAlive()
        api.last.done()
        runCurrent()
        val m = ctl.state.value.messages.last()
        assertEquals(MessageStatus.failed, m.status)
        assertEquals("Hermes returned an empty reply.", m.error)
        assertFalse(ctl.state.value.busy)
    }

    @Test
    fun a404WithASessionIdRetriesOnceWithoutIt() = runTest {
        val ctl = make(initial = ConversationState(sessionId = "old"))
        val reply = backgroundScope.record(ctl.send("Q", MessageOrigin.typed))
        assertEquals(1, api.turns.size)
        assertEquals("old", api.last.sessionId)
        api.last.fail(HermesHttpError(404))
        runCurrent()
        assertEquals(2, api.turns.size)
        assertNull(api.last.sessionId)
        assertNull(ctl.state.value.sessionId)
        assertTrue(ctl.state.value.busy)

        api.last.open("new")
        api.last.delta("ok")
        api.last.done()
        runCurrent()
        val s = ctl.state.value
        assertEquals("new", s.sessionId)
        assertEquals(MessageStatus.complete, s.messages.last().status)
        assertEquals(listOf("ok"), reply.events)
    }

    @Test
    fun a404WithoutASessionIdIsAnOrdinaryFailure() = runTest {
        val ctl = make()
        backgroundScope.record(ctl.send("Q", MessageOrigin.typed))
        api.last.fail(HermesHttpError(404))
        runCurrent()
        assertEquals(1, api.turns.size)
        assertEquals(MessageStatus.failed, ctl.state.value.messages.last().status)
    }

    @Test
    fun aSecond404DoesNotRetryAgain() = runTest {
        val ctl = make(initial = ConversationState(sessionId = "old"))
        backgroundScope.record(ctl.send("Q", MessageOrigin.typed))
        api.last.fail(HermesHttpError(410))
        runCurrent()
        api.last.fail(HermesHttpError(404))
        runCurrent()
        assertEquals(2, api.turns.size)
        assertEquals(MessageStatus.failed, ctl.state.value.messages.last().status)
    }

    @Test
    fun retryLastResendsTheUserTextWithTheSameOrigin() = runTest {
        val ctl = make()
        backgroundScope.record(ctl.send("Q", MessageOrigin.spoken))
        api.last.fail(HermesTimeout())
        runCurrent()

        backgroundScope.record(ctl.retryLast())
        var s = ctl.state.value
        assertEquals(2, s.messages.size)
        assertEquals("Q", s.messages.first().text)
        assertEquals(MessageOrigin.spoken, s.messages.first().origin)
        assertEquals(MessageStatus.pending, s.messages.last().status)
        assertEquals(listOf("Q"), api.last.messages.map { it.content })
        api.last.delta("fine")
        api.last.done()
        runCurrent()
        s = ctl.state.value
        assertEquals(MessageStatus.complete, s.messages.last().status)

        // Nothing to retry when the last reply succeeded.
        assertTrue(ctl.retryLast().toList().isEmpty())
        assertEquals(2, api.turns.size)
    }

    @Test
    fun newConversationClearsMessagesAndSessionId() = runTest {
        val ctl = make()
        backgroundScope.record(ctl.send("Q", MessageOrigin.typed))
        api.last.open("s")
        api.last.delta("x")
        runCurrent()

        ctl.newConversation()
        val s = ctl.state.value
        assertTrue(api.last.cancelled)
        assertTrue(s.messages.isEmpty())
        assertNull(s.sessionId)
        assertFalse(s.busy)
        assertTrue(store.saved!!.messages.isEmpty())
        assertNull(store.saved!!.sessionId)
    }

    @Test
    fun clearingAnotherProfileDoesNotResetTheBoundConversation() = runTest {
        val current = ConversationState(sessionId = "bound-session")
        val other = InMemoryConversationStore(ConversationState(sessionId = "other-session"))
        val ctl = make(initial = current)
        assertTrue(ctl.beginSwitch())
        try {
            ctl.clearProfileHistory(other)
            assertEquals(current, ctl.state.value)
            assertNull(other.saved?.sessionId)
            ctl.clearProfileHistory(null)
            assertNull(ctl.state.value.sessionId)
            assertNull(store.saved?.sessionId)
        } finally {
            ctl.endSwitch()
        }
    }
}
