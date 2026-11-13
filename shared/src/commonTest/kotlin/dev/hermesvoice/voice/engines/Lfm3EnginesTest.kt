package dev.hermesvoice.voice.engines

import dev.hermesvoice.models.ModelKind
import dev.hermesvoice.models.ModelRuntime
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.testing.settle
import dev.hermesvoice.voice.SpeechEngineException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

/** One call the engine made to the backend, in order. */
private data class Call(val method: String, val args: Map<String, Any?> = emptyMap())

private class FakeLfm3Backend : Lfm3Backend {
    val calls = mutableListOf<Call>()
    val methods: List<String> get() = calls.map { it.method }

    var onLoad: suspend () -> Map<String, Any?> = { emptyMap() }
    var onTranscribe: suspend () -> Map<String, Any?> = { emptyMap() }
    var onSpeak: suspend () -> Map<String, Any?> = { emptyMap() }
    var onPrefetch: () -> Unit = {}
    var onStop: suspend () -> Unit = {}
    var onBenchmark: suspend () -> Map<String, Any?> = { emptyMap() }
    var onSpeed: suspend () -> Lfm3Speed? = { null }

    override suspend fun load(bundlePath: String, workDir: String, speechDir: String?, recognition: Boolean): Map<String, Any?> {
        calls.add(Call("load", mapOf("bundlePath" to bundlePath, "workDir" to workDir, "speechDir" to speechDir, "recognition" to recognition)))
        return onLoad()
    }

    override suspend fun transcribe(pcm16: ByteArray, sampleRate: Int, system: String): Map<String, Any?> {
        calls.add(Call("transcribe", mapOf("pcm" to pcm16, "sampleRate" to sampleRate, "system" to system)))
        return onTranscribe()
    }

    override suspend fun speak(text: String): Map<String, Any?> {
        calls.add(Call("speak", mapOf("text" to text)))
        return onSpeak()
    }

    override fun prefetch(text: String) {
        calls.add(Call("prefetch", mapOf("text" to text)))
        onPrefetch()
    }

    override suspend fun stop() {
        calls.add(Call("stop"))
        onStop()
    }

    override suspend fun benchmark(text: String?): Map<String, Any?> {
        calls.add(Call("benchmark", mapOf("text" to text)))
        return onBenchmark()
    }

    override suspend fun speed(workDir: String): Lfm3Speed? {
        calls.add(Call("speed", mapOf("workDir" to workDir)))
        return onSpeed()
    }
}

class Lfm3EnginesTest {
    private val base = ModelSpec(
        id = "lfm3-omni-2b",
        name = "LFM3 Omni 2B",
        kind = ModelKind.stt,
        runtime = ModelRuntime.litertLfm3,
        summary = "",
        params = mapOf("model" to "LFM3-Omni-2B_int8.litertlm", "work" to "work"),
    )
    private val voiceSpec = ModelSpec(
        id = "lfm3-omni-2b-voice",
        name = "LFM3 Omni 2B voice",
        kind = ModelKind.tts,
        runtime = ModelRuntime.litertLfm3Voice,
        summary = "",
        requires = listOf("lfm3-omni-2b"),
    )
    private val paths = Lfm3Paths.of(base, "/m/base", voiceDir = "/m/voice")

    // lfm3AsrPrompt

    @Test
    fun noLocaleAndEnglishBothAskForEnglish() {
        assertEquals("Perform ASR in English.", lfm3AsrPrompt(null))
        assertEquals("Perform ASR in English.", lfm3AsrPrompt("en-US"))
    }

    @Test
    fun banglaAsksForBengali() {
        assertEquals("Perform ASR in Bengali.", lfm3AsrPrompt("bn-BD"))
    }

    // Lfm3Paths

    @Test
    fun buildsTheBundleAndWorkPathsFromTheSpecAndFolder() {
        val p = Lfm3Paths.of(base, "/m/base", voiceDir = "/m/voice")

        assertEquals("/m/base/LFM3-Omni-2B_int8.litertlm", p.bundle)
        assertEquals("/m/base/work", p.workDir)
        assertEquals("/m/voice", p.voiceDir)
    }

    // Lfm3Transcriber

