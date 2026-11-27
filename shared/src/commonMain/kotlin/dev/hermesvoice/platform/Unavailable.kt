package dev.hermesvoice.platform

import dev.hermesvoice.voice.SpeechEngineException
import dev.hermesvoice.voice.SpeechToText
import dev.hermesvoice.voice.SttEvent
import dev.hermesvoice.voice.TextToSpeech
import dev.hermesvoice.voice.audio.MicSource
import dev.hermesvoice.voice.engines.PcmPlayer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import okio.IOException
import okio.Path

private const val MODEL_RECOGNISERS_UNAVAILABLE = "Model-based recognisers are not available on this device."
private const val NEURAL_VOICES_UNAVAILABLE = "Neural voices are not available on this device."

/** A recogniser that is not there on this platform; listening fails with [reason]. */
class UnavailableSpeechToText(private val reason: String) : SpeechToText {
    override val id: String = "system"
    override val label: String = "Speech recognition (unavailable)"

    override suspend fun prepare(): Boolean = false

    override fun listen(locale: String?): Flow<SttEvent> = flow { throw SpeechEngineException(reason) }

    override suspend fun stop() {}

    override suspend fun cancel() {}

    override suspend fun dispose() {}
}

/** A voice that is not there on this platform; speaking fails with [reason]. */
class UnavailableTextToSpeech(private val reason: String) : TextToSpeech {
    override val id: String = "system"
    override val label: String = "Text-to-speech (unavailable)"

    override suspend fun prepare(): Boolean = false

    override suspend fun speak(text: String, locale: String?) {
        throw SpeechEngineException(reason)
    }

    override suspend fun stop() {}

    override suspend fun dispose() {}
}

/** No raw microphone capture on this platform. */
object UnavailableMicSource : MicSource {
    override val sampleRate: Int = 16000

    override fun open(): Flow<ByteArray> = flow { throw SpeechEngineException(MODEL_RECOGNISERS_UNAVAILABLE) }
}

/** No raw PCM playback on this platform. */
object UnavailablePcmPlayer : PcmPlayer {
    override suspend fun play(samples: FloatArray, sampleRate: Int) {
        throw SpeechEngineException(NEURAL_VOICES_UNAVAILABLE)
    }

    override suspend fun stop() {}
}

/** Model archives cannot be unpacked on this platform. */
object UnsupportedArchiveExtractor : ArchiveExtractor {
    override suspend fun extractTarBz2(archive: Path, outDir: Path) {
        throw IOException("Model archives cannot be unpacked on this device.")
    }
}
