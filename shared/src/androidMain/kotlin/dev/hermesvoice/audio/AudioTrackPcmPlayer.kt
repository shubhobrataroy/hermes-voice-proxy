package dev.hermesvoice.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Plays one buffer of mono float PCM at a time (a synthesized sentence).
 * [play] returns when playback has finished or was stopped; [stop] silences
 * it immediately. Playing again ends the buffer before it.
 *
 * Threading: [play] blocks a single dedicated playback thread (not the caller's), so it can be
 * called from any dispatcher; [stop] returns at once.
 */
class AudioTrackPcmPlayer {
    private val dispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "pcm-player").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val lock = Any()
    private var track: AudioTrack? = null
    private var generation = 0

    /** Plays [samples] (mono, -1..1) at [sampleRate]; an empty buffer returns at once. */
    suspend fun play(samples: FloatArray, sampleRate: Int) {
        if (samples.isEmpty()) return
        val mine = synchronized(lock) { stopLocked(); ++generation }
        withContext(dispatcher) {
            val active = currentCoroutineContext()
            try {
                play(samples, sampleRate, mine) { active.isActive }
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Throwable) {
                throw if (e.message != null) e else IllegalStateException("Playback failed", e)
            }
        }
    }

    /** Silences playback at once; the pending [play] returns. */
    suspend fun stop() {
        synchronized(lock) { generation++; stopLocked() }
    }

    /** Releases the playback thread; the player cannot be used afterwards. */
    fun close() {
        synchronized(lock) { generation++; stopLocked() }
        dispatcher.close()
    }

    private fun stopLocked() {
        track?.let { t -> runCatching { t.pause(); t.flush() } }
    }

    private fun play(samples: FloatArray, sampleRate: Int, mine: Int, alive: () -> Boolean) {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(minBuffer, sampleRate / 5 * 4))
            .build()
        synchronized(lock) {
            if (generation != mine) { t.release(); return }
            track = t
        }
        try {
            t.play()
            var offset = 0
            while (offset < samples.size && current(mine) && alive()) {
                val n = t.write(samples, offset, minOf(4096, samples.size - offset), AudioTrack.WRITE_BLOCKING)
                if (n <= 0) break
                offset += n
            }
            // Let the tail drain.
            val deadline = System.currentTimeMillis() + samples.size * 1000L / sampleRate + 1500
            while (current(mine) && alive() && t.playbackHeadPosition < offset && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }
        } finally {
            synchronized(lock) { if (track === t) track = null }
            runCatching { t.pause(); t.flush() }
            t.release()
        }
    }

    private fun current(mine: Int) = synchronized(lock) { generation == mine }
}
