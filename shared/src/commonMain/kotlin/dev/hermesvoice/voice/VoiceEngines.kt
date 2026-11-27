package dev.hermesvoice.voice

import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelManager
import dev.hermesvoice.models.ModelRuntime
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.platform.PlatformServices
import dev.hermesvoice.voice.companion.CompanionModel
import dev.hermesvoice.voice.engines.GemmaCompanion
import dev.hermesvoice.voice.engines.GemmaRuntime
import dev.hermesvoice.voice.engines.GemmaTranscriber
import dev.hermesvoice.voice.engines.LanguageRoutingTextToSpeech
import dev.hermesvoice.voice.engines.Lfm3Paths
import dev.hermesvoice.voice.engines.Lfm3Speed
import dev.hermesvoice.voice.engines.Lfm3TextToSpeech
import dev.hermesvoice.voice.engines.Lfm3Transcriber
import dev.hermesvoice.voice.engines.NeuralTextToSpeech
import dev.hermesvoice.voice.engines.PcmSpeechToText
import dev.hermesvoice.voice.engines.SherpaSynthesizer
import dev.hermesvoice.voice.engines.SherpaTranscriber
import dev.hermesvoice.voice.engines.Transcriber
import kotlinx.coroutines.CoroutineScope
import kotlin.math.roundToLong
import kotlin.time.TimeSource

/**
 * Picks the speech engines from what the user chose on the Models screen and
 * what is installed: a downloaded model when it is installed and this build
 * can run it, otherwise the phone's own engines.
 *
 * Every function builds a fresh engine from its inputs; whoever keeps an
 * engine owns it and disposes it. Where the platform cannot run models
 * ([PlatformServices.runsModels] false) every choice falls back to the
 * system engines, or to null.
 */
