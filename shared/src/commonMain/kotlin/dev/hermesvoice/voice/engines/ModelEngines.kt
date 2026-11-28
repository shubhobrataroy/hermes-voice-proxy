package dev.hermesvoice.voice.engines

import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.voice.PrefetchingTextToSpeech
import dev.hermesvoice.voice.SpeechEngineException
import dev.hermesvoice.voice.TextToSpeech
import dev.hermesvoice.voice.VoiceLanguages
import dev.hermesvoice.voice.audio.pcm16ToSamples
import dev.hermesvoice.voice.audio.wav
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.sync.withLock

/*
 * Speech engines backed by downloaded models.
 */

/**
 * Runs a load step once. Callers that arrive while it runs wait for it; a
 * failed load is forgotten so the next call tries again.
 */
internal class LoadOnce {
    private val lock = Mutex()
    private var done = false

    /** True from the first [ensure] until [reset] or a failure. */
    var started = false
        private set

    suspend fun ensure(load: suspend () -> Unit) {
        started = true
        if (done) return
        lock.withLock {
            if (done) return
            try {
                load()
                done = true
            } catch (e: Throwable) {
                started = false
                throw e
            }
        }
    }

    fun reset() {
        done = false
        started = false
    }
}

internal fun describe(e: Throwable): String = e.message ?: e.toString()

/** [Synthesizer] backed by the sherpa-onnx [SherpaBackend]. */
class SherpaSynthesizer(
    private val spec: ModelSpec,
    private val dir: String,
    private val backend: SherpaBackend,
) : Synthesizer {
    private val loaded = LoadOnce()

    override suspend fun load() {
        loaded.ensure { backend.loadTts(spec.runtime, dir, spec.params) }
    }

    override suspend fun synthesize(text: String): SynthesizedAudio = backend.synthesize(text)

    override fun forgetLoad() = loaded.reset()
}

/**
 * A downloaded neural voice: synthesize a sentence, then play it.
 *
 * Synthesis works up to [lookAhead] sentences ahead of playback ([prefetch]),
 * on [scope]; the synthesizer runs one sentence at a time, in order.
 *
 * A voice that makes speech barely as fast as it speaks it (Kokoro on a
 * mid-range phone) would pause between sentences however early it starts.
 * Such a voice gets a head start: when it starts talking from silence, the
 * first sentence waits (at most [maxHeadStart]) for the next one to be ready,
 * so the pause comes before the first word instead of between sentences. A
 * fast voice (Piper) never waits.
 */