    @Test
    fun firstTranscribeLoadsOnceThenTranscribesTheAudio() = runTest {
        val backend = FakeLfm3Backend()
        backend.onTranscribe = { mapOf("text" to "hello there") }
        val transcriber = Lfm3Transcriber(spec = base, paths = paths, backend = backend)
        val pcm = byteArrayOf(1, 2, 3, 4)

        val text = transcriber.transcribe(pcm, sampleRate = 16000, locale = "en-US")

        assertEquals("hello there", text)
        assertEquals(listOf("load", "transcribe"), backend.methods)
        assertEquals(
            mapOf(
                "bundlePath" to "/m/base/LFM3-Omni-2B_int8.litertlm",
                "workDir" to "/m/base/work",
                "speechDir" to null,
                "recognition" to true,
            ),
            backend.calls.first().args,
        )
        val args = backend.calls[1].args
        assertContentEquals(pcm, args["pcm"] as ByteArray)
        assertEquals(16000, args["sampleRate"])
        assertEquals("Perform ASR in English.", args["system"])
    }

    @Test
    fun aSecondTranscribeDoesNotLoadAgain() = runTest {
        val backend = FakeLfm3Backend()
        backend.onTranscribe = { mapOf("text" to "again") }
        val transcriber = Lfm3Transcriber(spec = base, paths = paths, backend = backend)

        transcriber.transcribe(ByteArray(2), sampleRate = 16000)
        transcriber.transcribe(ByteArray(2), sampleRate = 16000)

        assertEquals(1, backend.methods.count { it == "load" })
        assertEquals(2, backend.methods.count { it == "transcribe" })
    }

    @Test
    fun aBackendFailureBecomesASpeechEngineExceptionWithTheSameMessage() = runTest {
        val backend = FakeLfm3Backend()
        backend.onTranscribe = { throw IllegalStateException("decoder broke") }
        val transcriber = Lfm3Transcriber(spec = base, paths = paths, backend = backend)

        val e = assertFailsWith<SpeechEngineException> {
            transcriber.transcribe(ByteArray(2), sampleRate = 16000)
        }
        assertEquals("decoder broke", e.message)
    }

    @Test
    fun aFailedLoadIsRetriedOnTheNextCall() = runTest {
        val backend = FakeLfm3Backend()
        var first = true
        backend.onLoad = {
            if (first) {
                first = false
                throw IllegalStateException("no space")
            }
            emptyMap()
        }
        val transcriber = Lfm3Transcriber(spec = base, paths = paths, backend = backend)

        val e = assertFailsWith<SpeechEngineException> { transcriber.load() }
        assertEquals("no space", e.message)
        assertTrue(transcriber.load())
        assertEquals(2, backend.methods.count { it == "load" })
    }

    @Test
    fun aPlatformWithoutTheEngineSaysSo() = runTest {
        val transcriber = Lfm3Transcriber(spec = base, paths = paths, backend = UnsupportedLfm3Backend)

        val e = assertFailsWith<SpeechEngineException> { transcriber.load() }
        assertEquals("LFM3 Omni only runs on Android.", e.message)
    }

    // Lfm3TextToSpeech

    @Test
    fun speakLoadsWithTheSpeechFolderSpeaksTheTextAndKeepsTheStats() = runTest {
        val backend = FakeLfm3Backend()
        backend.onLoad = { mapOf("load_ms" to 12) }
        backend.onSpeak = { mapOf("cancelled" to false, "ms" to 900) }
        val tts = Lfm3TextToSpeech(spec = voiceSpec, paths = paths, backend = backend)

        tts.speak("Hello.")

        assertEquals(listOf("load", "speak"), backend.methods)
        val load = backend.calls.first().args
        assertEquals("/m/voice", load["speechDir"])
        assertEquals(false, load["recognition"])
        assertEquals(mapOf("text" to "Hello."), backend.calls[1].args)
        assertEquals(mapOf("cancelled" to false, "ms" to 900), tts.lastStats)
        assertEquals(mapOf("load_ms" to 12), tts.loadRecord)
    }