class VoiceEngines(
    private val platform: PlatformServices,
    private val manager: ModelManager,
    private val scope: CoroutineScope,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    /** One Gemma model in memory, shared by the transcriber and the companion. */
    private val gemma = GemmaRuntime(platform.gemma)

    /**
     * The transcriber for an installed recognition model, or null when this
     * build has no runtime for it.
     */
    fun transcriberFor(spec: ModelSpec, dir: String): Transcriber? {
        if (!platform.runsModels) return null
        return when (spec.runtime) {
            ModelRuntime.sherpaMoonshine, ModelRuntime.sherpaWhisper ->
                SherpaTranscriber(spec = spec, dir = dir, backend = platform.sherpa)
            ModelRuntime.litertGemma -> GemmaTranscriber(spec = spec, dir = dir, runtime = gemma)
            ModelRuntime.litertLfm3 ->
                Lfm3Transcriber(spec = spec, paths = Lfm3Paths.of(spec, dir), backend = platform.lfm3)
            else -> null
        }
    }

    /**
     * Runs an installed recogniser on a short recording (no microphone) and
     * reports what it heard and how long it took. [sampleWav] is the bundled
     * `sample_en.wav`.
     */
    suspend fun recogniserTest(spec: ModelSpec, dir: String, sampleWav: ByteArray): String {
        val transcriber = transcriberFor(spec, dir) ?: return "This model cannot run in this build."
        // Skip the WAV header: audio starts after the "data" chunk header.
        var start = 44
        var i = 12
        while (i + 8 <= sampleWav.size && i < 4096) {
            if (sampleWav[i] == 0x64.toByte() &&
                sampleWav[i + 1] == 0x61.toByte() &&
                sampleWav[i + 2] == 0x74.toByte() &&
                sampleWav[i + 3] == 0x61.toByte()
            ) {
                start = i + 8
                break
            }
            i++
        }
        val pcm = sampleWav.copyOfRange(minOf(start, sampleWav.size), sampleWav.size)
        val loadStart = timeSource.markNow()
        transcriber.load()
        val loadMs = loadStart.elapsedNow().inWholeMilliseconds
        val runStart = timeSource.markNow()
        val text = transcriber.transcribe(pcm, 16000)
        val runMs = runStart.elapsedNow().inWholeMilliseconds
        val seconds = fixed1(pcm.size / 32000.0)
        return "Heard: \"${text.trim()}\"\n\n" +
            "Loaded in ${fixed1(loadMs / 1000.0)} s. Transcribed $seconds s of speech in " +
            "${fixed1(runMs / 1000.0)} s."
    }

    /**
     * The speech-to-text engine for [sttModelId]: the model chosen on the
     * Models screen when it is installed, otherwise the phone's recogniser.
     */
    fun speechToText(sttModelId: String?): SpeechToText {
        val system = platform.systemSpeechToText
        if (sttModelId == null || !platform.runsModels) return system
        val spec = manager.spec(sttModelId)
        val dir = manager.installedPath(sttModelId)
        if (spec == null || dir == null) return system
        val transcriber = transcriberFor(spec, dir) ?: return system
        return PcmSpeechToText(mic = platform.micSource, transcriber = transcriber)
    }

    /**
     * The voice for [ttsModelId]: the downloaded one chosen on the Models
     * screen when it is installed, otherwise the phone's text-to-speech.
     */
    fun textToSpeech(ttsModelId: String?): TextToSpeech {
        val system = platform.systemTextToSpeech
        if (ttsModelId == null || !platform.runsModels) return system
        val spec = manager.spec(ttsModelId)
        val dir = manager.installedPath(ttsModelId)
        if (spec == null || dir == null) return system
        return when (spec.runtime) {
            ModelRuntime.sherpaPiper, ModelRuntime.sherpaKokoro -> NeuralTextToSpeech(
                id = spec.id,
                label = spec.name,
                synthesizer = SherpaSynthesizer(spec = spec, dir = dir, backend = platform.sherpa),
                player = platform.pcmPlayer,
                scope = scope,
                languages = spec.languageCodes,
            )
            ModelRuntime.litertLfm3Voice -> {
                // The voice reads the recognition entry's model file as well.
                val paths = lfm3VoicePaths() ?: return system
                Lfm3TextToSpeech(spec = spec, paths = paths, backend = platform.lfm3)
            }
            else -> system
        }
    }

    /** Where LFM3 Omni's files are when both of its parts are installed. */
    fun lfm3VoicePaths(): Lfm3Paths? {
        val base = manager.spec(ModelIds.lfm3Omni)
        val baseDir = manager.installedPath(ModelIds.lfm3Omni)
        val voiceDir = manager.installedPath(ModelIds.lfm3OmniVoice)
        if (base == null || baseDir == null || voiceDir == null) return null
        return Lfm3Paths.of(base, baseDir, voiceDir = voiceDir)
    }

    /**
     * What actually speaks: the chosen voice, with the phone's own voice
     * standing in for sentences in a language the chosen one cannot read.
     */
    fun voiceOutput(tts: TextToSpeech): TextToSpeech =
        LanguageRoutingTextToSpeech(primary = tts, fallback = platform.systemTextToSpeech)

    /**
     * The installed model that can act as the voice companion (word spoken
     * updates, rewrite replies for listening), or null when none is installed.
     */
    fun companionSpec(): ModelSpec? {
        if (!platform.runsModels) return null
        for (spec in manager.catalog) {
            if (spec.writesText && spec.available && manager.installedPath(spec.id) != null) {
                return spec
            }
        }
        return null
    }

    /**
     * The voice companion: the installed model, unless the user has switched
     * rewriting off in Settings ([rewriteReplies] false).
     */
    fun companionModel(rewriteReplies: Boolean): CompanionModel? {
        if (!rewriteReplies) return null
        val spec = companionSpec() ?: return null
        val dir = manager.installedPath(spec.id) ?: return null
        return when (spec.runtime) {
            ModelRuntime.litertGemma -> GemmaCompanion(
                id = spec.id,
                label = spec.name,
                modelPath = GemmaTranscriber.modelPath(spec, dir),
                runtime = gemma,
            )
            else -> null
        }
    }

    /** How fast LFM3 Omni's voice runs on this phone, once measured. */
    suspend fun lfm3Speed(): Lfm3Speed? {
        val paths = lfm3VoicePaths() ?: return null
        return Lfm3Speed.read(platform.lfm3, paths.workDir)
    }

    /** Runs the LFM3 voice speed test. */
    suspend fun lfm3Benchmark(): Map<String, Any?> {
        val paths = lfm3VoicePaths()
        val spec = manager.spec(ModelIds.lfm3OmniVoice)
        if (paths == null || spec == null) {
            throw IllegalStateException("LFM3 Omni is not fully downloaded.")
        }
        val engine = Lfm3TextToSpeech(spec = spec, paths = paths, backend = platform.lfm3)
        try {
            return engine.benchmark()
        } finally {
            engine.dispose()
        }
    }

    private fun fixed1(value: Double): String {
        val tenths = (value * 10).roundToLong()
        return "${tenths / 10}.${tenths % 10}"
    }
}
