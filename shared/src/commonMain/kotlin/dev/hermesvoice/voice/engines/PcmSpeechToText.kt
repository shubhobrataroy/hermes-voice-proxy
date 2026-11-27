package dev.hermesvoice.voice.engines

import dev.hermesvoice.voice.SpeechEngineException
import dev.hermesvoice.voice.SpeechToText
import dev.hermesvoice.voice.SttEvent
import dev.hermesvoice.voice.SttFinal
import dev.hermesvoice.voice.SttLevel
import dev.hermesvoice.voice.SttPartial
import dev.hermesvoice.voice.audio.MicSource
import dev.hermesvoice.voice.audio.PcmFramer
import dev.hermesvoice.voice.audio.PhraseSegmenter
import dev.hermesvoice.voice.audio.samplesToPcm16
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch

/**
 * Adapter that turns any "PCM in, text out" model into a [SpeechToText].
 * It owns microphone capture, phrase segmentation and end-of-turn detection,
 * and hands each finished phrase to a [Transcriber].
 *
 * How a turn is heard (the same recipe as the Transcription SDK, plus a
 * turn boundary on top):
 *
 * * [PhraseSegmenter] decides what is speech, using an adaptive noise floor,
 *   so steady hum and short clicks never open a phrase worth transcribing.
 * * A phrase closes after 700 ms of quiet and is transcribed straight away,
 *   in the background, while the microphone stays open.
 * * The turn only ends once [TurnConfig.endSilence] has passed since the
 *   last speech AND at least one phrase produced real words. A pause to
 *   think therefore does not cut the speaker off (they just start the next
 *   phrase), and a cough, a door or a keyboard never becomes a turn: it
 *   either has too little voiced audio or transcribes to nothing, and the
 *   engine simply keeps listening.
 *
 * All timing is counted in microphone samples, so it follows the audio, not
 * the wall clock. Like the rest of the voice pipeline the engine expects to
 * be driven from one dispatcher (the one that collects [listen]); a turn's
 * state is not synchronised.
 */
