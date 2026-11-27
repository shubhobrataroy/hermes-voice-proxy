package dev.hermesvoice.platform

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import dev.hermesvoice.models.ModelRuntime
import dev.hermesvoice.voice.engines.SherpaBackend
import dev.hermesvoice.voice.engines.SynthesizedAudio
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * The sherpa-onnx models on one dedicated worker thread, so synthesis and
 * transcription never block the caller and calls never overlap. Models are
 * loaded from absolute file paths (no Android assets).
 */
class AndroidSherpaBackend : SherpaBackend {
    private val executor = Executors.newSingleThreadExecutor { task -> Thread(task, "sherpa-worker") }
    private val worker = executor.asCoroutineDispatcher()

    // Touched only on the worker thread.
    private var tts: OfflineTts? = null
    private var ttsSid = 0
    private var recognizer: OfflineRecognizer? = null

    override suspend fun loadTts(runtime: ModelRuntime, dir: String, params: Map<String, Any>) =
        withContext(worker) {
            freeTts()
            val sub = params["dir"]
            val base = if (sub == null) dir else join(dir, sub)
            ttsSid = (params["sid"] as? Number)?.toInt() ?: 0
            val model = if (runtime == ModelRuntime.sherpaKokoro) {
                OfflineTtsModelConfig(
                    kokoro = OfflineTtsKokoroModelConfig(
                        model = join(base, params["model"]),
                        voices = join(base, params["voices"]),
                        tokens = join(base, params["tokens"]),
                        dataDir = join(base, params["dataDir"]),
                        lexicon = params["lexicon"]?.let { join(base, it) } ?: "",
                    ),
                    numThreads = 4,
                )
            } else {
                OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = join(base, params["model"]),
                        tokens = join(base, params["tokens"]),
                        dataDir = join(base, params["dataDir"]),
                    ),
                    numThreads = 2,
                )
            }
            tts = OfflineTts(config = OfflineTtsConfig(model = model))
        }

    override suspend fun synthesize(text: String, speed: Double): SynthesizedAudio =
        withContext(worker) {
            val engine = tts ?: throw IllegalStateException("No voice is loaded.")
            val audio = engine.generate(text, ttsSid, speed.toFloat())
            SynthesizedAudio(audio.samples, audio.sampleRate)
        }

    override suspend fun unloadTts() = withContext(worker) { freeTts() }

    override suspend fun loadStt(runtime: ModelRuntime, dir: String, params: Map<String, Any>) =
        withContext(worker) {
            freeStt()
            recognizer = OfflineRecognizer(
                config = OfflineRecognizerConfig(
                    modelConfig = OfflineModelConfig(
                        moonshine = OfflineMoonshineModelConfig(
                            preprocessor = join(dir, params["preprocessor"]),
                            encoder = join(dir, params["encoder"]),
                            uncachedDecoder = join(dir, params["uncachedDecoder"]),
                            cachedDecoder = join(dir, params["cachedDecoder"]),
                        ),
                        tokens = join(dir, params["tokens"]),
                        numThreads = 2,
                    ),
                ),
            )
        }

    override suspend fun transcribe(pcm16: ByteArray, sampleRate: Int): String =
        withContext(worker) {
            val engine = recognizer ?: throw IllegalStateException("No recogniser is loaded.")
            val samples = pcm16ToFloats(pcm16)
            val stream = engine.createStream()
            try {
                stream.acceptWaveform(samples, sampleRate)
                engine.decode(stream)
                engine.getResult(stream).text
            } finally {
                stream.release()
            }
        }

    override suspend fun unloadStt() = withContext(worker) { freeStt() }

    /** Releases both models and shuts the worker thread down. */
    fun close() {
        executor.execute {
            freeTts()
            freeStt()
        }
        executor.shutdown()
    }

    private fun freeTts() {
        tts?.release()
        tts = null
    }

    private fun freeStt() {
        recognizer?.release()
        recognizer = null
    }

    private fun join(dir: String, name: Any?): String = "$dir/$name"
}

/** Little-endian PCM16 to floats in [-1, 1) (`sample / 32768`); a trailing odd byte is dropped. */
internal fun pcm16ToFloats(pcm16: ByteArray): FloatArray {
    val samples = FloatArray(pcm16.size / 2)
    for (i in samples.indices) {
        val value = (pcm16[i * 2].toInt() and 0xFF) or (pcm16[i * 2 + 1].toInt() shl 8)
        samples[i] = value.toShort() / 32768f
    }
    return samples
}
