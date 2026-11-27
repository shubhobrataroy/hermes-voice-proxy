package dev.hermesvoice.voice.engines

import dev.hermesvoice.models.ModelRuntime

/**
 * The sherpa-onnx models (offline TTS and offline recogniser), owned off the
 * UI thread so synthesis and transcription never block it. A platform
 * implements this on top of the sherpa-onnx bindings; one instance serves the
 * whole app, with at most one voice and one recogniser loaded at a time.
 *
 * Every operation runs in order on the implementation's own worker. Failures
 * are thrown as exceptions whose `message` is shown to the user (the engines
 * wrap them in `SpeechEngineException`).
 *
 * # Paths
 *
 * A model's files are named by [dev.hermesvoice.models.ModelSpec.params]
 * relative to the folder the model manager installed it in. Every path is
 * built by joining with a single `/`: `"$dir/$name"` (no normalisation, and
 * `dir` is the absolute installed folder passed to [loadTts] / [loadStt]).
 *
 * # `loadTts` params
 *
 * Any previously loaded voice is freed first. Keys (all values are `String`
 * except `sid`, which is an `Int`):
 *
 * * `dir` (optional): a sub-folder of the installed folder; when present,
 *   the base folder for every file below is the installed folder joined
 *   with this sub-folder, instead of the installed folder itself.
 * * `sid` (optional `Int`, default 0): speaker id used for every later
 *   [synthesize] call.
 *
 * For [ModelRuntime.sherpaKokoro] (Kokoro model config, 4 threads):
 *
 * * `model`, `voices`, `tokens`, `dataDir`: required file/folder names.
 * * `lexicon`: optional; when absent the lexicon is the empty string.
 *
 * For every other runtime, in practice [ModelRuntime.sherpaPiper] (VITS model
 * config, 2 threads):
 *
 * * `model`, `tokens`, `dataDir`: required file/folder names.
 *
 * # `loadStt` params
 *
 * Any previously loaded recogniser is freed first. The runtime is not
 * consulted: the recogniser is always built with the Moonshine layout (2
 * threads). The `dir` and `sid` keys are NOT applied here; files are joined
 * onto the installed folder directly. Keys, all required file names:
 *
 * * `preprocessor`, `encoder`, `uncachedDecoder`, `cachedDecoder`, `tokens`.
 *
 * # Synthesis and transcription
 *
 * * [synthesize] generates with the loaded voice, the `sid` from the load
 *   params and the given [speed]; it throws with message "No voice is loaded."
 *   when no voice is loaded.
 * * [transcribe] converts the little-endian PCM16 to floats (`sample / 32768.0`),
 *   feeds one stream at [sampleRate], decodes it and returns the result text;
 *   it throws with message "No recogniser is loaded." when none is loaded.
 */
interface SherpaBackend {
    /** Loads a voice. [dir] is the installed model folder. */
    suspend fun loadTts(runtime: ModelRuntime, dir: String, params: Map<String, Any>)

    suspend fun synthesize(text: String, speed: Double = 1.0): SynthesizedAudio

    suspend fun unloadTts()

    /** Loads a recogniser. [dir] is the installed model folder. */
    suspend fun loadStt(runtime: ModelRuntime, dir: String, params: Map<String, Any>)

    /** [pcm16] is little-endian mono PCM16. */
    suspend fun transcribe(pcm16: ByteArray, sampleRate: Int): String

    suspend fun unloadStt()
}

/** Backend for platforms with no sherpa-onnx build: everything is unsupported. */
object UnsupportedSherpaBackend : SherpaBackend {
    private fun unsupported(): Nothing = throw UnsupportedOperationException("This model is not available on this platform.")

    override suspend fun loadTts(runtime: ModelRuntime, dir: String, params: Map<String, Any>) = unsupported()

    override suspend fun synthesize(text: String, speed: Double): SynthesizedAudio = unsupported()

    override suspend fun unloadTts() = unsupported()

    override suspend fun loadStt(runtime: ModelRuntime, dir: String, params: Map<String, Any>) = unsupported()

    override suspend fun transcribe(pcm16: ByteArray, sampleRate: Int): String = unsupported()

    override suspend fun unloadStt() = unsupported()
}
