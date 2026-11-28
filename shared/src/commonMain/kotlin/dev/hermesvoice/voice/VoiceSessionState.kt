package dev.hermesvoice.voice

import kotlinx.coroutines.flow.Flow

/*
 * The voice session state machine:
 *
 *     idle -> preparing -> listening -> thinking -> speaking -> (preparing | idle)
 *
 * with interrupt from thinking/speaking back to listening.
 */

enum class VoicePhase { idle, preparing, listening, thinking, speaking }

data class VoiceSessionState(
    val phase: VoicePhase = VoicePhase.idle,
    /** Microphone muted: the session never enters [VoicePhase.listening]. */
    val muted: Boolean = false,
    /** Mic loudness 0..1 while listening. */
    val level: Double = 0.0,
    /** What the recogniser has heard so far in the current utterance. */
    val partialTranscript: String = "",
    /** The last utterance sent to Hermes. */
    val lastUserText: String = "",
    /** Hermes's reply to it, as received so far. */
    val lastReplyText: String = "",
    /** What the agent is doing while [phase] is thinking. */
    val thinking: ThinkingView = ThinkingView(),
    /** The holding line being spoken right now ('' when none). */
    val holdingLine: String = "",
    /** Human-readable problem with the last turn; cleared on the next one. */
    val error: String? = null,
    /** The chat reply currently being replayed. */
    val replayingMessageId: String? = null,
) {
    val active: Boolean get() = phase != VoicePhase.idle
}

/**
 * Read at the moment they are needed, so settings changes apply to the
 * running session.
 */
data class VoiceSessionOptions(
    /** Listen again automatically after Hermes finishes speaking. */
    val handsFree: Boolean = true,
    /** BCP-47 tag or null for engine default. */
    val locale: String? = null,
    /**
     * In hands-free mode, how many times in a row to re-open the microphone
     * after hearing nothing before giving up and going idle.
     */
    val maxSilentRetries: Int = 2,
    /**
     * Speak short holding lines while Hermes works. The on-screen activity
     * is shown either way.
     */
    val narrate: Boolean = true,
)

/** Sends the user's words to Hermes and returns the reply as text deltas. */
typealias SendToHermes = (String) -> Flow<String>
