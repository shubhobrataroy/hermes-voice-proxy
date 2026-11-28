package dev.hermesvoice.lfm3

import android.content.Context
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** What loading LFM3 Omni reported. [json] is the engine's whole load record (times, accelerators). */
data class Lfm3LoadRecord(
    /** Where the depth decoder runs (`gpu16` or `cpu`), empty when speech was not loaded. */
    val depthAccel: String,
    /** Milliseconds this load call took. */
    val callMs: Double,
    val json: String,
)

/** The text of one recognised phrase and the engine's timings for it (milliseconds). */
data class Lfm3Transcription(
    val text: String,
    val audioS: Double,
    val encodeMs: Double,
    val audioTokens: Int,
    val promptTokens: Int,
    val prefillMs: Double,
    val decodeMs: Double,
    val textTokens: Int,
    val totalMs: Double,
    val json: String,
)

/**
 * Timings of one spoken (or silently made) sentence. Fields the engine did not report are 0
 * (or -1 where -1 means "not measured").
 */
data class Lfm3SpeechStats(
    /** True when [Lfm3Bridge.stop] ended the sentence before it finished. */
    val cancelled: Boolean,
    val depthAccel: String,
    val chars: Int,
    val promptTokens: Int,
    val frames: Int,
    val audioS: Double,
    val wallMs: Double,
    val prefillMs: Double,
    val firstPcmMs: Double,
    /** Seconds of compute per second of speech; -1 when not measured. */
    val rtf: Double,
    val depthMsPerFrame: Double,
    val lmMsPerFrame: Double,
    val finished: Boolean,
    val stopped: Boolean,
    /** Seconds of speech held back before playback started. */
    val heldS: Double,
    val playedS: Double,
    val firstSoundMs: Double,
    val underruns: Int,
    val json: String,
)

/** One depth decoder placement in a [Lfm3Benchmark]: its measurement, or why it could not be measured. */
data class Lfm3PlacementResult(val stats: Lfm3SpeechStats?, val error: String?)

/** Both depth decoder placements measured; [chosen] (`gpu16` or `cpu`) stays loaded. */
data class Lfm3Benchmark(
    val chosen: String,
    /** Keyed `gpu16` / `cpu`. */
    val placements: Map<String, Lfm3PlacementResult>,
    val json: String,
)

/** How fast this phone makes LFM3 speech, as last measured. */
data class Lfm3Speed(val rtf: Double, val depthAccel: String) {
    /** Above 1 the phone cannot keep up and playback is held back before each sentence. */
    val keepsUp: Boolean get() = rtf < 1.0
}

/**
 * LFM3 Omni for the app: recognition and speech on LiteRT graphs ([Lfm3Service]).
 *
 * Every suspending call runs its blocking engine work on [io] (the engine itself serialises on
 * its own thread). Cancelling the caller of [speak] or [transcribe] does not interrupt the
 * engine; call [stop] to end speech early. Failures are thrown with the engine's message.
 */