@OptIn(DelicateCoroutinesApi::class)
class PcmSpeechToText(
    private val mic: MicSource,
    private val transcriber: Transcriber,
    val turn: TurnConfig = TurnConfig(),
) : SpeechToText {
    private var current: Turn? = null

    override val id: String get() = transcriber.id

    override val label: String get() = transcriber.label

    override suspend fun prepare(): Boolean = transcriber.load()

    override fun listen(locale: String?): Flow<SttEvent> {
        current?.abortNow()
        val t = Turn(locale)
        current = t
        return t.events()
    }

    override suspend fun stop() {
        current?.finishNow()
    }

    override suspend fun cancel() {
        current?.abort()
        current = null
    }

    override suspend fun dispose() {
        cancel()
        transcriber.unload()
    }

    private inner class Turn(private val locale: String?) {
        private val segmenter: PhraseSegmenter
        private val framer: PcmFramer
        private val endSilence: Int
        private val noSpeech: Int
        private val maxTurn: Int

        init {
            val rate = mic.sampleRate
            val cfg = turn
            fun samples(d: Duration): Int = (rate * d.inWholeMilliseconds / 1000).toInt()
            segmenter = PhraseSegmenter(
                sampleRate = rate,
                silenceSamples = samples(cfg.phraseSilence),
                maxSamples = samples(cfg.maxPhrase),
                minSpeechSamples = samples(cfg.minSpeech),
            )
            framer = PcmFramer(frameSamples = rate / 50)
            endSilence = samples(cfg.endSilence)
            noSpeech = samples(cfg.noSpeechTimeout)
            maxTurn = samples(cfg.maxTurn)
        }

        private var out: SendChannel<SttEvent>? = null
        private var scope: CoroutineScope? = null
        private var micJob: Job? = null
        private var queue: Job? = null
        private val texts = ArrayList<String>()
        private var pending = 0
        private var quietSamples = 0
        private var turnSamples = 0
        private var turnOpen = false
        private var ended = false
        private var aborted = false

        private val closed: Boolean get() = out?.isClosedForSend ?: false

        fun events(): Flow<SttEvent> = callbackFlow {
            start(this)
            awaitClose { abortNow() }
        }.buffer(Channel.UNLIMITED)

        private fun start(producer: ProducerScope<SttEvent>) {
            out = producer.channel
            scope = producer
            if (aborted) {
                producer.channel.close()
                return
            }
            if (ended) {
                // Stopped before anyone listened: nothing was heard.
                producer.channel.trySend(SttFinal(texts.joinToString(" ")))
                producer.channel.close()
                return
            }
            micJob = producer.launch {
                try {
                    mic.open().collect { onAudio(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    fail(
                        if (e is SpeechEngineException) e
                        else SpeechEngineException("Microphone error: ${e.message ?: e}"),
                    )
                    return@launch
                }
                finishAsync()
            }
        }

        private fun onAudio(chunk: ByteArray) {
            if (ended) return
            for (frame in framer.add(chunk)) {
                if (ended) return
                val phrase = segmenter.accept(frame)
                if (segmenter.lastFrameWasSpeech) {
                    quietSamples = 0
                } else {
                    quietSamples += frame.size
                }
                if (turnOpen) turnSamples += frame.size
                if (!closed) {
                    out?.trySend(SttLevel((segmenter.level * 8).coerceIn(0.0, 1.0)))
                }
                if (phrase != null) transcribe(phrase)
                check()
            }
        }

        private fun transcribe(phrase: ShortArray) {
            turnOpen = true
            pending++
            val bytes = samplesToPcm16(phrase)
            val previous = queue
            queue = scope!!.launch {
                previous?.join()
                if (closed) return@launch
                try {
                    val raw = transcriber.transcribe(bytes, mic.sampleRate, locale)
                    val text = cleanTranscript(raw)
                    if (text.isNotEmpty() && !closed) {
                        texts.add(text)
                        out?.trySend(SttPartial(texts.joinToString(" ")))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    fail(
                        if (e is SpeechEngineException) e
                        else SpeechEngineException("Transcription failed: ${e.message ?: e}"),
                    )
                } finally {
                    pending--
                }
                if (pending == 0 && texts.isEmpty()) {
                    // Everything heard so far was noise: this is not a turn yet.
                    turnOpen = false
                    turnSamples = 0
                }
                check()
            }
        }

        /** Decides whether the turn is over. */
        private fun check() {
            if (ended || pending > 0 || segmenter.speaking) {
                if (!ended && turnOpen && turnSamples >= maxTurn) finishAsync()
                return
            }
            if (texts.isNotEmpty()) {
                if (quietSamples >= endSilence) finishAsync()
            } else if (quietSamples >= noSpeech) {
                finishAsync()
            }
        }

        /** First, synchronous half of ending the turn. False when already over. */
        private fun beginFinish(): Boolean {
            if (ended) return false
            ended = true
            val last = segmenter.flush()
            if (last != null) transcribe(last)
            return true
        }

        private suspend fun completeFinish() {
            release()
            queue?.join()
            val channel = out
            if (channel == null || channel.isClosedForSend) return
            channel.trySend(SttFinal(texts.joinToString(" ")))
            channel.close()
        }

        /** Ends the turn from inside the audio or transcription coroutines. */
        private fun finishAsync() {
            if (beginFinish()) scope!!.launch { completeFinish() }
        }

        /**
         * End of turn: close the open phrase, stop the mic, wait for the
         * transcriber, emit the final event.
         */
        suspend fun finishNow() {
            if (!beginFinish()) return
            if (scope == null) return
            completeFinish()
        }

        private fun fail(e: SpeechEngineException) {
            val channel = out
            if (channel == null || channel.isClosedForSend) return
            ended = true
            micJob?.cancel()
            micJob = null
            channel.close(e)
        }

        /** Stop without a result. */
        fun abortNow() {
            ended = true
            aborted = true
            micJob?.cancel()
            micJob = null
            out?.close()
        }

        suspend fun abort() {
            val job = micJob
            abortNow()
            job?.join()
        }

        private suspend fun release() {
            val job = micJob
            micJob = null
            job?.cancelAndJoin()
        }
    }
}

private val bracketed = Regex("""\[[^\]]*\]""")
private val parenthesised = Regex("""\([^)]*\)""")
private val specialToken = Regex("""<\|[^|]*\|>""")
private val musicMarks = Regex("""[♪♫*]""")
private val whitespaceRun = Regex("""[\s   -     　﻿]+""")
private val hasWord = Regex("""[\p{L}\p{N}]""")

/**
 * Removes non-speech annotations some models emit ("[BLANK_AUDIO]",
 * "(coughs)", "♪") and returns "" when no words are left.
 */
fun cleanTranscript(raw: String): String {
    var text = raw
        .replace(bracketed, " ")
        .replace(parenthesised, " ")
        .replace(specialToken, " ")
        .replace(musicMarks, " ")
        .replace(whitespaceRun, " ")
        .trim()
    if (!hasWord.containsMatchIn(text)) text = ""
    return text
}
