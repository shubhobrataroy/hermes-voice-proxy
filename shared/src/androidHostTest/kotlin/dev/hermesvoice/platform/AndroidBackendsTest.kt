package dev.hermesvoice.platform

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidBackendsTest {
    @Test
    fun speechRecordKeepsEngineKeysAndTypes() {
        val map = lfm3RecordToMap(
            """{"cancelled":false,"depth_accel":"gpu16","chars":12,"audio_s":1.5,"rtf":0.8,
               "first_sound_ms":420,"finished":true,"note":null}""",
        )
        assertEquals(false, map["cancelled"])
        assertEquals("gpu16", map["depth_accel"])
        assertEquals(12L, map["chars"])
        assertEquals(1.5, map["audio_s"])
        assertEquals(420L, (map["first_sound_ms"] as Number).toLong())
        assertEquals(true, map["finished"])
        assertTrue(map.containsKey("note"))
        assertNull(map["note"])
    }

    @Test
    fun benchmarkRecordNestsPlacementsAsMaps() {
        val map = lfm3RecordToMap(
            """{"chosen":"cpu","gpu16":{"error":"no gpu"},"cpu":{"rtf":1.8,"underruns":0}}""",
        )
        assertEquals("cpu", map["chosen"])
        val gpu = map["gpu16"] as Map<*, *>
        assertEquals("no gpu", gpu["error"])
        val cpu = map["cpu"] as Map<*, *>
        assertEquals(1.8, (cpu["rtf"] as Number).toDouble())
        assertEquals(0L, cpu["underruns"])
    }

    @Test
    fun arraysBecomeLists() {
        val map = lfm3RecordToMap("""{"frames":[1,2.5,"x",{"a":true}]}""")
        assertEquals(listOf<Any?>(1L, 2.5, "x", mapOf("a" to true)), map["frames"])
    }

    @Test
    fun pcm16ConvertsLittleEndianSigned() {
        val bytes = byteArrayOf(0x00, 0x00, 0x00, 0x40, 0x00, 0x80.toByte(), 0xFF.toByte(), 0x7F)
        assertContentEquals(floatArrayOf(0f, 0.5f, -1f, 32767f / 32768f), pcm16ToFloats(bytes))
    }
}
