package dev.hermesvoice.platform

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech.LANG_AVAILABLE
import android.speech.tts.TextToSpeech.QUEUE_FLUSH
import android.speech.tts.TextToSpeech.SUCCESS
import android.speech.tts.UtteranceProgressListener
import dev.hermesvoice.voice.SpeechEngineException
import dev.hermesvoice.voice.TextToSpeech
import dev.hermesvoice.voice.VoiceLanguages
import dev.hermesvoice.voice.languageCodeOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume

/**
 * The platform's text-to-speech voice ([android.speech.tts.TextToSpeech]).
 *
 * Safe to call from any thread; the platform engine's callbacks arrive on its own threads.
 */
class AndroidTextToSpeech(private val context: Context) : TextToSpeech, VoiceLanguages {

    private val lock = Any()
    private var engine: android.speech.tts.TextToSpeech? = null

    @Volatile
    private var languageSet: Set<String> = emptySet()

    private var language: String? = null
    private class Utterance(val id: String, val onStart: (() -> Unit)?) {
        val done = CompletableDeferred<Unit>()
    }

    private var speaking: Utterance? = null

    /**
     * The languages the phone has a voice for. Empty until the engine has answered (and when it
     * does not say).
     */
    override val languages: Set<String> get() = languageSet

    override val id: String get() = "system"

    override val label: String get() = "Android text-to-speech"

    override suspend fun prepare(): Boolean {
        if (synchronized(lock) { engine } != null) return true
        val created = try {
            suspendCancellableCoroutine<android.speech.tts.TextToSpeech?> { cont ->
                var tts: android.speech.tts.TextToSpeech? = null
                tts = android.speech.tts.TextToSpeech(context) { status ->
                    if (cont.isActive) {
                        if (status == SUCCESS) {
                            cont.resume(tts)
                        } else {
                            tts?.shutdown()
                            cont.resume(null)
                        }
                    }
                }
                cont.invokeOnCancellation { tts?.shutdown() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw SpeechEngineException("Could not start text-to-speech: $e")
        } ?: throw SpeechEngineException("Could not start text-to-speech: the engine did not initialise.")

        synchronized(lock) {
            if (engine != null) {
                created.shutdown()
                return true
            }
            try {
                created.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                created.setOnUtteranceProgressListener(listener)
            } catch (e: Exception) {
                created.shutdown()
                throw SpeechEngineException("Could not start text-to-speech: $e")
            }
            engine = created
        }
        loadLanguages(created)
        return true
    }

    private fun loadLanguages(tts: android.speech.tts.TextToSpeech) {
        try {
            val locales = tts.availableLanguages ?: return
            languageSet = locales.mapNotNull { languageCodeOf(it.toLanguageTag()) }.toSet()
        } catch (_: Exception) {
            // Unknown stays "anything".
        }
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            println("HermesVoice: android_tts playback_started")
            val notify = synchronized(lock) {
                speaking?.takeIf { it.id == utteranceId }?.onStart
            }
            notify?.invoke()
        }

        override fun onDone(utteranceId: String?) = complete(utteranceId)

        override fun onStop(utteranceId: String?, interrupted: Boolean) = complete(utteranceId)

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = completeWithError(
            utteranceId,
            SpeechEngineException("Speech output failed: error"),
        )

        override fun onError(utteranceId: String?, errorCode: Int) {
            println("HermesVoice: android_tts error code=$errorCode")
            completeWithError(utteranceId, SpeechEngineException("Speech output failed: $errorCode"))
        }
    }

    override suspend fun speak(text: String, locale: String?) = speakUtterance(text, locale, null)

    override suspend fun speakPreview(text: String, onPlaybackStarted: () -> Unit) =
        speakUtterance(text, null, onPlaybackStarted)

    private suspend fun speakUtterance(text: String, locale: String?, onPlaybackStarted: (() -> Unit)?) {
        if (text.trim().isEmpty()) return
        prepare()
        val tts = synchronized(lock) { engine } ?: return
        // Only one utterance at a time.
        complete(null)
        if (locale != null && locale != language) {
            try {
                val target = Locale.forLanguageTag(locale.replace('_', '-'))
                if (tts.isLanguageAvailable(target) >= LANG_AVAILABLE) {
                    tts.setLanguage(target)
                    language = locale
                }
            } catch (_: Exception) {
                // Keep the current voice.
            }
        }
        val utterance = Utterance(UUID.randomUUID().toString(), onPlaybackStarted)
        synchronized(lock) { speaking = utterance }
        try {
            val result = tts.speak(text, QUEUE_FLUSH, null, utterance.id)
            if (result != SUCCESS) {
                completeWithError(
                    null,
                    SpeechEngineException("The text-to-speech engine refused to speak."),
                )
            }
        } catch (e: Exception) {
            completeWithError(null, SpeechEngineException("Speech output failed: $e"))
        }
        try {
            utterance.done.await()
        } catch (e: CancellationException) {
            try {
                tts.stop()
            } catch (_: Exception) {
            }
            complete(null)
            throw e
        }
    }

    /** Releases the pending speak(); a null [utteranceId] means whatever is pending. */
    private fun takePending(utteranceId: String?): Utterance? = synchronized(lock) {
        if (utteranceId != null && utteranceId != speaking?.id) return@synchronized null
        speaking.also { speaking = null }
    }

    private fun complete(utteranceId: String?) {
        takePending(utteranceId)?.done?.complete(Unit)
    }

    private fun completeWithError(utteranceId: String?, e: SpeechEngineException) {
        takePending(utteranceId)?.done?.completeExceptionally(e)
    }

    override suspend fun stop() {
        try {
            synchronized(lock) { engine }?.stop()
        } finally {
            complete(null)
        }
    }

    override suspend fun dispose() {
        stop()
        val tts = synchronized(lock) { engine.also { engine = null } }
        try {
            tts?.shutdown()
        } catch (_: Exception) {
        }
    }
}
