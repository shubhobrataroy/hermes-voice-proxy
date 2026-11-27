package dev.hermesvoice.voice.engines

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Transcribes one complete phrase. */
interface Transcriber {
    val id: String
    val label: String

    /** Loads the model. Returns false when it is not installed/usable. */
    suspend fun load(): Boolean

    /** [pcm16] is little-endian mono PCM16 at [sampleRate]. */
    suspend fun transcribe(
        pcm16: ByteArray,
        sampleRate: Int,
        locale: String? = null,
    ): String

    suspend fun unload()
}

/** Timing of a spoken turn. */
data class TurnConfig(
    /** Quiet that closes a phrase and sends it to the transcriber. */
    val phraseSilence: Duration = 700.milliseconds,
    /** Quiet since the last speech that ends the whole turn. */
    val endSilence: Duration = 1400.milliseconds,
    /** Voiced audio a phrase needs before it is worth transcribing. */
    val minSpeech: Duration = 200.milliseconds,
    /** Longest phrase before it is split. */
    val maxPhrase: Duration = 8.seconds,
    /** Give up (empty transcript) when nobody says anything for this long. */
    val noSpeechTimeout: Duration = 8.seconds,
    /** Hard cap on one turn. */
    val maxTurn: Duration = 90.seconds,
)
