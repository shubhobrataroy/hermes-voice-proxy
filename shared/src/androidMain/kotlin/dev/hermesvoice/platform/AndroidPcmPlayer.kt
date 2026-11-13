package dev.hermesvoice.platform

import dev.hermesvoice.audio.AudioTrackPcmPlayer
import dev.hermesvoice.voice.engines.PcmPlayer

/** [AudioTrackPcmPlayer] behind [PcmPlayer]. */
class AndroidPcmPlayer(private val player: AudioTrackPcmPlayer) : PcmPlayer {
    override suspend fun play(samples: FloatArray, sampleRate: Int) = player.play(samples, sampleRate)

    override suspend fun stop() = player.stop()
}
