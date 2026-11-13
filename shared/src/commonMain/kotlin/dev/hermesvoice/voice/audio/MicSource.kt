package dev.hermesvoice.voice.audio

import kotlinx.coroutines.flow.Flow

/** Source of raw microphone audio for PCM-fed speech engines (16 kHz mono PCM16). */
interface MicSource {
    val sampleRate: Int

    /**
     * Starts capture. Little-endian PCM16 mono chunks of arbitrary size.
     * Cancelling the collector stops capture.
     */
    fun open(): Flow<ByteArray>
}
