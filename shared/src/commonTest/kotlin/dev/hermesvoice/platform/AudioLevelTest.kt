package dev.hermesvoice.platform

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AudioLevelTest {
    @Test
    fun silenceIsZero() {
        assertEquals(0.0, rmsToLevel(0.0))
        assertEquals(0.0, rmsToLevel(0.001))
    }

    @Test
    fun loudIsOne() {
        assertEquals(1.0, rmsToLevel(0.5))
        assertEquals(1.0, rmsToLevel(1.0))
    }

    @Test
    fun midRangeIsLinearInDecibels() {
        // -30 dBFS is halfway between -50 and -10.
        assertTrue(abs(rmsToLevel(0.0316227766) - 0.5) < 1e-6)
    }

    @Test
    fun rmsOfSamples() {
        assertEquals(0.0, rmsOf(floatArrayOf()))
        assertEquals(0.5, rmsOf(floatArrayOf(0.5f, -0.5f, 0.5f, -0.5f)))
        assertEquals(0.5, rmsOf(floatArrayOf(0.5f, -0.5f, 9f), count = 2))
    }
}
