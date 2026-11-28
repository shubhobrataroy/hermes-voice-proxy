package dev.hermesvoice.voice

import kotlinx.coroutines.flow.Flow

/*
 * The two jobs every voice route does on the phone side: transcribe the
 * user, then voice Hermes's text. An ASR+TTS pair, an omni model (Gemma 3n,
 * LFM3 Omni) or the platform services all plug in behind these interfaces.
 */

/** Events from one listening attempt. */
sealed interface SttEvent

/** Microphone level, 0..1, for the visualiser. */
data class SttLevel(val level: Double) : SttEvent

/** Best guess so far; replaced by later partials. */
data class SttPartial(val text: String) : SttEvent

/**
 * The utterance ended (end-of-speech detected or [SpeechToText.stop] called)
 * and this is the transcript. Empty text means nothing intelligible was
 * heard. Always the last event of a listen stream.
 */
data class SttFinal(val text: String) : SttEvent

class SpeechEngineException(
    override val message: String,
    val permissionDenied: Boolean = false,
) : Exception(message) {
    override fun toString(): String = "SpeechEngineException: $message"
}

/**
 * Speech recognition for one utterance at a time.
 *
 * An engine may own the microphone itself (platform recogniser) or be fed
 * 16 kHz PCM by the audio pipeline (see `PcmSpeechToText`); callers cannot
 * tell the difference.
 */
interface SpeechToText {
    /** Stable id, e.g. `system`, `whisper-tiny`, `gemma-3n`. */
    val id: String

    /** Label for UI, e.g. "Android speech recognition". */
    val label: String

    /**
     * Loads models / asks for microphone permission. Returns false if the
     * engine cannot be used on this device. Safe to call repeatedly.
     */
    suspend fun prepare(): Boolean

    /**
     * Listens for a single utterance and detects its end.
     *
     * Emits [SttLevel] / [SttPartial] while the user talks and exactly one
     * [SttFinal] at the end, then completes. Failures are thrown from the flow
     * as [SpeechEngineException]. Cancelling the collector is equivalent to
     * [cancel].
     *
     * [locale] is a BCP-47 tag or null for the engine default / auto-detect.
     */
    fun listen(locale: String? = null): Flow<SttEvent>

    /** End the utterance now and deliver the final transcript. */
    suspend fun stop()

    /** Abort without a result. */
    suspend fun cancel()

    suspend fun dispose()
}

/** Speech synthesis, one chunk (normally a sentence) at a time. */
interface TextToSpeech {
    val id: String
    val label: String

    suspend fun prepare(): Boolean

    /**
     * Speaks [text] and returns when playback finished or [stop] was called.
     * Throws [SpeechEngineException] on failure.
     */
    suspend fun speak(text: String, locale: String? = null)

    /**
     * Speaks a preview and reports when playback starts. Engines without a playback-start
     * signal leave the preview in its preparing state until [speak] returns.
     * The callback may be called on the audio thread.
     */
    suspend fun speakPreview(text: String, onPlaybackStarted: () -> Unit) = speak(text)

    /** Stops playback immediately; any pending [speak] returns. */
    suspend fun stop()

    suspend fun dispose()
}

/**
 * Optional capability of a [TextToSpeech]: saying which languages it can
 * pronounce, so text in any other language is rewritten, routed to another
 * voice, or reported instead of being read as noise.
 */
interface VoiceLanguages {
    /**
     * Two-letter language codes (`en`, `bn`). Empty means "not known yet",
     * which callers treat as "anything".
     */
    val languages: Set<String>
}

/**
 * Optional capability of a [TextToSpeech]: start preparing a chunk that
 * will be spoken next, so there is no gap between sentences.
 */
interface PrefetchingTextToSpeech {
    /** Hint only; must never throw. */
    fun prefetch(text: String)

    /**
     * How many sentences after the one being spoken are worth prefetching.
     * One for a voice that drops anything further ahead (LFM3); more for a
     * voice that queues them and can work ahead of playback.
     */
    val lookAhead: Int get() = 1
}