    @Test
    fun blankTextMakesNoBackendCall() = runTest {
        val backend = FakeLfm3Backend()
        val tts = Lfm3TextToSpeech(spec = voiceSpec, paths = paths, backend = backend)

        tts.speak("   ")

        assertTrue(backend.calls.isEmpty())
    }

    @Test
    fun stopMidUtteranceCompletesSpeakNormallyAndKeepsTheOldStats() = runTest {
        val backend = FakeLfm3Backend()
        val stopped = CompletableDeferred<Map<String, Any?>>()
        backend.onSpeak = { stopped.await() }
        backend.onStop = { stopped.complete(mapOf("cancelled" to true)) }
        val tts = Lfm3TextToSpeech(spec = voiceSpec, paths = paths, backend = backend)

        var finished = false
        val speaking = launch {
            tts.speak("A long sentence.")
            finished = true
        }
        settle()
        assertTrue("speak" in backend.methods)
        assertFalse(finished)

        tts.stop()
        speaking.join()

        assertTrue(finished)
        assertTrue(tts.lastStats.isEmpty())
    }

    @Test
    fun prefetchBeforePrepareMakesNoCallAfterPrepareItAsksTheEngineToPrefetch() = runTest {
        val backend = FakeLfm3Backend()
        val tts = Lfm3TextToSpeech(spec = voiceSpec, paths = paths, backend = backend)

        tts.prefetch("Next.")
        settle()
        assertTrue(backend.calls.isEmpty())

        tts.prepare()
        backend.calls.clear()
        tts.prefetch("Next.")
        settle()

        assertEquals(listOf("prefetch"), backend.methods)
        assertEquals(mapOf("text" to "Next."), backend.calls.single().args)
    }

    @Test
    fun aFailingPrefetchDoesNotThrow() = runTest {
        val backend = FakeLfm3Backend()
        backend.onPrefetch = { throw IllegalStateException("nope") }
        val tts = Lfm3TextToSpeech(spec = voiceSpec, paths = paths, backend = backend)
        tts.prepare()

        tts.prefetch("Next.")
        settle()
        assertTrue("prefetch" in backend.methods)
    }

    @Test
    fun benchmarkReturnsTheBackendRecord() = runTest {
        val backend = FakeLfm3Backend()
        val record = mapOf(
            "gpu16" to mapOf("rtf" to 1.4),
            "cpu" to mapOf("rtf" to 1.8),
            "chosen" to "gpu16",
        )
        backend.onBenchmark = { record }
        val tts = Lfm3TextToSpeech(spec = voiceSpec, paths = paths, backend = backend)

        val result = tts.benchmark()

        assertEquals(record, result)
        assertNull(backend.calls.last().args["text"])
    }

    // Lfm3Speed

    @Test
    fun speedIsNullWhenNothingHasBeenMeasured() = runTest {
        val backend = FakeLfm3Backend()
        assertNull(Lfm3Speed.read(backend, "/w"))
        assertEquals(mapOf("workDir" to "/w"), backend.calls.single().args)
    }

    @Test
    fun speedReadsRtfAndDepthAcceleratorAndKeepsUpBelowOne() = runTest {
        val backend = FakeLfm3Backend()
        backend.onSpeed = { Lfm3Speed(rtf = 0.8, depthAccel = "gpu16") }

        val speed = Lfm3Speed.read(backend, "/w")

        assertNotNull(speed)
        assertEquals(0.8, speed.rtf)
        assertEquals("gpu16", speed.depthAccel)
        assertTrue(speed.keepsUp)
    }

    @Test
    fun doesNotKeepUpAtRtf1Point6() = runTest {
        val backend = FakeLfm3Backend()
        backend.onSpeed = { Lfm3Speed(rtf = 1.6, depthAccel = "cpu") }

        val speed = Lfm3Speed.read(backend, "/w")

        assertFalse(speed!!.keepsUp)
    }

    @Test
    fun aFailingOrNonPositiveReadingIsNull() = runTest {
        val backend = FakeLfm3Backend()
        backend.onSpeed = { throw IllegalStateException("no file") }
        assertNull(Lfm3Speed.read(backend, "/w"))
        backend.onSpeed = { Lfm3Speed(rtf = 0.0, depthAccel = "cpu") }
        assertNull(Lfm3Speed.read(backend, "/w"))
    }
}
