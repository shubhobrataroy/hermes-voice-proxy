package dev.hermesvoice.platform

import dev.hermesvoice.voice.SpeechEngineException
import dev.hermesvoice.voice.TextToSpeech
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVSpeechBoundary
import platform.AVFAudio.AVSpeechSynthesizer
import platform.AVFAudio.AVSpeechSynthesizerDelegateProtocol
import platform.AVFAudio.AVSpeechSynthesisVoice
import platform.AVFAudio.AVSpeechUtterance
import platform.AVFAudio.setActive
import platform.darwin.NSObject

/** The iOS voice, through `AVSpeechSynthesizer`. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class IosTextToSpeech : TextToSpeech {
    override val id: String = "system"
    override val label: String = "iOS text-to-speech"

    private val synthesizer = AVSpeechSynthesizer()
    private var speaking: CompletableDeferred<Unit>? = null
    private var onStart: (() -> Unit)? = null

    // The synthesizer holds its delegate weakly, so this object must be kept here.
    private val delegate = object : NSObject(), AVSpeechSynthesizerDelegateProtocol {
        @kotlinx.cinterop.ObjCSignatureOverride
        override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didStartSpeechUtterance: AVSpeechUtterance) {
            onStart?.invoke()
        }

        @kotlinx.cinterop.ObjCSignatureOverride
        override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didFinishSpeechUtterance: AVSpeechUtterance) {
            speaking?.complete(Unit)
        }

        @kotlinx.cinterop.ObjCSignatureOverride
        override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didCancelSpeechUtterance: AVSpeechUtterance) {
            speaking?.complete(Unit)
        }
    }

    private var ready = false

    override suspend fun prepare(): Boolean {
        if (ready) return true
        try {
            val session = AVAudioSession.sharedInstance()
            session.setCategory(AVAudioSessionCategoryPlayback, error = null)
            session.setActive(true, error = null)
            synthesizer.delegate = delegate
            ready = true
        } catch (e: Throwable) {
            throw SpeechEngineException("Could not start text-to-speech: $e")
        }
        return ready
    }

    override suspend fun speak(text: String, locale: String?) = speakUtterance(text, locale, null)

    override suspend fun speakPreview(text: String, onPlaybackStarted: () -> Unit) =
        speakUtterance(text, null, onPlaybackStarted)

    private suspend fun speakUtterance(text: String, locale: String?, onPlaybackStarted: (() -> Unit)?) {
        if (text.isBlank()) return
        prepare()
        withContext(Dispatchers.Main) {
            // Only one utterance at a time.
            speaking?.complete(Unit)
            val done = CompletableDeferred<Unit>()
            speaking = done
            val utterance = AVSpeechUtterance(string = text)
            onStart = onPlaybackStarted?.let { callback ->
                { if (speaking === done) callback() }
            }
            if (locale != null) {
                AVSpeechSynthesisVoice.voiceWithLanguage(locale)?.let { utterance.voice = it }
            }
            synthesizer.speakUtterance(utterance)
            try {
                done.await()
            } finally {
                if (speaking === done) {
                    onStart = null
                    speaking = null
                }
                if (!done.isCompleted) synthesizer.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
            }
        }
    }

    override suspend fun stop() {
        withContext(Dispatchers.Main) {
            synthesizer.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
            speaking?.complete(Unit)
        }
    }

    override suspend fun dispose() = stop()
}
