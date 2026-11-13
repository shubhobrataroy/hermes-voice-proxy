package dev.hermesvoice.voice.engines

/** Plays synthesized audio. Returns when playback finished or was stopped. */
interface PcmPlayer {
    suspend fun play(samples: FloatArray, sampleRate: Int)

    suspend fun stop()
}

/** What the neural voice needs from the synthesizer. */
interface Synthesizer {
    suspend fun load()

    suspend fun synthesize(text: String): SynthesizedAudio
}

/** Synthesized speech: mono float samples in [-1, 1]. */
class SynthesizedAudio(
    val samples: FloatArray,
    val sampleRate: Int,
)
