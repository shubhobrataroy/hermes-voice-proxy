package dev.hermesvoice.voice.engines

import dev.hermesvoice.voice.SpeechEngineException
import dev.hermesvoice.voice.companion.CompanionException
import dev.hermesvoice.voice.companion.CompanionRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest

private class FakeGemmaBackend : GemmaBackend {
    val loads = mutableListOf<String>()
    var unloads = 0
    var loadError: Throwable? = null
    var pieces: List<String> = emptyList()
    var generateError: Throwable? = null

    override suspend fun load(modelPath: String) {
        loads.add(modelPath)
        loadError?.let { throw it }
    }

    override suspend fun unload() {
        unloads++
    }

    override suspend fun transcribe(wav: ByteArray, languages: List<String>): String = "text"

    override fun generate(system: String?, prompt: String, maxTokens: Int, temperature: Double): Flow<String> = flow {
        for (p in pieces) emit(p)
        generateError?.let { throw it }
    }

    override suspend fun cancelGenerate() {}
}

class GemmaRuntimeTest {
    @Test
    fun theModelIsLoadedOnceHoweverManyUsersAndUnloadedWhenTheLastLeaves() = runTest {
        val backend = FakeGemmaBackend()
        val runtime = GemmaRuntime(backend)
        val a = Any()
        val b = Any()

        runtime.acquire(a, "/m/gemma.litertlm")
        runtime.acquire(b, "/m/gemma.litertlm")
        assertEquals(listOf("/m/gemma.litertlm"), backend.loads)

        runtime.release(a)
        assertEquals(0, backend.unloads)
        runtime.release(b)
        assertEquals(1, backend.unloads)

        runtime.acquire(a, "/m/gemma.litertlm")
        assertEquals(2, backend.loads.size)
    }

    @Test
    fun aLoadFailureIsASpeechEngineExceptionWithTheBackendMessageAndIsRetried() = runTest {
        val backend = FakeGemmaBackend()
        backend.loadError = IllegalStateException("out of memory")
        val runtime = GemmaRuntime(backend)

        val e = assertFailsWith<SpeechEngineException> { runtime.acquire(Any(), "/m/g") }
        assertEquals("out of memory", e.message)

        backend.loadError = null
        runtime.acquire(Any(), "/m/g")
        assertEquals(2, backend.loads.size)
    }

    @Test
    fun aPlatformWithoutGemmaSaysItOnlyRunsOnAndroid() = runTest {
        val runtime = GemmaRuntime(UnsupportedGemmaBackend)

        val e = assertFailsWith<SpeechEngineException> { runtime.acquire(Any(), "/m/g") }
        assertEquals("This model only runs on Android.", e.message)
        val companion = GemmaCompanion("g", "Gemma", "/m/g", runtime)
        assertFalse(companion.prepare())
    }

    @Test
    fun generateStreamsNonEmptyDeltasAndMapsErrorsToCompanionException() = runTest {
        val backend = FakeGemmaBackend()
        backend.pieces = listOf("Hel", "", "lo")
        val runtime = GemmaRuntime(backend)

        assertEquals(listOf("Hel", "lo"), runtime.generate(CompanionRequest(prompt = "hi")).toList())

        backend.generateError = IllegalStateException("model died")
        val e = assertFailsWith<CompanionException> { runtime.generate(CompanionRequest(prompt = "hi")).toList() }
        assertEquals("model died", e.message)
    }

    @Test
    fun companionPreparesAndReleasesTheSharedModel() = runTest {
        val backend = FakeGemmaBackend()
        val runtime = GemmaRuntime(backend)
        val companion = GemmaCompanion("g", "Gemma", "/m/g", runtime)

        assertTrue(companion.prepare())
        companion.dispose()
        assertEquals(1, backend.unloads)
    }
}
