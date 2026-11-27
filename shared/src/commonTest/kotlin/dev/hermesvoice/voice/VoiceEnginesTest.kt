package dev.hermesvoice.voice

import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelKind
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelRuntime
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.models.defaultModelCatalog
import dev.hermesvoice.testing.FakeModelManager
import dev.hermesvoice.testing.FakePlatformServices
import dev.hermesvoice.testing.FakeStt
import dev.hermesvoice.testing.FakeTts
import dev.hermesvoice.voice.engines.LanguageRoutingTextToSpeech
import dev.hermesvoice.voice.engines.Lfm3Transcriber
import dev.hermesvoice.voice.engines.NeuralTextToSpeech
import dev.hermesvoice.voice.engines.PcmSpeechToText
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/** A catalogue where the ids given in [installed] report as installed. */
private fun models(installed: Iterable<String> = emptyList()) = FakeModelManager(
    defaultModelCatalog,
    initial = installed.associateWith { ModelStatus(phase = ModelPhase.installed) },
)

private fun TestScope.engines(
    manager: FakeModelManager,
    platform: FakePlatformServices = FakePlatformServices(),
) = VoiceEngines(platform, manager, backgroundScope)

private fun byId(id: String): ModelSpec = defaultModelCatalog.single { it.id == id }

class VoiceEnginesTest {
    // textToSpeech

    @Test
    fun noTtsModelIdUsesTheSystemVoice() = runTest {
        val tts = FakeTts()
        val platform = FakePlatformServices(systemTextToSpeech = tts)
        val e = engines(models(listOf(ModelIds.piperLessac)), platform)
        assertSame(tts, e.textToSpeech(null))
    }

    @Test
    fun aChosenButUninstalledVoiceUsesTheSystemVoice() = runTest {
        val tts = FakeTts()
        val platform = FakePlatformServices(systemTextToSpeech = tts)
        val e = engines(models(), platform)
        assertSame(tts, e.textToSpeech(ModelIds.piperLessac))
    }

    @Test
    fun aChosenAndInstalledVoiceIsANeuralTextToSpeech() = runTest {
        val e = engines(models(listOf(ModelIds.piperLessac)))
        val engine = e.textToSpeech(ModelIds.piperLessac)
        assertIs<NeuralTextToSpeech>(engine)
        assertEquals(ModelIds.piperLessac, engine.id)
    }

    // speechToText

    @Test
    fun noSttModelIdUsesTheSystemRecogniser() = runTest {
        val stt = FakeStt()
        val platform = FakePlatformServices(systemSpeechToText = stt)
        val e = engines(models(listOf(ModelIds.moonshineTiny)), platform)
        assertSame(stt, e.speechToText(null))
    }

    @Test
    fun aChosenButUninstalledRecogniserUsesTheSystemRecogniser() = runTest {
        val stt = FakeStt()
        val platform = FakePlatformServices(systemSpeechToText = stt)
        val e = engines(models(), platform)
        assertSame(stt, e.speechToText(ModelIds.moonshineTiny))
    }

    @Test
    fun aChosenAndInstalledRecogniserIsAPcmSpeechToText() = runTest {
        val e = engines(models(listOf(ModelIds.moonshineTiny)))
        val engine = e.speechToText(ModelIds.moonshineTiny)
        assertIs<PcmSpeechToText>(engine)
        assertEquals(ModelIds.moonshineTiny, engine.id)
    }

    // platforms that cannot run models

    @Test
    fun whereModelsCannotRunEveryChoiceFallsBackToTheSystemEngines() = runTest {
        val stt = FakeStt()
        val tts = FakeTts()
        val platform = FakePlatformServices(systemSpeechToText = stt, systemTextToSpeech = tts, runsModels = false)
        val e = engines(
            models(listOf(ModelIds.moonshineTiny, ModelIds.piperLessac, ModelIds.lfm3Omni, ModelIds.lfm3OmniVoice)),
            platform,
        )
        assertSame(stt, e.speechToText(ModelIds.moonshineTiny))
        assertSame(tts, e.textToSpeech(ModelIds.piperLessac))
        assertSame(tts, e.textToSpeech(ModelIds.lfm3OmniVoice))
        assertNull(e.transcriberFor(byId(ModelIds.moonshineTiny), "/m"))
        assertNull(e.companionSpec())
        assertNull(e.companionModel(rewriteReplies = true))
    }

    @Test
    fun voiceOutputKeepsTheChosenVoiceAsPrimary() = runTest {
        val tts = FakeTts()
        val out = engines(models()).voiceOutput(tts)
        assertIs<LanguageRoutingTextToSpeech>(out)
        assertSame(tts, out.primary)
    }

    // LFM3

    @Test
    fun transcriberForGivesAnLfm3TranscriberForTheRecognitionEntry() = runTest {
        val e = engines(models())
        val transcriber = e.transcriberFor(byId(ModelIds.lfm3Omni), "/m/base")
        assertIs<Lfm3Transcriber>(transcriber)
        assertEquals("/m/base/LFM3-Omni-2B_int8.litertlm", transcriber.paths.bundle)
    }

    @Test
    fun transcriberForGivesNullForTheVoiceEntry() = runTest {
        val e = engines(models())
        assertNull(e.transcriberFor(byId(ModelIds.lfm3OmniVoice), "/m/voice"))
    }

    @Test
    fun lfm3VoicePathsNeedsBothPartsInstalled() = runTest {
        val onlyBase = engines(models(listOf(ModelIds.lfm3Omni)))
        val onlyVoice = engines(models(listOf(ModelIds.lfm3OmniVoice)))
        val both = engines(models(listOf(ModelIds.lfm3Omni, ModelIds.lfm3OmniVoice)))

        assertNull(onlyBase.lfm3VoicePaths())
        assertNull(onlyVoice.lfm3VoicePaths())

        val paths = both.lfm3VoicePaths()
        assertNotNull(paths)
        assertEquals("/fake/${ModelIds.lfm3Omni}/LFM3-Omni-2B_int8.litertlm", paths.bundle)
        assertEquals("/fake/${ModelIds.lfm3Omni}/work", paths.workDir)
        assertEquals("/fake/${ModelIds.lfm3OmniVoice}", paths.voiceDir)
    }

    @Test
    fun lfm3BenchmarkNeedsBothPartsDownloaded() = runTest {
        val e = engines(models(listOf(ModelIds.lfm3Omni)))
        val failure = assertFailsWith<IllegalStateException> { e.lfm3Benchmark() }
        assertEquals("LFM3 Omni is not fully downloaded.", failure.message)
    }

    // the recogniser test

    @Test
    fun recogniserTestSaysWhenTheModelCannotRunInThisBuild() = runTest {
        val spec = ModelSpec(
            id = "x",
            name = "X",
            kind = ModelKind.tts,
            runtime = ModelRuntime.none,
            summary = "",
        )
        val e = engines(models())
        assertEquals("This model cannot run in this build.", e.recogniserTest(spec, "/m", ByteArray(0)))
    }
}
