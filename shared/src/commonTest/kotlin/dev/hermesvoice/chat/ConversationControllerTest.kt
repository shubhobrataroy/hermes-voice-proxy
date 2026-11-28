package dev.hermesvoice.chat

import dev.hermesvoice.chat.a2ui.ReplyComponent
import dev.hermesvoice.chat.a2ui.ReplySurface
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

    private fun choiceSurface() = ReplySurface(
        id = "times", summary = "2:30 PM. 2:30 PM",
        catalogId = ReplySurface.CHOICES_CATALOG,
        components = listOf(
            ReplyComponent.Column("root", listOf("first", "second")),
            ReplyComponent.Button("first", "label1", "select", mapOf("slot" to "first")),
            ReplyComponent.Text("label1", "2:30 PM"),
            ReplyComponent.Button("second", "label2", "select", mapOf("slot" to "second")),
            ReplyComponent.Text("label2", "2:30 PM"),
        ),
    )

    @Test
    fun choiceIsConsumedOnceAndActionRetainsContext() = runTest {
        val ctl = make()
        val spoken = backgroundScope.record(ctl.send("Times?"))
        api.last.open("session")
        val block = "Here are times.\n```a2ui\n" + choiceSurface().encode() + "\n```\n"
        block.chunked(3).forEach { api.last.delta(it) }
        api.last.done()
        runCurrent()
        assertEquals("Here are times.\n", spoken.events.joinToString(""))
        val card = ctl.state.value.messages.last()
        assertNotNull(card.surface)
        ctl.selectReplyChoice(card.id, "second")
        ctl.selectReplyChoice(card.id, "second")
        assertEquals("2:30 PM", ctl.state.value.messages[2].text)
        assertTrue(ctl.state.value.messages[1].choicesConsumed)
        assertEquals("session", api.last.sessionId)
        val selectedAction = api.last.messages.last().content
        assertTrue(selectedAction.contains("second"))
        assertTrue(ctl.state.value.busy)
        api.last.delta("What should I schedule?")
        api.last.done()
        runCurrent()
        assertEquals("What should I schedule?", ctl.state.value.messages.last().text)
        ctl.send("A meeting")
        assertEquals(selectedAction, api.last.messages[2].content)
        assertEquals("What should I schedule?", api.last.messages[3].content)
    }

    @Test
    fun restoredConsumedChoiceAndSessionMismatchCannotSend() = runTest {
        val ctl = make()
        ctl.send("Times?")
        api.last.open("session")
        api.last.delta("Times.\n```a2ui\n" + choiceSurface().encode() + "\n```\n")
        api.last.done()
        runCurrent()
        val card = ctl.state.value.messages.last()
        val mismatched = make(initial = ctl.state.value.copy(sessionId = "other"))
        mismatched.selectReplyChoice(card.id, "first")
        assertEquals(1, api.turns.size)
        ctl.selectReplyChoice(card.id, "first")
        api.last.fail(HermesTimeout())
        runCurrent()
        val restored = make(initial = store.saved!!)
        restored.selectReplyChoice(card.id, "first")
        assertEquals(2, api.turns.size)
    }

    private fun readyChoiceState() = ConversationState(
        sessionId = "session",
        messages = listOf(ChatMessage(
            id = "card", role = MessageRole.assistant, text = "Times.",
            createdAt = FakeClock().now(), surface = choiceSurface(),
            surfaceSessionId = "session", surfaceEndpoint = api.endpoint.baseUrl,
        )),
    )

    @Test
    fun choiceWaitsForPersistedConsumptionBeforeSending() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var saved: ConversationState? = null
        val delayed = object : ConversationStore {
            override suspend fun load(): ConversationState? = saved
            override suspend fun save(state: ConversationState) { gate.await(); saved = state }
        }
        val ctl = ConversationController(readyChoiceState(), { api }, delayed, backgroundScope, FakeClock())
        ctl.selectReplyChoice("card", "first")
        assertTrue(api.turns.isEmpty())
        gate.complete(Unit)
        runCurrent()
        assertTrue(saved!!.messages.first().choicesConsumed)
        assertEquals(MessageStatus.pending, saved!!.messages.last().status)
        assertEquals(1, api.turns.size)
    }

    @Test
    fun failedChoiceSaveShowsFollowUpWithoutSending() = runTest {
        val failed = object : ConversationStore {
            override suspend fun load(): ConversationState? = null
            override suspend fun save(state: ConversationState) { error("disk failure") }
        }
        val ctl = ConversationController(readyChoiceState(), { api }, failed, backgroundScope, FakeClock())
        ctl.selectReplyChoice("card", "first")
        runCurrent()
        assertTrue(api.turns.isEmpty())
        assertEquals(MessageStatus.failed, ctl.state.value.messages.last().status)
        assertEquals(ConversationController.ACTION_SAVE_FAILED_MESSAGE, ctl.state.value.messages.last().error)
    }

    @Test
    fun cancelledChoiceWaitingForSaveNeverSends() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val delayed = object : ConversationStore {
            override suspend fun load(): ConversationState? = null
            override suspend fun save(state: ConversationState) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { gate.await() }
            }
        }
        val ctl = ConversationController(readyChoiceState(), { api }, delayed, backgroundScope, FakeClock())
        ctl.selectReplyChoice("card", "first")
        val cancellation = backgroundScope.launch { ctl.cancel() }
        runCurrent()
        gate.complete(Unit)
        cancellation.join()
        runCurrent()
        assertTrue(api.turns.isEmpty())
        assertEquals(MessageStatus.cancelled, ctl.state.value.messages.last().status)
    }

    @Test
    fun choiceUsesTheSameClientThatWasCheckedForProvenance() = runTest {
        val other = FakeHermesApi(endpoint = dev.hermesvoice.hermes.HermesEndpoint("http://other:8642"))
        var calls = 0
        val ctl = ConversationController(
            initial = ConversationState(),
            api = { calls++; if (calls <= 2) api else other },
            store = store,
            scope = backgroundScope,
            clock = FakeClock(),
        )
        ctl.send("Times?")
        api.last.open("session")
        api.last.delta("Times.\n```a2ui\n" + choiceSurface().encode() + "\n```\n")
        api.last.done()
        runCurrent()
        ctl.selectReplyChoice(ctl.state.value.messages.last().id, "first")
        assertEquals(2, calls)
        assertEquals(2, api.turns.size)
        assertTrue(other.turns.isEmpty())
    }

    @Test
    fun cancelledChoiceRemainsConsumedAfterRestore() = runTest {
        val ctl = make()
        ctl.send("Times?")
        api.last.open("session")
        api.last.delta("Times.\n```a2ui\n" + choiceSurface().encode() + "\n```\n")
        api.last.done()
        runCurrent()
        val card = ctl.state.value.messages.last()
        ctl.selectReplyChoice(card.id, "first")
        ctl.cancel()
        runCurrent()
        val restoredState = store.saved!!
        assertTrue(restoredState.messages.first { it.id == card.id }.choicesConsumed)
        assertEquals(MessageStatus.cancelled, restoredState.messages.last().status)
        val restored = make(initial = restoredState)
        restored.selectReplyChoice(card.id, "first")
        restored.retryLast()
        assertEquals(2, api.turns.size)
        restored.send("Please continue")
        assertEquals("2:30 PM", api.last.messages[2].content)
    }

    @Test
    fun emptyActionReplyOffersTypedFollowUp() = runTest {
        val ctl = make()
        ctl.send("Times?")
        api.last.open("session")
        api.last.delta("Times.\n```a2ui\n" + choiceSurface().encode() + "\n```\n")
        api.last.done()
        runCurrent()
        ctl.selectReplyChoice(ctl.state.value.messages.last().id, "first")
        api.last.done()
        runCurrent()
        assertEquals(MessageStatus.failed, ctl.state.value.messages.last().status)
        assertEquals(ConversationController.ACTION_FAILED_MESSAGE, ctl.state.value.messages.last().error)
    }

    @Test
    fun expiredActionIsNotRetriedAndLaterFollowUpDoesNotReplayIt() = runTest {
        val ctl = make()
        ctl.send("Times?")
        api.last.open("session")
        api.last.delta("Times.\n```a2ui\n" + choiceSurface().encode() + "\n```\n")
        api.last.done()
        runCurrent()
        val card = ctl.state.value.messages.last()
        ctl.selectReplyChoice(card.id, "first")
        api.last.fail(HermesHttpError(410))
        runCurrent()
        assertEquals(2, api.turns.size)
        assertEquals(ConversationController.ACTION_SESSION_EXPIRED_MESSAGE, ctl.state.value.messages.last().error)
        ctl.retryLast()
        assertEquals(2, api.turns.size)
        ctl.send("Can you try again?")
        assertEquals("2:30 PM", api.last.messages[2].content)
        assertTrue(ctl.state.value.messages[1].choicesConsumed)
    }

    @Test
    fun savedChoiceAndCorruptOptionalSurfacePreserveHistory() = runTest {
        val settings = com.russhwolf.settings.MapSettings()
        val persisted = PrefsConversationStore(settings)
        val ctl = make()
        ctl.send("Times?")
        api.last.open("session")
        api.last.delta("Times.\n```a2ui\n" + choiceSurface().encode() + "\n```\n")
        api.last.done()
        runCurrent()
        persisted.save(ctl.state.value)
        val restored = assertNotNull(persisted.load())
        assertNotNull(restored.messages.last().surface)
        val raw = settings.getString(PrefsConversationStore.KEY, "")
        val json = kotlinx.serialization.json.Json.parseToJsonElement(raw) as kotlinx.serialization.json.JsonObject
        val rows = json["messages"] as kotlinx.serialization.json.JsonArray
        val broken = kotlinx.serialization.json.JsonObject((rows.last() as kotlinx.serialization.json.JsonObject) + ("surface" to kotlinx.serialization.json.JsonPrimitive("bad")))
        settings.putString(PrefsConversationStore.KEY, kotlinx.serialization.json.JsonObject(json + ("messages" to kotlinx.serialization.json.JsonArray(rows.dropLast(1) + broken))).toString())
        val loaded = assertNotNull(persisted.load())
        assertEquals(2, loaded.messages.size)
        assertNull(loaded.messages.last().surface)
        assertEquals("Times.\n", loaded.messages.last().text)
    }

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
