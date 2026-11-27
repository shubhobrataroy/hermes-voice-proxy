package dev.hermesvoice.voice.engines

import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.voice.PrefetchingTextToSpeech
import dev.hermesvoice.voice.SpeechEngineException
import dev.hermesvoice.voice.TextToSpeech
import dev.hermesvoice.voice.VoiceLanguages
import dev.hermesvoice.voice.audio.pcm16ToSamples
import dev.hermesvoice.voice.audio.wav
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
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
 * [scope] runs the look-ahead synthesis started by [prefetch].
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
) : TextToSpeech, PrefetchingTextToSpeech, VoiceLanguages {
    /** Bumped by [stop]; a sentence synthesized for an older value is dropped. */
    private var generation = 0

    private var prefetchedText: String? = null
    private var prefetched: Deferred<Result<SynthesizedAudio>>? = null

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

    override suspend fun speak(text: String, locale: String?) {
        if (text.isBlank()) return
        val mine = generation
        prepare()
        val audio: SynthesizedAudio
        try {
            val ready = if (prefetchedText == text) prefetched else null
            prefetchedText = null
            prefetched = null
            audio = ready?.await()?.getOrThrow() ?: synthesizer.synthesize(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw SpeechEngineException("Speech output failed: ${describe(e)}")
        }
        if (mine != generation || audio.samples.isEmpty()) return
        try {
            player.play(audio.samples, audio.sampleRate)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw SpeechEngineException("Speech output failed: ${describe(e)}")
        }
    }

    /** Synthesizes the next sentence while the current one plays. */
    override fun prefetch(text: String) {
        if (text.isBlank() || prefetchedText == text) return
        prefetchedText = text
        // Errors are surfaced when (and if) the sentence is actually spoken.
        prefetched = scope.async {
            try {
                Result.success(synthesizer.synthesize(text))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
        }
    }

    override suspend fun stop() {
        generation++
        prefetchedText = null
        prefetched = null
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
        prefetchedText = null
        prefetched = null
        synthesizer.forgetLoad()
    }

    override suspend fun dispose() = stop()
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
