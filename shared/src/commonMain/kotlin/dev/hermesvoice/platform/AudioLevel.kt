package dev.hermesvoice.platform

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Maps the RMS of an audio buffer (samples in -1..1) to the 0..1 level the visualiser shows:
 * -50 dBFS and below is 0, -10 dBFS and above is 1, linear in dB between.
 */
fun rmsToLevel(rms: Double): Double {
    if (rms <= 0.0 || rms.isNaN()) return 0.0
    val db = 20.0 * log10(rms)
    return ((db + 50.0) / 40.0).coerceIn(0.0, 1.0)
}

/** RMS of the first [count] samples of [samples]; 0 when empty. */
fun rmsOf(samples: FloatArray, count: Int = samples.size): Double {
    val n = minOf(count, samples.size)
    if (n <= 0) return 0.0
    var sum = 0.0
    for (i in 0 until n) sum += samples[i].toDouble() * samples[i]
    return sqrt(sum / n)
}
