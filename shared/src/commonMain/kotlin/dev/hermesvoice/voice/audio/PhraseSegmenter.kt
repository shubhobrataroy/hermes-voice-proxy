package dev.hermesvoice.voice.audio

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Splits live microphone audio into spoken phrases.
 *
 * A direct port of `PhraseSegmenter` from the Transcription SDK
 * (`sbr-transcriber-litert-lm`, `Audio.kt`), with the same thresholds and
 * the same test-suite, plus one extra knob ([minSpeechSamples]) so a voice
 * turn can ask for a little more than a click before it counts.
 *
 * Voice activity: a frame is speech when it is louder than both the fixed
 * [threshold] and [noiseRatio] x the tracked background noise floor. The
 * floor drops quickly in quiet gaps and rises slowly, so steady room noise
 * (fans, hum) stops counting as speech after a while, while normal speech,
 * which has pauses between words, keeps the floor low.
 */
class PhraseSegmenter(
    val sampleRate: Int = 16000,
    silenceSamples: Int? = null,
    maxSamples: Int? = null,
    minSpeechSamples: Int? = null,
    /** Fixed loudness floor (RMS, 0..1). */
    val threshold: Double = 0.012,
    /** How far above the tracked noise floor a frame must be. */
    val noiseRatio: Double = 2.5,
) {
    /** Trailing silence that closes a phrase (default 700 ms). */
    val silenceSamples: Int = silenceSamples ?: (sampleRate * 7 / 10)

    /** Longest phrase before it is split (default 8 s). */
    val maxSamples: Int = maxSamples ?: (sampleRate * 8)

    /** A phrase with less voiced audio than this is dropped (default 100 ms). */
    val minSpeechSamples: Int = minSpeechSamples ?: (sampleRate / 10)

    private val preroll = ArrayList<ShortArray>()
    private var prerollSamples = 0
    private val phrase = ArrayList<ShortArray>()
    private var phraseSamples = 0
    private var trailingSilence = 0
    private var speechSamplesInPhrase = 0
    private var noiseFloor = 0.0
    private var currentLevel = 0.0
    private var lastFrameSpeech = false

    /**
     * True while a phrase is open: voice was heard and trailing silence has
     * not ended it yet.
     */
    val speaking: Boolean get() = phraseSamples > 0

    /** Whether the most recent frame was classified as speech. */
    val lastFrameWasSpeech: Boolean get() = lastFrameSpeech

    /** RMS of the most recent frame (0..1). */
    val level: Double get() = currentLevel

    /** Voiced samples in the open phrase so far. */
    val speechSamples: Int get() = speechSamplesInPhrase

    /** Feed one frame (ideally 20 ms). Returns a finished phrase, or null. */
    fun accept(frame: ShortArray): ShortArray? {
        val level = rms(frame)
        currentLevel = level
        val speech = level >= max(threshold, noiseFloor * noiseRatio)
        lastFrameSpeech = speech
        trackNoise(level, frame.size)
        if (phraseSamples == 0 && !speech) {
            preroll.add(frame)
            prerollSamples += frame.size
            // Keep the most recent 200 ms.
            val limit = sampleRate / 5
            while (prerollSamples > limit && preroll.isNotEmpty()) {
                val excess = prerollSamples - limit
                val first = preroll.first()
                if (first.size <= excess) {
                    preroll.removeAt(0)
                    prerollSamples -= first.size
                } else {
                    preroll[0] = first.copyOfRange(excess, first.size)
                    prerollSamples -= excess
                }
            }
            return null
        }
        if (phraseSamples == 0) {
            phrase.addAll(preroll)
            phraseSamples += prerollSamples
            preroll.clear()
            prerollSamples = 0
        }
        phrase.add(frame)
        phraseSamples += frame.size
        if (speech) {
            trailingSilence = 0
            speechSamplesInPhrase += frame.size
        } else {
            trailingSilence += frame.size
        }
        return if (trailingSilence >= silenceSamples || phraseSamples >= maxSamples) flush() else null
    }

    /**
     * Close the open phrase now. Null when there is none, or it held too
     * little voiced audio to be worth transcribing.
     */
    fun flush(): ShortArray? {
        var result: ShortArray? = null
        if (speechSamplesInPhrase >= minSpeechSamples && phraseSamples > 0) {
            val out = ShortArray(phraseSamples)
            var offset = 0
            for (f in phrase) {
                f.copyInto(out, offset)
                offset += f.size
            }
            result = out
        }
        phrase.clear()
        phraseSamples = 0
        preroll.clear()
        prerollSamples = 0
        trailingSilence = 0
        speechSamplesInPhrase = 0
        return result
    }

    // Fast fall (~0.2 s), slow rise (~40 s); scaled by frame length so frame
    // size does not matter.
    private fun trackNoise(level: Double, samples: Int) {
        val frames = samples / (sampleRate / 50.0)
        val rate = if (level < noiseFloor) 0.1 else 0.0005
        noiseFloor += (level - noiseFloor) * min(1.0, rate * frames)
    }
}

