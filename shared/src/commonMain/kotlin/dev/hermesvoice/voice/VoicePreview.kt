package dev.hermesvoice.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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
data class VoicePreviewState(
    /** The voice speaking the preview line right now, or null. */
    val playing: VoicePick? = null,
    /** The voice whose last preview failed, with [error] saying why. */
    val failed: VoicePick? = null,
    val error: String? = null,
    /** Milliseconds to first sound of the last finished LFM3 preview, else null. */
    val lfm3FirstSoundMs: Double? = null,
)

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
 * running), so a preview never talks over a session. After an [PreviewEngine.owned] engine
 * is disposed, [afterOwned] runs (the voice in use reloads its model, which the preview may
 * have replaced in a shared backend). [firstSoundMs] reads the time to first sound from an
 * engine that reports it (LFM3 Omni).
 *
 * Like the voice session, this assumes a single-threaded [scope].
 */
class VoicePreview(
    private val engineFor: (String?) -> PreviewEngine,
    private val busy: () -> Boolean,
    private val scope: CoroutineScope,
    private val afterOwned: () -> Unit = {},
    private val firstSoundMs: (TextToSpeech) -> Double? = { null },
    private val line: String = PREVIEW_LINE,
) {
    private val _state = MutableStateFlow(VoicePreviewState())
    val state: StateFlow<VoicePreviewState> = _state.asStateFlow()

    private var current: PreviewEngine? = null
    private var job: Job? = null

    /** True while previews are not allowed (a voice session is running). */
    val blocked: Boolean get() = busy()

    /** Plays the preview line with [pick], stopping any preview already playing. */
    fun play(pick: VoicePick) {
        stop()
        if (busy()) return
        val engine = try {
            engineFor(pick.modelId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = VoicePreviewState(failed = pick, error = describeVoiceError(e))
            return
        }
        current = engine
        _state.value = VoicePreviewState(playing = pick, lfm3FirstSoundMs = _state.value.lfm3FirstSoundMs)
        job = scope.launch {
            var error: String? = null
            var ms: Double? = null
            try {
                engine.tts.speak(line, null)
                ms = firstSoundMs(engine.tts)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = describeVoiceError(e)
            } finally {
                withContext(NonCancellable) { release(engine) }
            }
            if (current === engine) {
                current = null
                job = null
                _state.value = VoicePreviewState(
                    failed = if (error != null) pick else null,
                    error = error,
                    lfm3FirstSoundMs = ms ?: _state.value.lfm3FirstSoundMs,
                )
            }
        }
    }

    /** Stops the preview that is playing, if any. */
    fun stop() {
        val engine = current ?: return
        val playing = job
        current = null
        job = null
        _state.value = _state.value.copy(playing = null)
        scope.launch {
            try {
                engine.tts.stop()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best effort: the job is cancelled below anyway.
            }
            playing?.cancel()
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
