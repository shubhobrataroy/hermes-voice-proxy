package dev.hermesvoice.voice.engines

import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.voice.PrefetchingTextToSpeech
import dev.hermesvoice.voice.SpeechEngineException
import dev.hermesvoice.voice.TextToSpeech
import kotlinx.coroutines.CancellationException

/*
 * LFM3 Omni on the phone: one native engine (LiteRT graphs, Android) that
 * both listens and speaks. Recognition is fed by the app's phrase
 * segmentation like every other model; speech is streamed by the native
 * side, which plays audio while the rest of the sentence is still being
 * made.
 */

/**
 * The native LFM3 Omni engine on one platform. Failures are thrown as
 * exceptions whose `message` is shown to the user; a platform without the
 * engine throws [UnsupportedOperationException].
 *
 * The records returned by [load], [transcribe], [speak] and [benchmark] are
 * the engine's own timing records, keyed with the engine's snake_case names
 * (`first_sound_ms`, `depth_accel`, `cancelled`, ...); the engines keep and
 * expose them as they are.
 */
interface Lfm3Backend {
    /**
     * Loads the engine from the model [bundlePath] with scratch space
     * [workDir]. [speechDir] is the voice entry's folder (null for
     * recognition only); [recognition] says which half is wanted. Returns the
     * load record (times, where the depth decoder runs).
     */
    suspend fun load(
        bundlePath: String,
        workDir: String,
        speechDir: String?,
        recognition: Boolean,
    ): Map<String, Any?>

    /**
     * Transcribes little-endian mono PCM16 at [sampleRate] with the system
     * prompt [system]. The record carries the transcript under `text`, plus
     * timings.
     */
    suspend fun transcribe(pcm16: ByteArray, sampleRate: Int, system: String): Map<String, Any?>

    /**
     * Speaks [text], playing it while it is made, and returns when it ended or
     * was stopped. The record has `cancelled = true` when [stop] ended it.
     */
    suspend fun speak(text: String): Map<String, Any?>

    /** Reports the first audio played when the backend supports playback notifications. */
    suspend fun speak(text: String, onPlaybackStarted: (() -> Unit)?): Map<String, Any?> = speak(text)

    /** Starts preparing [text] for the next [speak]. A hint: must not block or throw. */
    fun prefetch(text: String)

    /** Stops the sentence mid-word; the pending [speak] returns. */
    suspend fun stop()

    /**
     * Measures the depth decoder on the GPU and on the CPU with a silent
     * sentence (the engine's own calibration text when [text] is null) and
     * keeps the faster one. The record has one entry per placement, keyed
     * `gpu16` / `cpu`, plus `chosen`.
     */
    suspend fun benchmark(text: String?): Map<String, Any?>

    /** The speed last measured in [workDir], or null when none was. */
    suspend fun speed(workDir: String): Lfm3Speed?
}

/** Backend for platforms without LFM3 Omni: everything is unsupported. */
object UnsupportedLfm3Backend : Lfm3Backend {
    private fun unsupported(): Nothing = throw UnsupportedOperationException("LFM3 Omni only runs on Android.")

    override suspend fun load(bundlePath: String, workDir: String, speechDir: String?, recognition: Boolean): Map<String, Any?> =
        unsupported()

    override suspend fun transcribe(pcm16: ByteArray, sampleRate: Int, system: String): Map<String, Any?> = unsupported()

    override suspend fun speak(text: String): Map<String, Any?> = unsupported()

    override fun prefetch(text: String) = unsupported()

    override suspend fun stop() = unsupported()

    override suspend fun benchmark(text: String?): Map<String, Any?> = unsupported()

    override suspend fun speed(workDir: String): Lfm3Speed? = unsupported()
}

/** Where the engine's files are. */
class Lfm3Paths(
    val bundle: String,
    val workDir: String,
    val voiceDir: String? = null,
) {
    companion object {
        /**
         * From the recognition entry's spec and folder, plus the voice entry's
         * folder when it is installed.
         */
        fun of(base: ModelSpec, baseDir: String, voiceDir: String? = null): Lfm3Paths = Lfm3Paths(
            bundle = "$baseDir/${base.params["model"]}",
            workDir = "$baseDir/${base.params["work"] ?: "work"}",
            voiceDir = voiceDir,
        )
    }
}

/** Runs [call], turning a backend failure into a [SpeechEngineException]. */
private suspend fun <T> guard(what: String, call: suspend () -> T): T {
    try {
        return call()
    } catch (e: CancellationException) {
        throw e
    } catch (e: UnsupportedOperationException) {
        throw SpeechEngineException("LFM3 Omni only runs on Android.")
    } catch (e: Throwable) {
        throw SpeechEngineException(e.message ?: "$what failed.")
    }
}

