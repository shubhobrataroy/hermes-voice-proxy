package dev.hermesvoice.hermes_voice_proxy

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import dev.sbr.transcriber.transcriptionPrompt
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Gemma on LiteRT-LM, as the phone's voice companion. One engine (the model
 * is 2.6 GB, so it is loaded once) does two jobs:
 *
 * - `transcribe`: one WAV phrase in, its text out, with the Transcription
 *   SDK's prompt for the chosen languages.
 * - `generate`: text in, text out, streamed back as `chunk` calls. Used for
 *   the spoken progress updates and for turning Hermes's reply into a script
 *   the voice can read.
 *
 * Only one of them runs at a time; a new `generate` cancels the one before.
 */
class GemmaChannel(messenger: BinaryMessenger, private val context: Context) : MethodChannel.MethodCallHandler {
    private val channel = MethodChannel(messenger, "hermes_voice/gemma")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutex = Mutex()
    private var engine: Engine? = null
    private var loadedPath: String? = null
    private var generation: Job? = null

    init { channel.setMethodCallHandler(this) }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "load" -> {
                val path = call.argument<String>("modelPath")
                if (path == null) { result.error("args", "modelPath is required", null); return }
                scope.launch {
                    try {
                        result.success(load(path))
                    } catch (e: Throwable) {
                        result.error("load", e.message ?: "Cannot load the model", null)
                    }
                }
            }
            "transcribe" -> {
                val wav = call.argument<ByteArray>("wav")
                val languages = (call.argument<List<String>>("languages") ?: listOf("en")).toSet()
                if (wav == null) { result.error("args", "wav is required", null); return }
                scope.launch {
                    try {
                        val contents = Contents.of(Content.Text(transcriptionPrompt(languages)), Content.AudioBytes(wav))
                        // The SDK's own sampling for transcription.
                        result.success(run(contents, 512, SamplerConfig(64, 0.95, 1.0)) {})
                    } catch (e: Throwable) {
                        result.error("transcribe", e.message ?: "Transcription failed", null)
                    }
                }
            }
            "generate" -> {
                val id = call.argument<Int>("id")
                val prompt = call.argument<String>("prompt")
                if (id == null || prompt.isNullOrBlank()) { result.error("args", "id and prompt are required", null); return }
                val system = call.argument<String>("system")
                val maxTokens = call.argument<Int>("maxTokens") ?: 256
                val temperature = call.argument<Double>("temperature") ?: 0.4
                // Gemma has no separate system turn; the SDK puts instructions
                // at the top of the user turn, and so does this.
                val text = listOfNotNull(system?.takeIf { it.isNotBlank() }, prompt).joinToString("\n\n")
                generation?.cancel()
                generation = scope.launch {
                    try {
                        run(Contents.of(text), maxTokens, SamplerConfig(40, 0.9, temperature)) { piece ->
                            withContext(Dispatchers.Main) {
                                channel.invokeMethod("chunk", mapOf("id" to id, "text" to piece))
                            }
                        }
                        result.success(null)
                    } catch (e: CancellationException) {
                        // Superseded or cancelled: the stream simply ends.
                        result.success(null)
                    } catch (e: Throwable) {
                        result.error("generate", e.message ?: "The model could not answer", null)
                    }
                }
            }
            "cancelGenerate" -> {
                generation?.cancel()
                result.success(null)
            }
            "unload" -> {
                generation?.cancel()
                scope.launch {
                    mutex.withLock {
                        withContext(Dispatchers.IO) { runCatching { engine?.close() } }
                        engine = null; loadedPath = null
                    }
                    result.success(null)
                }
            }
            else -> result.notImplemented()
        }
    }

    /** Loads the model on the GPU, or on the CPU when the GPU cannot take it. */
    private suspend fun load(path: String): String = mutex.withLock {
        if (engine != null && loadedPath == path) return@withLock "Ready"
        withContext(Dispatchers.Default) {
            runCatching { engine?.close() }
            engine = null; loadedPath = null
            val cache = File(context.cacheDir, "litertlm").apply { mkdirs() }
            var failure: Throwable? = null
            for (backend in listOf<Backend>(Backend.GPU(), Backend.CPU())) {
                var created: Engine? = null
                try {
                    created = Engine(
                        EngineConfig(
                            modelPath = path,
                            backend = backend,
                            audioBackend = Backend.CPU(),
                            maxNumTokens = 4096,
                            cacheDir = cache.absolutePath,
                        ),
                    )
                    created.initialize()
                    engine = created; loadedPath = path
                    return@withContext if (backend is Backend.GPU) "Ready · GPU" else "Ready · CPU (GPU unavailable)"
                } catch (e: CancellationException) {
                    runCatching { created?.close() }
                    throw e
                } catch (e: Throwable) {
                    runCatching { created?.close() }
                    failure?.let { e.addSuppressed(it) }
                    failure = e
                }
            }
            throw IllegalStateException(failure?.message ?: "No inference backend available", failure)
        }
    }

    /**
     * One exchange with the model in a fresh conversation. [onPiece] gets the
     * text as it is produced; the whole text is returned.
     */
    private suspend fun run(
        contents: Contents,
        maxTokens: Int,
        sampler: SamplerConfig,
        onPiece: suspend (String) -> Unit,
    ): String = mutex.withLock {
        val loaded = engine ?: throw IllegalStateException("Model is not loaded")
        withContext(Dispatchers.IO) {
            val config = ConversationConfig(
                samplerConfig = sampler,
                maxOutputToken = maxTokens,
                thinkingConfig = ThinkingConfig(false, 0),
            )
            loaded.createConversation(config).use { conversation ->
                val text = StringBuilder()
                try {
                    conversation.sendMessageAsync(contents).collect { message ->
                        val piece = message.toString()
                        text.append(piece)
                        onPiece(piece)
                    }
                } catch (e: CancellationException) {
                    conversation.cancelProcess()
                    throw e
                }
                text.toString()
            }
        }
    }

    fun dispose() {
        channel.setMethodCallHandler(null)
        scope.cancel()
    }
}
