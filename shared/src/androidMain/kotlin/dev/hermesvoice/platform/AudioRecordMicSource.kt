package dev.hermesvoice.platform

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import dev.hermesvoice.voice.SpeechEngineException
import dev.hermesvoice.voice.audio.MicSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * Microphone capture as a mono PCM16 stream from the phone's voice-recognition source, with no
 * gain riding, noise suppression or echo cancelling that would lift room noise up to speech
 * level between words (the same capture path as the Transcription SDK).
 *
 * Each collection of [open] opens its own [AudioRecord] and releases it when the collector
 * cancels. Can be called from any thread.
 */
class AudioRecordMicSource(
    private val context: Context,
    override val sampleRate: Int = 16000,
) : MicSource {

    @SuppressLint("MissingPermission")
    override fun open(): Flow<ByteArray> = flow {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw SpeechEngineException(
                "Microphone permission is needed to listen.",
                permissionDenied = true,
            )
        }
        val effects = mutableListOf<AudioEffect>()
        val record: AudioRecord = try {
            val minBuffer = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            check(minBuffer > 0) { "unsupported sample rate $sampleRate" }
            // At least 200 ms of audio, so a late reader does not drop samples.
            val bufferBytes = maxOf(minBuffer * 2, sampleRate / 5 * 2)
            val r = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(bufferBytes)
                .build()
            try {
                check(r.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord not initialised" }
                val session = r.audioSessionId
                if (AutomaticGainControl.isAvailable()) {
                    AutomaticGainControl.create(session)?.let { it.enabled = false; effects += it }
                }
                if (NoiseSuppressor.isAvailable()) {
                    NoiseSuppressor.create(session)?.let { it.enabled = false; effects += it }
                }
                if (AcousticEchoCanceler.isAvailable()) {
                    AcousticEchoCanceler.create(session)?.let { it.enabled = false; effects += it }
                }
                r.startRecording()
                check(r.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    "recording did not start"
                }
            } catch (e: Exception) {
                r.release()
                throw e
            }
            r
        } catch (e: Exception) {
            effects.forEach { it.release() }
            throw SpeechEngineException("Could not open the microphone: $e")
        }

        try {
            val buffer = ByteArray(sampleRate / 10 * 2) // about 100 ms
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = record.read(buffer, 0, buffer.size)
                if (n < 0) {
                    throw SpeechEngineException("Could not open the microphone: read failed ($n)")
                }
                if (n > 0) emit(buffer.copyOf(n))
            }
        } finally {
            try {
                record.stop()
            } catch (_: Exception) {
                // Already stopped.
            }
            record.release()
            effects.forEach { it.release() }
        }
    }.flowOn(Dispatchers.IO)
}