class NeuralTextToSpeech(
    override val id: String,
    override val label: String,
    private val synthesizer: Synthesizer,
    private val player: PcmPlayer,
    private val scope: CoroutineScope,
    /**
     * What the voice was trained on; text in anything else comes out as
     * silence or noise, so it is never sent here.
     */
    override val languages: Set<String> = emptySet(),
    private val timeSource: TimeSource = TimeSource.Monotonic,
    /** Above this many seconds of work per second of speech, a head start is given. */
    private val slowPace: Double = 0.75,
    private val maxHeadStart: Duration = 3.seconds,
) : TextToSpeech, PrefetchingTextToSpeech, VoiceLanguages {
    /** Bumped by [stop]; a sentence synthesized for an older value is dropped. */
    private var generation = 0

    /**
     * One sentence is made at a time, in the order asked for, so that [pace]
     * times the synthesis alone and not the wait for earlier sentences.
     */
    private val synthesizing = Mutex()

    /** Sentences being made ahead, in the order they will be spoken. */
    private val prefetched = LinkedHashMap<String, Deferred<Result<SynthesizedAudio>>>()

    /**
     * Seconds of synthesis per second of speech, smoothed over the last few
     * sentences; null until one has been made.
     */
    var pace: Double? = null
        private set

    /** When the last sentence finished playing; null before any and after [stop]. */
    private var quietSince: TimeMark? = null
    private var playing = false

    /** Completed by [stop], so a head start does not outlast it. */
    private var stopped = CompletableDeferred<Unit>()

    override val lookAhead: Int get() = 2

    override suspend fun prepare(): Boolean {
        try {
            synthesizer.load()
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw SpeechEngineException("Could not load the voice: ${describe(e)}")
        }
    }

    override suspend fun speak(text: String, locale: String?) = speakAudio(text, null)

    override suspend fun speakPreview(text: String, onPlaybackStarted: () -> Unit) =
        speakAudio(text, onPlaybackStarted)

    private suspend fun speakAudio(text: String, onPlaybackStarted: (() -> Unit)?) {
        if (text.isBlank()) return
        val mine = generation
        // Judged now: the time spent making this sentence is not a silence the
        // listener was already in when it was asked for.
        val fromSilence = !playing && quietSince.let { it == null || it.elapsedNow() >= resumeWithin }
        prepare()
        val audio: SynthesizedAudio
        try {
            val ready = takePrefetched(text)
            audio = ready?.await()?.getOrThrow() ?: synthesize(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw SpeechEngineException("Speech output failed: ${describe(e)}")
        }
        if (mine != generation || audio.samples.isEmpty()) return
        if (fromSilence) headStart()
        if (mine != generation) return
        playing = true
        try {
            onPlaybackStarted?.invoke()
            player.play(audio.samples, audio.sampleRate)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw SpeechEngineException("Speech output failed: ${describe(e)}")
        } finally {
            // A sentence cut off by [stop] does not carry on into the next one.
            if (mine == generation) {
                playing = false
                quietSince = timeSource.markNow()
            }
        }
    }

    /** Starts making [text] while earlier sentences play. */
    override fun prefetch(text: String) {
        if (text.isBlank() || prefetched.containsKey(text) || prefetched.size >= MAX_PREFETCHED) return
        // Errors are surfaced when (and if) the sentence is actually spoken.
        prefetched[text] = scope.async {
            try {
                // Loading first keeps this behind the sentence being spoken
                // while the voice is still loading, and out of the timing.
                prepare()
                Result.success(synthesize(text))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
        }
    }

    /**
     * The prefetched [text], if any. Sentences prefetched before it were
     * skipped and are dropped.
     */
    private fun takePrefetched(text: String): Deferred<Result<SynthesizedAudio>>? {
        if (!prefetched.containsKey(text)) return null
        val it = prefetched.entries.iterator()
        while (it.hasNext()) {
            val (key, job) = it.next()
            it.remove()
            if (key == text) return job
            job.cancel()
        }
        return null
    }

    /**
     * Waits for the next sentence before a slow voice starts talking from
     * silence. Nothing happens for a fast voice, or when no next sentence is
     * known yet.
     */
    private suspend fun headStart() {
        val current = pace ?: return
        if (current < slowPace) return
        val next = prefetched.values.firstOrNull() ?: return
        val stop = stopped
        withTimeoutOrNull(maxHeadStart) {
            select {
                next.onJoin { }
                stop.onAwait { }
            }
        }
    }

    private suspend fun synthesize(text: String): SynthesizedAudio = synthesizing.withLock {
        val started = timeSource.markNow()
        val audio = synthesizer.synthesize(text)
        if (audio.sampleRate > 0 && audio.samples.isNotEmpty()) {
            val spoken = audio.samples.size.toDouble() / audio.sampleRate
            val took = started.elapsedNow().toDouble(DurationUnit.SECONDS)
            val sample = took / spoken
            pace = pace?.let { it * 0.6 + sample * 0.4 } ?: sample
        }
        audio
    }

    override suspend fun stop() {
        generation++
        stopped.complete(Unit)
        stopped = CompletableDeferred()
        // Sentences still waiting to be made would only delay the next reply.
        prefetched.values.forEach { it.cancel() }
        prefetched.clear()
        playing = false
        quietSince = null
        try {
            player.stop()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Nothing was playing.
        }
    }

    /**
     * The shared backend holds one voice at a time; after another voice was
     * loaded there (a preview of a voice not in use), this one is loaded again
     * before it next speaks.
     */
    fun reloadBeforeNextSpeech() {
        prefetched.values.forEach { it.cancel() }
        prefetched.clear()
        synthesizer.forgetLoad()
    }

    override suspend fun dispose() = stop()

    private companion object {
        /** A sentence starting this soon after the last one ended continues the same speech. */
        val resumeWithin: Duration = 300.milliseconds

        /** Sentences made ahead at most; more is only wasted work if the user interrupts. */
        const val MAX_PREFETCHED = 3
    }
}

/** Moonshine (or another sherpa-onnx recogniser) as a [Transcriber]. */
class SherpaTranscriber(
    private val spec: ModelSpec,
    private val dir: String,
    private val backend: SherpaBackend,
) : Transcriber {
    private val loaded = LoadOnce()

    override val id: String get() = spec.id

    override val label: String get() = spec.name

    override suspend fun load(): Boolean {
        try {
            loaded.ensure { backend.loadStt(spec.runtime, dir, spec.params) }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            loaded.reset()
            throw SpeechEngineException("Could not load ${spec.name}: ${describe(e)}")
        }
    }

    override suspend fun transcribe(pcm16: ByteArray, sampleRate: Int, locale: String?): String =
        backend.transcribe(pcm16, sampleRate)

    override suspend fun unload() {
        loaded.reset()
        backend.unloadStt()
    }
}

/** Gemma on LiteRT-LM through the Transcription SDK (Android). */
class GemmaTranscriber(
    private val spec: ModelSpec,
    private val dir: String,
    private val runtime: GemmaRuntime,
) : Transcriber {
    override val id: String get() = spec.id

    override val label: String get() = spec.name

    override suspend fun load(): Boolean {
        runtime.acquire(this, modelPath(spec, dir))
        return true
    }

    override suspend fun transcribe(pcm16: ByteArray, sampleRate: Int, locale: String?): String {
        load()
        val samples = pcm16ToSamples(pcm16)
        return runtime.transcribe(wav(samples, sampleRate), languagesFor(locale))
    }

    /** The model stays loaded while the voice companion still uses it. */
    override suspend fun unload() = runtime.release(this)

    companion object {
        /** Languages the SDK's prompt understands. */
        val supported: Set<String> = setOf("bn", "en", "hi", "ur", "ar", "es", "fr", "de", "ja", "ko", "zh")

        /** With no spoken language chosen: Bangla and English (the SDK's home turf). */
        fun languagesFor(locale: String?): List<String> {
            val code = locale?.split('-', '_')?.first()?.lowercase()
            if (code == null || code !in supported) return listOf("bn", "en")
            return if (code == "en") listOf("en") else listOf(code, "en")
        }

        /** The model file inside an installed Gemma folder. */
        fun modelPath(spec: ModelSpec, dir: String): String = "$dir/${spec.params["model"]}"
    }
}
