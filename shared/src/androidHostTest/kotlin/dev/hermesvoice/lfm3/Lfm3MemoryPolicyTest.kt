package dev.hermesvoice.lfm3

import kotlin.test.Test
import kotlin.test.assertEquals

class Lfm3MemoryPolicyTest {
    @Test fun restrictedPhonesOnlyBenchmarkCpu() {
        assertEquals(listOf("cpu"), lfm3DepthOptions(5_641_296L))
        assertEquals(listOf("gpu16", "cpu"), lfm3DepthOptions(8_000_000L))
        assertEquals(listOf("cpu"), lfm3DepthOptions(null))
    }
}
