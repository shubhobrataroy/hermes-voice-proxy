package dev.hermesvoice.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The line every voice preview speaks. */
const val PREVIEW_LINE = "Hello. This is how I will sound when I read replies to you."

/** A voice to choose or preview: a downloaded model, or the phone's own voice ([modelId] null). */
data class VoicePick(val modelId: String?)

/** What the voice picker shows about previews. */
enum class VoicePreviewPhase { loading, preparing, playing }

data class VoicePreviewState(
    val pick: VoicePick? = null,
    val phase: VoicePreviewPhase? = null,
    /** The voice whose last preview failed, with [error] saying why. */
    val failed: VoicePick? = null,
    val error: String? = null,
) {
    val playing: VoicePick? get() = pick.takeIf { phase == VoicePreviewPhase.playing }
}

/**
 * The engine a preview speaks with. [owned] engines were built for the preview and are
 * disposed after it; the voice in use and the phone's voice belong to someone else.
 */
class PreviewEngine(val tts: TextToSpeech, val owned: Boolean)

/**
 * Speaks [PREVIEW_LINE] with one voice at a time, so the user can hear a voice before
 * choosing it.
 *
 * [engineFor] gives the engine for a model id (null = phone voice). A new [play] stops the
 * one before; [stop] ends it at once. Nothing plays while [busy] (a voice session is
 * running), so a preview never talks over a session. [afterOwned] runs when an
 * [PreviewEngine.owned] engine is stopped or disposed (the voice in use reloads its model,
 * which the preview may have replaced in a shared backend).
 *
 * Like the voice session, this assumes a single-threaded [scope].
 */
class VoicePreview(
    private val engineFor: (String?) -> PreviewEngine,
    private val busy: () -> Boolean,
    private val scope: CoroutineScope,
    private val afterOwned: () -> Unit = {},
) {
    private val _state = MutableStateFlow(VoicePreviewState())
    val state: StateFlow<VoicePreviewState> = _state.asStateFlow()

    private class Request {
        var engine: PreviewEngine? = null
        lateinit var job: Job
    }

    private var current: Request? = null
    private var stopping: Job? = null

    /** Plays the preview line with [pick], stopping any preview already playing. */
    fun play(pick: VoicePick) {
        stop()
        if (busy()) return
        val previous = stopping
        val request = Request()
        current = request
        _state.value = VoicePreviewState(pick, VoicePreviewPhase.loading)
        request.job = scope.launch(start = CoroutineStart.LAZY) {
            var error: String? = null
            try {
                previous?.join()
                if (busy()) return@launch
                val engine = engineFor(pick.modelId)
                request.engine = engine
                if (!engine.tts.prepare()) {
                    throw SpeechEngineException("This voice is unavailable on this device.")
                }
                if (current !== request || busy()) return@launch
                _state.value = VoicePreviewState(pick, VoicePreviewPhase.preparing)
                engine.tts.speakPreview(PREVIEW_LINE) {
                    scope.launch {
                        if (current === request) {
                            _state.value = VoicePreviewState(pick, VoicePreviewPhase.playing)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = describeVoiceError(e)
            } finally {
                try {
                    withContext(NonCancellable) { request.engine?.let { release(it) } }
                } finally {
                    if (current === request) {
                        current = null
                        _state.value = VoicePreviewState(failed = pick.takeIf { error != null }, error = error)
                    }
                }
            }
        }
        request.job.start()
    }

    /** Stops the preview that is playing, if any, and forgets the last failure. */
    fun stop() {
        _state.value = VoicePreviewState()
        val request = current ?: return
        current = null
        val engine = request.engine
        if (engine == null) {
            request.job.cancel()
            return
        }
        // Now, not only on disposal: the job may still be inside a blocking model load, and
        // whatever speaks next must queue its own load behind that one.
        if (engine.owned) afterOwned()
        stopping = scope.launch {
            try {
                engine.tts.stop()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best effort: the job is cancelled below anyway.
            } finally {
                request.job.cancelAndJoin()
            }
        }
    }

    private suspend fun release(engine: PreviewEngine) {
        if (!engine.owned) return
        try {
            engine.tts.dispose()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best effort.
        }
        afterOwned()
    }
}
