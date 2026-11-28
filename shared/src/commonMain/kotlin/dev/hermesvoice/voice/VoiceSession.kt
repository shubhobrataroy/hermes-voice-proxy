package dev.hermesvoice.voice

import dev.hermesvoice.chat.AgentActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

/**
 * The voice session state machine:
 *
 *     idle -> listening -> thinking -> speaking -> (listening | idle)
 *
 * with interrupt from thinking/speaking back to listening. It has no UI or
 * platform dependency, so it is tested with fake engines.
 *
 * Threading: the session is not thread-safe. Every call, and every
 * coroutine it starts on [scope], must run on one thread (the main
 * dispatcher, or a test dispatcher), the way the app's single event loop
 * ran it. All the "stale turn" guards rely on that: the epoch is read and
 * bumped without locks.
 *
 * Work the session starts "in the background" is launched undispatched, so
 * it runs up to its first suspension straight away, in the order the state
 * machine issued it.
 */
class VoiceSession(
    private val stt: SpeechToText,
    private val tts: TextToSpeech,
    private val send: SendToHermes,
    private val cancelSend: suspend () -> Unit,
    private val scope: CoroutineScope,
    private val options: () -> VoiceSessionOptions = { VoiceSessionOptions() },
    private val describeError: (Throwable) -> String = { it.toString() },
    activity: Flow<AgentActivity>? = null,
    narration: NarrationConfig = NarrationConfig(),
    /** Turns Hermes's written reply into what is said. */
    private val voicer: ReplyVoicer = ReplyVoicer(),
    /** Quick questions answered on the phone instead of by Hermes. */
    private val localAnswer: LocalAnswerFor? = null,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val log: (String) -> Unit = {},
) {
    private val _state = MutableStateFlow(VoiceSessionState())
    val state: StateFlow<VoiceSessionState> = _state.asStateFlow()

    /** Bumped on every transition that invalidates in-flight async work. */
    private var epoch = 0
    private var turn = 0
    private var disposed = false

    private var sttJob: Job? = null
    private var replyJob: Job? = null

    /** The on-device model writing the spoken script for a finished reply. */
    private var scriptJob: Job? = null
    private val speakQueue = ArrayDeque<String>()

    /**
     * The epoch [speakLoop] is running for, or null. A loop left over from an
     * interrupted turn may still be waiting for its voice to return; it does
     * not count as running for the next turn.
     */
    private var loopEpoch: Int? = null

    /**
     * The epoch whose sentence [speakLoop] is speaking, or null. Sentences
     * queued meanwhile are prefetched at once (as many as the voice works
     * ahead on), so a voice that synthesizes before it plays (Kokoro, Piper)
     * makes them while this one is heard.
     */
    private var playingEpoch: Int? = null
    private var replyDone = false
    private var silentRetries = 0

    /**
     * Completes when a holding line that was cut off has really stopped, so
     * the first sentence of the answer is not swallowed by a late stop.
     */
    private var holdingStopped: Deferred<Unit>? = null
    private var holdingSpeaking = false

    private val narrator: ThinkingNarrator = ThinkingNarrator(
        config = narration,
        compose = { snapshot ->
            voicer.progressLine(
                ProgressContext(
                    userText = _state.value.lastUserText,
                    steps = snapshot.steps,
                    reasoning = snapshot.reasoning,
                    elapsed = snapshot.elapsed,
                    previousLine = snapshot.previousLine,
                ),
            )
        },
        onLine = ::speakHoldingLine,
        onView = { view ->
            if (_state.value.phase == VoicePhase.thinking || view.isEmpty) {
                set(_state.value.copy(thinking = view))
            }
        },
        scope = scope,
        timeSource = timeSource,
    )

    private val activityJob: Job? = activity?.let { flow ->
        launchNow { flow.collect { narrator.onActivity(it) } }
    }

    private fun set(next: VoiceSessionState) {
        if (disposed) return
        if (next.phase != _state.value.phase) {
            trace("phase from=${_state.value.phase} to=${next.phase}")
        }
        _state.value = next
    }

    private fun trace(event: String) = log("turn=$turn $event")

    /** Starts [block] and runs it to its first suspension before returning. */
    private fun launchNow(block: suspend CoroutineScope.() -> Unit): Job =
        scope.launch(start = CoroutineStart.UNDISPATCHED, block = block)

    // ---------------------------------------------------------------- commands

    /** Forget the previous conversation without tearing down the device's loaded speech engines. */
    fun resetForProfile() {
        check(!_state.value.active)
        epoch++
        silentRetries = 0
        narrator.stop()
        set(VoiceSessionState(muted = _state.value.muted))
    }

    /** Start (or restart) listening. No-op while already listening. */
    suspend fun start() {
        if (disposed || _state.value.phase == VoicePhase.listening || _state.value.phase == VoicePhase.preparing) return
        silentRetries = 0
        interruptWork()
        beginListening(clearTurn = false)
    }

    /**
     * The big talk button. Its meaning depends on the phase:
     * idle -> listen; preparing -> cancel; listening -> finish the utterance now;
     * thinking / speaking -> interrupt Hermes and listen.
     */
    suspend fun talkPressed() {
        if (disposed) return
        trace("talk_pressed phase=${_state.value.phase}")
        when (_state.value.phase) {
            VoicePhase.idle -> {
                if (_state.value.muted) set(_state.value.copy(muted = false))
                start()
            }
            VoicePhase.preparing -> end()
            VoicePhase.listening -> stt.stop()
            VoicePhase.thinking, VoicePhase.speaking -> interrupt()
        }
    }

    /**
     * A turn started from [text] instead of speech: whatever runs is stopped, then [text] is
     * sent and the reply spoken, exactly as if it had been heard.
     */
    suspend fun startTextTurn(text: String) {
        if (disposed || text.isBlank()) return
        trace("text_turn")
        silentRetries = 0
        interruptWork()
        beginThinking(text.trim())
    }

    /** Stop Hermes (generation and speech) and listen to the user instead. */
    suspend fun interrupt() {
        if (disposed) return
        silentRetries = 0
        interruptWork()
        if (_state.value.muted) {
            set(_state.value.copy(phase = VoicePhase.idle, level = 0.0))
        } else {
            beginListening(clearTurn = false)
        }
    }

    /** End the session: stop everything and go idle. */
    suspend fun end() {
        if (disposed) return
        trace("session_end phase=${_state.value.phase}")
        interruptWork()
        set(_state.value.copy(phase = VoicePhase.idle, level = 0.0, partialTranscript = ""))
    }

    /**
     * Muting stops listening (an in-flight reply keeps playing); unmuting
     * does not start listening by itself.
     */
    suspend fun setMuted(muted: Boolean) {
        if (disposed || muted == _state.value.muted) return
        trace("mute changed=$muted")
        if (muted && (_state.value.phase == VoicePhase.listening || _state.value.phase == VoicePhase.preparing)) {
            epoch++
            stopListening()
            set(
                _state.value.copy(
                    muted = true,
                    phase = VoicePhase.idle,
                    level = 0.0,
                    partialTranscript = "",
                ),
            )
        } else {
            set(_state.value.copy(muted = muted))
        }
    }

    /**
     * Speaks arbitrary text once (the Chat screen's "Play again"). Interrupts
     * whatever the session is doing; ends idle.
     */
    suspend fun speakOnce(text: String, messageId: String? = null) {
        if (disposed) return
        val script = voicer.newScript()
        val chunks = script.add(text) + script.flush() + listOfNotNull(script.notice())
        if (chunks.isEmpty()) return
        val mine = interruptWork()
        if (mine != epoch) return
        turn++
        trace("replay started")
        set(_state.value.copy(phase = VoicePhase.speaking, level = 0.0, error = null, replayingMessageId = messageId))
        try {
            for (chunk in chunks) {
                if (mine != epoch) return
                speak(chunk, kind = "replay")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (mine == epoch) fail(e)
        } finally {
            if (mine == epoch) set(_state.value.copy(phase = VoicePhase.idle, replayingMessageId = null))
        }
    }

    suspend fun dispose() {
        if (disposed) return
        interruptWork()
        activityJob?.cancel()
        disposed = true
    }

    // --------------------------------------------------------------- listening

    private suspend fun beginListening(clearTurn: Boolean) {
        if (_state.value.muted) {
            set(_state.value.copy(phase = VoicePhase.idle, level = 0.0))
            return
        }
        val mine = ++epoch
        if (silentRetries == 0) turn++
        val listenStarted = timeSource.markNow()
        val locale = options().locale
        trace("stt started engine=${stt.id} locale=${locale ?: "default"} retry=$silentRetries")
        // Start warming the reply companion before the user speaks.
        warmUpVoicer()
        set(
            _state.value.copy(
                phase = VoicePhase.preparing,
                level = 0.0,
                partialTranscript = "",
                lastUserText = if (clearTurn) "" else _state.value.lastUserText,
                lastReplyText = if (clearTurn) "" else _state.value.lastReplyText,
                error = null,
            ),
        )
        try {
            val ok = stt.prepare()
            if (mine != epoch) return
            if (!ok) {
                throw SpeechEngineException("Speech recognition is not available on this device.")
            }
            trace("stt prepared elapsed_ms=${listenStarted.elapsedNow().inWholeMilliseconds}")
        } catch (e: CancellationException) {
            if (mine == epoch) set(_state.value.copy(phase = VoicePhase.idle))
            throw e
        } catch (e: Exception) {
            if (mine == epoch) fail(e)
            return
        }
        set(_state.value.copy(phase = VoicePhase.listening))
        val job = launchNow {
            var heardPartial = false
            try {
                stt.listen(locale).collect { event ->
                    if (mine != epoch) return@collect
                    when (event) {
                        is SttLevel -> set(_state.value.copy(level = event.level))
                        is SttPartial -> {
                            if (!heardPartial && event.text.isNotBlank()) {
                                heardPartial = true
                                trace("stt first_partial elapsed_ms=${listenStarted.elapsedNow().inWholeMilliseconds}")
                            }
                            set(_state.value.copy(partialTranscript = event.text))
                        }
                        is SttFinal -> {
                            trace("stt final empty=${event.text.isBlank()} elapsed_ms=${listenStarted.elapsedNow().inWholeMilliseconds}")
                            sttJob = null
                            onUtterance(event.text.trim())
                        }
                    }
                }
                if (mine == epoch) {
                    trace("stt closed_without_final partial=$heardPartial")
                    throw SpeechEngineException("Speech recognition stopped before returning a result. Tap to try again.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mine != epoch) return@launchNow
                sttJob = null
                fail(e)
            }
        }
        if (mine == epoch && job.isActive) sttJob = job
    }

    private suspend fun stopListening() {
        val job = sttJob
        sttJob = null
        job?.stopAndWait()
        try {
            stt.cancel()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Best effort: the engine may already be stopped.
        }
    }

    private fun onUtterance(text: String) {
        if (text.isEmpty()) {
            val opts = options()
            if (opts.handsFree && silentRetries < opts.maxSilentRetries) {
                silentRetries++
                trace("stt retry reason=no_speech attempt=$silentRetries")
                launchNow { beginListening(clearTurn = false) }
            } else {
                epoch++
                set(_state.value.copy(phase = VoicePhase.idle, level = 0.0, partialTranscript = ""))
            }
            return
        }
        silentRetries = 0
        beginThinking(text)
    }

    // ---------------------------------------------------- thinking / speaking

    private fun beginThinking(userText: String) {
        val mine = ++epoch
        speakQueue.clear()
        replyDone = false
        // With an on-device model the reply is held until Hermes has finished
        // and then rewritten for the ear; without one it is spoken as it arrives.
        val rewrite = voicer.rewrites
        val script = voicer.newScript()
        if (rewrite) warmUpVoicer()
        set(
            _state.value.copy(
                phase = VoicePhase.thinking,
                level = 0.0,
                partialTranscript = "",
                lastUserText = userText,
                lastReplyText = "",
                error = null,
            ),
        )
        val local = localAnswer?.invoke(userText)
        if (local != null) {
            trace("local_answer started")
            launchNow { answerLocally(local, mine) }
            return
        }
        val reply: Flow<String>
        val replyStarted = timeSource.markNow()
        trace("hermes reply_started rewrite=$rewrite")
        try {
            reply = send(userText)
        } catch (e: Exception) {
            fail(e)
            return
        }
        narrator.start(speak = options().narrate)
        replyJob = launchNow {
            var sawText = false
            try {
                reply.collect { delta ->
                    if (mine != epoch) return@collect
                    if (!sawText && delta.isNotBlank()) {
                        sawText = true
                        trace("hermes first_text elapsed_ms=${replyStarted.elapsedNow().inWholeMilliseconds}")
                    }
                    if (!rewrite && delta.isNotBlank()) stopHolding()
                    set(_state.value.copy(lastReplyText = _state.value.lastReplyText + delta))
                    if (!rewrite) enqueue(script.add(delta), mine)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mine != epoch) return@launchNow
                replyJob = null
                // Whatever was already queued is dropped: a failed turn should not
                // keep talking.
                launchNow {
                    stopQuietly()
                }
                fail(e)
                return@launchNow
            }
            if (mine != epoch) return@launchNow
            replyJob = null
            trace("hermes reply_finished has_text=$sawText elapsed_ms=${replyStarted.elapsedNow().inWholeMilliseconds}")
            if (rewrite && _state.value.lastReplyText.trim().isNotEmpty()) {
                voiceFinishedReply(userText, mine)
                return@launchNow
            }
            replyDone = true
            stopHolding()
            enqueue(script.flush() + listOfNotNull(script.notice()), mine)
            if (loopEpoch != mine && speakQueue.isEmpty()) finishTurn(mine)
        }
    }

    /** Speaks an answer worked out on the phone; Hermes is not involved. */
    private suspend fun answerLocally(answer: LocalAnswer, mine: Int) {
        val text: String
        try {
            text = answer()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (mine == epoch) fail(IllegalStateException("Could not answer that on the phone.", e))
            return
        }
        if (mine != epoch || disposed) return
        trace("local_answer finished")
        replyDone = true
        set(_state.value.copy(lastReplyText = text))
        enqueue(listOf(text), mine)
    }

    /**
     * Hermes has finished: have the on-device model write what to say, and
     * speak it sentence by sentence as it is written.
     */
    private fun voiceFinishedReply(userText: String, mine: Int) {
        trace("rewrite started")
        narrator.finishing("Putting it into words")
        fun done() {
            if (mine != epoch) return
            trace("rewrite finished")
            scriptJob = null
            replyDone = true
            stopHolding()
            if (loopEpoch != mine && speakQueue.isEmpty()) finishTurn(mine)
        }

        val sentences = voicer.script(userText = userText, reply = _state.value.lastReplyText)
        scriptJob = launchNow {
            try {
                sentences.collect { sentence ->
                    if (mine != epoch) return@collect
                    stopHolding()
                    enqueue(listOf(sentence), mine)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The voicer falls back by itself; an error here only means there
                // is nothing more to say.
                if (mine == epoch) trace("rewrite failed type=${e::class.simpleName}")
                done()
                return@launchNow
            }
            done()
        }
    }

    private fun enqueue(sentences: List<String>, mine: Int) {
        if (sentences.isEmpty()) return
        val before = speakQueue.size
        speakQueue.addAll(sentences)
        if (loopEpoch != mine) {
            launchNow { speakLoop(mine) }
            return
        }
        // The loop is already speaking: start preparing the new sentences the
        // voice can work ahead on, instead of waiting for the current one to end.
        val voice = tts
        if (playingEpoch == mine && voice is PrefetchingTextToSpeech) {
            for (i in before until minOf(speakQueue.size, voice.lookAhead)) {
                voice.prefetch(speakQueue[i])
            }
        }
    }

    private suspend fun speakLoop(mine: Int) {
        loopEpoch = mine
        try {
            val stopped = holdingStopped
            if (stopped != null) {
                stopped.await()
                if (mine != epoch) return
            }
            if (_state.value.phase != VoicePhase.speaking) {
                set(_state.value.copy(phase = VoicePhase.speaking))
            }
            while (mine == epoch && speakQueue.isNotEmpty()) {
                val sentence = speakQueue.removeFirst()
                val locale = options().locale
                val speaking = scope.async(start = CoroutineStart.UNDISPATCHED) {
                    runCatching { speak(sentence, kind = "reply", locale = locale) }
                }
                val voice = tts
                if (voice is PrefetchingTextToSpeech) {
                    for (next in speakQueue.take(voice.lookAhead)) voice.prefetch(next)
                }
                playingEpoch = mine
                try {
                    speaking.await().getOrThrow()
                } finally {
                    if (playingEpoch == mine) playingEpoch = null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (mine == epoch) {
                loopEpoch = null
                cancelReply()
                fail(e)
            }
            return
        } finally {
            if (loopEpoch == mine) loopEpoch = null
        }
        if (mine != epoch) return
        if (replyDone) {
            finishTurn(mine)
        }
        // Otherwise more text is still streaming; the next sentence restarts the
        // loop and the phase stays "speaking".
    }

    private fun finishTurn(mine: Int) {
        if (mine != epoch) return
        if (options().handsFree && !_state.value.muted) {
            trace("turn finished next=listening")
            launchNow { beginListening(clearTurn = false) }
        } else {
            trace("turn finished next=idle")
            epoch++
            set(_state.value.copy(phase = VoicePhase.idle, level = 0.0))
        }
    }

    // --------------------------------------------------------------- narration

    /** Speaks one holding line while thinking. Never fails the turn. */
    private fun speakHoldingLine(line: String) {
        if (disposed || _state.value.phase != VoicePhase.thinking) {
            narrator.lineFinished()
            return
        }
        val mine = epoch
        holdingSpeaking = true
        set(_state.value.copy(holdingLine = line))
        launchNow {
            try {
                speak(line, kind = "holding")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A holding line that cannot be spoken is simply skipped.
            }
            if (mine != epoch || disposed) return@launchNow
            holdingSpeaking = false
            if (_state.value.holdingLine.isNotEmpty()) {
                set(_state.value.copy(holdingLine = ""))
            }
            narrator.lineFinished()
        }
    }

    /**
     * The answer started (or the turn ended): no more holding lines, and cut
     * off the one being spoken.
     */
    private fun stopHolding() {
        if (!narrator.active && !holdingSpeaking) return
        narrator.stop()
        if (_state.value.holdingLine.isNotEmpty()) {
            set(_state.value.copy(holdingLine = ""))
        }
        if (holdingSpeaking) {
            holdingSpeaking = false
            val done = scope.async(start = CoroutineStart.UNDISPATCHED) { stopQuietly() }
            holdingStopped = done
            done.invokeOnCompletion {
                if (holdingStopped === done) holdingStopped = null
            }
        }
    }

    // ------------------------------------------------------------------ shared

    private suspend fun speak(text: String, kind: String, locale: String? = options().locale) {
        val started = timeSource.markNow()
        val speakingTurn = turn
        log("turn=$speakingTurn tts started kind=$kind engine=${tts.id}")
        try {
            tts.speak(text, locale)
            log("turn=$speakingTurn tts finished kind=$kind elapsed_ms=${started.elapsedNow().inWholeMilliseconds}")
        } catch (e: Exception) {
            log("turn=$speakingTurn tts ended kind=$kind type=${e::class.simpleName} elapsed_ms=${started.elapsedNow().inWholeMilliseconds}")
            throw e
        }
    }

    private fun warmUpVoicer() {
        launchNow { voicer.warmUp() }
    }

    private suspend fun stopQuietly() {
        try {
            tts.stop()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Best effort.
        }
    }

    private suspend fun cancelReply() {
        val job = replyJob
        replyJob = null
        job?.stopAndWait()
        try {
            cancelSend()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Best effort.
        }
    }

    /** Invalidate and stop everything in flight (listen, reply, speech). */
    private suspend fun interruptWork(): Int {
        val mine = ++epoch
        if (_state.value.replayingMessageId != null) set(_state.value.copy(replayingMessageId = null))
        narrator.stop()
        holdingSpeaking = false
        holdingStopped = null
        if (_state.value.holdingLine.isNotEmpty()) set(_state.value.copy(holdingLine = ""))
        val replyInFlight = replyJob != null
        speakQueue.clear()
        stopScript()
        // Silence first: a tap must stop the voice before anything slower.
        stopQuietly()
        stopListening()
        if (replyInFlight) cancelReply()
        return mine
    }

    /**
     * Stops the on-device model: the script being written, or a progress
     * update still being worded.
     */
    private fun stopScript() {
        val job = scriptJob
        scriptJob = null
        job?.cancel()
        launchNow { voicer.cancel() }
    }

    private fun fail(error: Throwable) {
        trace("failed phase=${_state.value.phase} type=${error::class.simpleName} cause=${error.cause?.let { it::class.simpleName }}")
        epoch++
        narrator.stop()
        stopScript()
        if (holdingSpeaking) {
            holdingSpeaking = false
            launchNow { stopQuietly() }
        }
        speakQueue.clear()
        set(
            _state.value.copy(
                phase = VoicePhase.idle,
                holdingLine = "",
                level = 0.0,
                partialTranscript = "",
                error = describeError(error),
                replayingMessageId = null,
            ),
        )
    }

    /** Cancels and waits, unless this is the job's own coroutine (it cannot wait for itself). */
    private suspend fun Job.stopAndWait() {
        cancel()
        if (currentCoroutineContext()[Job] !== this) join()
    }
}
