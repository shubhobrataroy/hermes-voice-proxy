package dev.hermesvoice.hermes_voice_proxy

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/**
 * Plays one buffer of mono float PCM at a time (a synthesized sentence).
 * `play` answers when playback has finished or was stopped; `stop` silences
 * it immediately.
 */
class PcmPlayerChannel(messenger: BinaryMessenger) : MethodChannel.MethodCallHandler {
    private val channel = MethodChannel(messenger, "hermes_voice/pcm_player")
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private var track: AudioTrack? = null
    private var generation = 0

    init { channel.setMethodCallHandler(this) }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "play" -> {
                val bytes = call.argument<ByteArray>("pcm")
                val sampleRate = call.argument<Int>("sampleRate") ?: 22050
                if (bytes == null || bytes.size < 4) { result.success(null); return }
                val mine = synchronized(lock) { stopLocked(); ++generation }
                worker.execute {
                    val error = runCatching { play(bytes, sampleRate, mine) }.exceptionOrNull()
                    main.post {
                        if (error == null) result.success(null)
                        else result.error("playback", error.message ?: "Playback failed", null)
                    }
                }
            }
            "stop" -> { synchronized(lock) { generation++; stopLocked() }; result.success(null) }
            else -> result.notImplemented()
        }
    }

    private fun stopLocked() {
        track?.let { t -> runCatching { t.pause(); t.flush() } }
    }

    private fun play(bytes: ByteArray, sampleRate: Int, mine: Int) {
        val samples = FloatArray(bytes.size / 4)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(samples)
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
            while (offset < samples.size && current(mine)) {
                val n = t.write(samples, offset, minOf(4096, samples.size - offset), AudioTrack.WRITE_BLOCKING)
                if (n <= 0) break
                offset += n
            }
            // Let the tail drain.
            val deadline = System.currentTimeMillis() + samples.size * 1000L / sampleRate + 1500
            while (current(mine) && t.playbackHeadPosition < offset && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }
        } finally {
            synchronized(lock) { if (track === t) track = null }
            runCatching { t.pause(); t.flush() }
            t.release()
        }
    }

    private fun current(mine: Int) = synchronized(lock) { generation == mine }

    fun dispose() {
        channel.setMethodCallHandler(null)
        synchronized(lock) { generation++; stopLocked() }
        worker.shutdown()
    }
}