/** Root-mean-square loudness of PCM16 samples, 0..1. */
fun rms(frame: ShortArray): Double {
    if (frame.isEmpty()) return 0.0
    var sum = 0.0
    for (s in frame) {
        val v = s / 32768.0
        sum += v * v
    }
    return sqrt(sum / frame.size)
}

/** Wraps mono PCM16 samples in a WAV container. */
fun wav(samples: ShortArray, sampleRate: Int = 16000): ByteArray {
    val dataSize = samples.size * 2
    val out = ByteArray(44 + dataSize)

    fun ascii(offset: Int, value: String) {
        for (i in value.indices) out[offset + i] = value[i].code.toByte()
    }

    fun u32(offset: Int, value: Int) {
        for (i in 0 until 4) out[offset + i] = (value ushr (8 * i)).toByte()
    }

    fun u16(offset: Int, value: Int) {
        out[offset] = value.toByte()
        out[offset + 1] = (value ushr 8).toByte()
    }

    ascii(0, "RIFF")
    u32(4, 36 + dataSize)
    ascii(8, "WAVE")
    ascii(12, "fmt ")
    u32(16, 16)
    u16(20, 1)
    u16(22, 1)
    u32(24, sampleRate)
    u32(28, sampleRate * 2)
    u16(32, 2)
    u16(34, 16)
    ascii(36, "data")
    u32(40, dataSize)
    for (i in samples.indices) u16(44 + i * 2, samples[i].toInt())
    return out
}

/** Little-endian PCM16 bytes to samples. A trailing odd byte is ignored. */
fun pcm16ToSamples(bytes: ByteArray): ShortArray {
    val out = ShortArray(bytes.size / 2)
    for (i in out.indices) {
        out[i] = ((bytes[i * 2].toInt() and 0xFF) or (bytes[i * 2 + 1].toInt() shl 8)).toShort()
    }
    return out
}

/** Samples to little-endian PCM16 bytes. */
fun samplesToPcm16(samples: ShortArray): ByteArray {
    val out = ByteArray(samples.size * 2)
    for (i in samples.indices) {
        out[i * 2] = samples[i].toInt().toByte()
        out[i * 2 + 1] = (samples[i].toInt() shr 8).toByte()
    }
    return out
}

/** Re-chunks an arbitrary PCM16 little-endian byte stream into fixed frames. */
class PcmFramer(val frameSamples: Int = 320) {
    private var carry = ByteArray(0)

    /** Returns the complete frames now available. */
    fun add(bytes: ByteArray): List<ShortArray> {
        val all = if (carry.isEmpty()) bytes else carry + bytes
        val frameBytes = frameSamples * 2
        if (all.size < frameBytes) {
            carry = all.copyOf()
            return emptyList()
        }
        val frames = ArrayList<ShortArray>()
        var offset = 0
        while (all.size - offset >= frameBytes) {
            val frame = ShortArray(frameSamples)
            for (i in 0 until frameSamples) {
                val p = offset + i * 2
                frame[i] = ((all[p].toInt() and 0xFF) or (all[p + 1].toInt() shl 8)).toShort()
            }
            frames.add(frame)
            offset += frameBytes
        }
        carry = if (offset < all.size) all.copyOfRange(offset, all.size) else ByteArray(0)
        return frames
    }

    fun reset() {
        carry = ByteArray(0)
    }
}
