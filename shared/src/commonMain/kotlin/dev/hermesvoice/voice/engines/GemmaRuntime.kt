package dev.hermesvoice.voice.engines

import dev.hermesvoice.voice.SpeechEngineException
import dev.hermesvoice.voice.companion.CompanionException
import dev.hermesvoice.voice.companion.CompanionModel
import dev.hermesvoice.voice.companion.CompanionRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The native Gemma engine (LiteRT-LM through the Transcription SDK) on one
 * platform. Failures are thrown as exceptions whose `message` is shown to the
 * user; a platform without the engine throws [UnsupportedOperationException].
 */
interface GemmaBackend {
    /** Loads the model file at [modelPath]; a no-op when it is already loaded. */
    suspend fun load(modelPath: String)

    /** Frees the model. A no-op when none is loaded. */
    suspend fun unload()

    /** [wav] is a complete WAV file; [languages] are two-letter codes. */
    suspend fun transcribe(wav: ByteArray, languages: List<String>): String

    /**
     * Text generation as deltas (empty deltas may be skipped). The engine runs
     * one generation at a time: collecting a new flow ends the one before it
     * (that flow simply completes), and cancelling the collector stops the
     * generation.
     */
    fun generate(system: String?, prompt: String, maxTokens: Int, temperature: Double): Flow<String>

    /** Stops the generation in flight, if any; its flow completes. */
    suspend fun cancelGenerate()
}

/** Backend for platforms without Gemma: everything is unsupported. */
object UnsupportedGemmaBackend : GemmaBackend {
    private fun unsupported(): Nothing = throw UnsupportedOperationException("This model only runs on Android.")

    override suspend fun load(modelPath: String) = unsupported()

    override suspend fun unload() = unsupported()

    override suspend fun transcribe(wav: ByteArray, languages: List<String>): String = unsupported()

    override fun generate(system: String?, prompt: String, maxTokens: Int, temperature: Double): Flow<String> =
        unsupported()

    override suspend fun cancelGenerate() = unsupported()
}

/**
 * The one Gemma engine on the phone, shared by the recogniser and the voice
 * companion so the 2.6 GB model is loaded once.
 */
class GemmaRuntime(private val backend: GemmaBackend) {
    private val users = mutableSetOf<Any>()
    private val lock = Mutex()
    private var loadedPath: String? = null

    /** Loads the model at [modelPath] for [user] (once, however many users). */
    suspend fun acquire(user: Any, modelPath: String) {
        users.add(user)
        lock.withLock {
            if (loadedPath == modelPath) return
            loadedPath = null
            try {
                backend.load(modelPath)
                loadedPath = modelPath
            } catch (e: CancellationException) {
                throw e
            } catch (e: UnsupportedOperationException) {
                throw SpeechEngineException("This model only runs on Android.")
            } catch (e: Throwable) {
                throw SpeechEngineException(e.message ?: "Could not load the model.")
            }
        }
    }

    /** [user] no longer needs the model; it is unloaded when nobody does. */
    suspend fun release(user: Any) {
        if (!users.remove(user) || users.isNotEmpty()) return
        lock.withLock {
            loadedPath = null
            try {
                backend.unload()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Not loaded.
            }
        }
    }

    suspend fun transcribe(wav: ByteArray, languages: List<String>): String {
        try {
            return backend.transcribe(wav, languages)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw SpeechEngineException(e.message ?: "Transcription failed.")
        }
    }

    /**
     * Text generation as deltas. Starting one ends the one before it; errors
     * are thrown from the flow as [CompanionException].
     */
    fun generate(request: CompanionRequest): Flow<String> =
        backend.generate(request.system, request.prompt, request.maxTokens, request.temperature)
            .filter { it.isNotEmpty() }
            .catch { e ->
                if (e is CancellationException || e is CompanionException) throw e
                throw CompanionException(
                    if (e is UnsupportedOperationException) {
                        "This model only runs on Android."
                    } else {
                        e.message ?: "The model could not answer."
                    },
                )
            }

    suspend fun cancelGenerate() {
        try {
            backend.cancelGenerate()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Nothing was running.
        }
    }
}

/** Gemma as the voice companion: writes progress updates and spoken scripts. */
class GemmaCompanion(
    override val id: String,
    override val label: String,
    private val modelPath: String,
    private val runtime: GemmaRuntime,
) : CompanionModel {
    override suspend fun prepare(): Boolean {
        return try {
            runtime.acquire(this, modelPath)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    override fun generate(request: CompanionRequest): Flow<String> = runtime.generate(request)

    override suspend fun cancel() = runtime.cancelGenerate()

    override suspend fun dispose() = runtime.release(this)
}