class Lfm3Bridge(
    @Suppress("unused") private val context: Context,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    @Volatile private var workDir: File? = null

    /**
     * Loads the engine from [bundlePath] (the `.litertlm` bundle) with its working folder
     * [workDir]; [speechDir] adds the voice, [recognition] adds recognition. Loading the voice
     * for the first time measures GPU and CPU on phones with enough memory; smaller phones use CPU.
     */
    suspend fun load(
        bundlePath: String,
        workDir: String,
        speechDir: String? = null,
        recognition: Boolean = false,
    ): Lfm3LoadRecord {
        this.workDir = File(workDir)
        return withContext(io) {
            Lfm3Service.load(File(bundlePath), File(workDir), speechDir?.let(::File), recognition).toLoadRecord()
        }
    }

    /**
     * Recognises one phrase of 16-bit little-endian mono PCM at [sampleRate]. [system] is the
     * recognition prompt. Fails with "LFM3 Omni is not loaded." before [load].
     */
    suspend fun transcribe(
        pcm16le: ByteArray,
        sampleRate: Int = 16000,
        system: String = Lfm3Engine.ASR_SYSTEM,
    ): Lfm3Transcription = withContext(io) {
        Lfm3Service.transcribe(pcm16le, sampleRate, system).toTranscription()
    }

    /**
     * Speaks [text] and returns its timings when the last sample has played, or as soon as
     * [stop] is called (then [Lfm3SpeechStats.cancelled] is true). [silent] makes the speech
     * without playing it.
     */
    suspend fun speak(
        text: String,
        system: String = Lfm3Engine.TTS_SYSTEM,
        silent: Boolean = false,
        onPlaybackStarted: (() -> Unit)? = null,
    ): Lfm3SpeechStats = withContext(io) {
        Lfm3Service.speak(text, system, workDir, silent, onPlaybackStarted).toSpeechStats()
    }

    /** Starts making [text] now so that a later [speak] of the same text starts sooner. Returns at once. */
    fun prefetch(text: String, system: String = Lfm3Engine.TTS_SYSTEM) {
        Lfm3Service.prefetch(text, system, workDir)
    }

    /** Stops the sentence being spoken and drops everything prefetched. Returns at once; the pending [speak] completes. */
    fun stop() {
        Lfm3Service.stop()
    }

    /**
     * Measures safe depth decoder placements with a silent sentence and keeps the faster one.
     * Fails with "LFM3 Omni is not loaded" before [load].
     */
    suspend fun benchmark(text: String = Lfm3Service.CALIBRATION_TEXT): Lfm3Benchmark {
        val work = workDir ?: throw IllegalStateException("LFM3 Omni is not loaded")
        return withContext(io) { Lfm3Service.benchmark(text, work).toBenchmark() }
    }

    /** The last measured speech speed in [workDir], or null when nothing has been measured there. */
    fun speed(workDir: String): Lfm3Speed? {
        val json = Lfm3Service.speed(File(workDir)) ?: return null
        val rtf = json.optDouble("rtf", Double.NaN)
        if (rtf.isNaN() || rtf <= 0) return null
        return Lfm3Speed(rtf, json.optString("depth_accel", ""))
    }

    /** Unloads the engine (and stops any speech). */
    suspend fun unload() {
        withContext(io) { Lfm3Service.unload() }
    }

    /** Stops any speech; call when the bridge is no longer used. The engine stays loaded. */
    fun dispose() {
        Lfm3Service.stop()
    }
}

private fun JSONObject.toLoadRecord() = Lfm3LoadRecord(
    depthAccel = optString("depth_accel", ""),
    callMs = optDouble("call_ms", 0.0),
    json = toString(),
)

private fun JSONObject.toTranscription() = Lfm3Transcription(
    text = optString("text", ""),
    audioS = optDouble("audio_s", 0.0),
    encodeMs = optDouble("encode_ms", 0.0),
    audioTokens = optInt("audio_tokens", 0),
    promptTokens = optInt("prompt_tokens", 0),
    prefillMs = optDouble("prefill_ms", 0.0),
    decodeMs = optDouble("decode_ms", 0.0),
    textTokens = optInt("text_tokens", 0),
    totalMs = optDouble("total_ms", 0.0),
    json = toString(),
)

private fun JSONObject.toSpeechStats() = Lfm3SpeechStats(
    cancelled = optBoolean("cancelled", false),
    depthAccel = optString("depth_accel", ""),
    chars = optInt("chars", 0),
    promptTokens = optInt("prompt_tokens", 0),
    frames = optInt("frames", 0),
    audioS = optDouble("audio_s", 0.0),
    wallMs = optDouble("wall_ms", 0.0),
    prefillMs = optDouble("prefill_ms", 0.0),
    firstPcmMs = optDouble("first_pcm_ms", -1.0),
    rtf = optDouble("rtf", -1.0),
    depthMsPerFrame = optDouble("depth_ms_per_frame", -1.0),
    lmMsPerFrame = optDouble("lm_ms_per_frame", -1.0),
    finished = optBoolean("finished", false),
    stopped = optBoolean("stopped", false),
    heldS = optDouble("held_s", 0.0),
    playedS = optDouble("played_s", 0.0),
    firstSoundMs = optDouble("first_sound_ms", -1.0),
    underruns = optInt("underruns", 0),
    json = toString(),
)

private fun JSONObject.toBenchmark(): Lfm3Benchmark {
    val placements = LinkedHashMap<String, Lfm3PlacementResult>()
    for (name in keys()) {
        if (name == "chosen") continue
        val entry = optJSONObject(name) ?: continue
        placements[name] = if (entry.has("error")) {
            Lfm3PlacementResult(null, entry.optString("error"))
        } else {
            Lfm3PlacementResult(entry.toSpeechStats(), null)
        }
    }
    return Lfm3Benchmark(optString("chosen", ""), placements, toString())
}
