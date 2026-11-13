package dev.hermesvoice.gemma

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
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Gemma on LiteRT-LM, as the phone's voice companion. One engine (the model
 * is 2.6 GB, so it is loaded once) does two jobs:
 *
 * - [transcribe]: one WAV phrase in, its text out, with the Transcription
 *   SDK's prompt for the chosen languages.
 * - [generate]: text in, text out, streamed as deltas. Used for the spoken
 *   progress updates and for turning Hermes's reply into a script the voice
 *   can read.
 *
 * Only one of them runs at a time; a new [generate] ends the one before.
 *
 * Threading: every call is a suspend function (or a cold flow) that is safe to call from any
 * dispatcher. Model loading runs on [Dispatchers.Default]; inference runs on [Dispatchers.IO].
 * Engine access is serialised by one mutex, so a call made while another is running waits for it.
 */
class GemmaEngine(private val context: Context) {
    private val mutex = Mutex()
    private var engine: Engine? = null
    private var loadedPath: String? = null

    /** The generation that is running (or waiting for the engine); a newer one or a cancel ends it. */
    private class Generation { val ended = CompletableDeferred<Unit>() }
    private val lock = Any()
    private var generation: Generation? = null

    /**
     * Loads the model at [modelPath] on the GPU, or on the CPU when the GPU cannot take it.
     * Does nothing when that model is already loaded.
     */
    suspend fun load(modelPath: String) {
        try {
            loadEngine(modelPath)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw if (e.message != null) e else IllegalStateException("Cannot load the model", e)
        }
    }

    /** Unloads the model; any generation in progress is cancelled first. */
    suspend fun unload() {
        cancelGenerate()
        mutex.withLock {
            withContext(Dispatchers.IO) { runCatching { engine?.close() } }
            engine = null; loadedPath = null
        }
    }

    /**
     * Transcribes one WAV phrase, using the Transcription SDK's prompt for [languages].
     * Fails with "Model is not loaded" before [load].
     */
    suspend fun transcribe(wav: ByteArray, languages: List<String>): String {
        try {
            val contents = Contents.of(Content.Text(transcriptionPrompt(languages.toSet())), Content.AudioBytes(wav))
            // The SDK's own sampling for transcription.
            return run(contents, 512, SamplerConfig(64, 0.95, 1.0)) {}
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw if (e.message != null) e else IllegalStateException("Transcription failed", e)
        }
    }

    /**
     * Text generation as deltas (cold: the model runs while the flow is collected). Cancelling
     * the collection stops the generation. Starting another generation, or [cancelGenerate],
     * ends this one: its flow simply completes. Fails with "The model could not answer" (or the
     * model's own message) when generation breaks.
     */
    fun generate(system: String?, prompt: String, maxTokens: Int, temperature: Double): Flow<String> = channelFlow {
        if (prompt.isBlank()) throw IllegalArgumentException("prompt is required")
        // Gemma has no separate system turn; the SDK puts instructions
        // at the top of the user turn, and so does this.
        val text = listOfNotNull(system?.takeIf { it.isNotBlank() }, prompt).joinToString("\n\n")
        val mine = Generation()
        synchronized(lock) {
            generation?.ended?.complete(Unit)
            generation = mine
        }
        try {
            val worker = launch {
                try {
                    run(Contents.of(text), maxTokens, SamplerConfig(40, 0.9, temperature)) { piece ->
                        if (piece.isNotEmpty()) send(piece)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    throw if (e.message != null) e else IllegalStateException("The model could not answer", e)
                }
            }
            mine.ended.invokeOnCompletion { worker.cancel() }
            // Superseded or cancelled: the worker is cancelled and the stream simply ends.
            worker.join()
        } finally {
            synchronized(lock) { if (generation === mine) generation = null }
        }
    }

    /** Ends the generation in progress, if any; its flow completes. */
    suspend fun cancelGenerate() {
        synchronized(lock) { generation?.ended?.complete(Unit) }
    }

    private suspend fun loadEngine(path: String): Unit = mutex.withLock {
        if (engine != null && loadedPath == path) return@withLock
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
                    return@withContext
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
}