/** How fast this phone makes LFM3 speech, as last measured. */
data class Lfm3Speed(
    /**
     * Seconds of compute per second of speech. Above 1 the phone cannot keep
     * up and playback is held back before each sentence.
     */
    val rtf: Double,
    /** Where the depth decoder runs: `gpu16` or `cpu`. */
    val depthAccel: String,
) {
    val keepsUp: Boolean get() = rtf < 1.0

    companion object {
        /** Null when nothing has been measured on this phone yet. */
        suspend fun read(backend: Lfm3Backend, workDir: String): Lfm3Speed? {
            return try {
                val speed = backend.speed(workDir) ?: return null
                if (speed.rtf.isNaN() || speed.rtf <= 0) return null
                speed
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
    }
}

/**
 * The system prompt for recognition. The model card documents English
 * only; another spoken language is passed through as asked, untested.
 */
fun lfm3AsrPrompt(locale: String?): String {
    val code = locale?.split('-', '_')?.first()?.lowercase()
    val names = mapOf(
        "bn" to "Bengali",
        "hi" to "Hindi",
        "es" to "Spanish",
        "fr" to "French",
        "de" to "German",
        "ja" to "Japanese",
        "ko" to "Korean",
        "zh" to "Chinese",
        "ar" to "Arabic",
    )
    return "Perform ASR in ${names[code] ?: "English"}."
}

class Lfm3Transcriber(
    private val spec: ModelSpec,
    val paths: Lfm3Paths,
    private val backend: Lfm3Backend,
) : Transcriber {
    private val loaded = LoadOnce()

    override val id: String get() = spec.id

    override val label: String get() = spec.name

    /** Timings of the last [transcribe] (milliseconds, from the native side). */
    var lastStats: Map<String, Any?> = emptyMap()
        private set

    override suspend fun load(): Boolean {
        loaded.ensure {
            guard("Loading ${spec.name}") {
                backend.load(paths.bundle, paths.workDir, null, true)
            }
        }
        return true
    }

    override suspend fun transcribe(pcm16: ByteArray, sampleRate: Int, locale: String?): String {
        load()
        lastStats = guard("Transcription") {
            backend.transcribe(pcm16, sampleRate, lfm3AsrPrompt(locale))
        }
        return "${lastStats["text"] ?: ""}"
    }

    /** The engine is shared with the voice; it stays loaded. */
    override suspend fun unload() {}
}

class Lfm3TextToSpeech(
    private val spec: ModelSpec,
    val paths: Lfm3Paths,
    private val backend: Lfm3Backend,
) : TextToSpeech, PrefetchingTextToSpeech {
    init {
        require(paths.voiceDir != null) { "The voice folder is required." }
    }

    private val loaded = LoadOnce()

    override val id: String get() = spec.id

    override val label: String get() = spec.name

    /** Timings of the last sentence spoken to the end. */
    var lastStats: Map<String, Any?> = emptyMap()
        private set

    /** What loading reported (times, where the depth decoder runs). */
    var loadRecord: Map<String, Any?> = emptyMap()
        private set

    override suspend fun prepare(): Boolean {
        loaded.ensure {
            loadRecord = guard("Loading ${spec.name}") {
                backend.load(paths.bundle, paths.workDir, paths.voiceDir, false)
            }
        }
        return true
    }

    override suspend fun speak(text: String, locale: String?) = speakAudio(text, null)

    override suspend fun speakPreview(text: String, onPlaybackStarted: () -> Unit) =
        speakAudio(text, onPlaybackStarted)

    private suspend fun speakAudio(text: String, onPlaybackStarted: (() -> Unit)?) {
        if (text.isBlank()) return
        prepare()
        val stats = guard("Speaking") { backend.speak(text, onPlaybackStarted) }
        if (stats["cancelled"] != true) lastStats = stats
    }

    override fun prefetch(text: String) {
        if (!loaded.started || text.isBlank()) return
        try {
            backend.prefetch(text)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // A hint only.
        }
    }

    /** Stops the sentence mid-word; the pending [speak] completes. */
    override suspend fun stop() {
        try {
            backend.stop()
        } catch (e: CancellationException) {
            throw e
        } catch (_: UnsupportedOperationException) {
            // Not on Android: nothing is playing.
        }
    }

    /**
     * Measures the depth decoder on the GPU and on the CPU with a silent
     * sentence and keeps the faster one. Returns both results, keyed
     * `gpu16` / `cpu`, plus `chosen`.
     */
    suspend fun benchmark(text: String? = null): Map<String, Any?> {
        prepare()
        return guard("Measuring") { backend.benchmark(text) }
    }

    override suspend fun dispose() = stop()
}
