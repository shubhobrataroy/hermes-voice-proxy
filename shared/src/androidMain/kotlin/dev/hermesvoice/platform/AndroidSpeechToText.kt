package dev.hermesvoice.platform

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import dev.hermesvoice.voice.SpeechEngineException
import dev.hermesvoice.voice.SpeechToText
import dev.hermesvoice.voice.SttEvent
import dev.hermesvoice.voice.SttFinal
import dev.hermesvoice.voice.SttLevel
import dev.hermesvoice.voice.SttPartial
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Microphone level, 0..1, from the recogniser's RMS in dB (Android reports roughly -2..10). */
internal fun sttLevelFromDb(db: Float): Double = ((db + 2.0) / 12.0).coerceIn(0.0, 1.0)

/** What a recogniser error means for the caller. */
internal sealed interface SttErrorOutcome {
    /** Silence or unintelligible audio: a normal, empty utterance. */
    data object EmptyFinal : SttErrorOutcome

    data class Failure(val exception: SpeechEngineException) : SttErrorOutcome
}

private const val PERMISSION_MESSAGE = "Microphone permission is needed to listen."

/** Shortest pause between the end of one utterance and starting the next. */
private const val RESTART_GAP_MS = 400L

internal fun sttErrorName(code: Int): String = when (code) {
    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "error_network_timeout"
    SpeechRecognizer.ERROR_NETWORK -> "error_network"
    SpeechRecognizer.ERROR_AUDIO -> "error_audio_error"
    SpeechRecognizer.ERROR_SERVER -> "error_server"
    SpeechRecognizer.ERROR_CLIENT -> "error_client"
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "error_speech_timeout"
    SpeechRecognizer.ERROR_NO_MATCH -> "error_no_match"
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "error_busy"
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "error_permission"
    SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "error_too_many_requests"
    SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "error_server_disconnected"
    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "error_language_not_supported"
    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "error_language_unavailable"
    SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT -> "error_cannot_check_support"
    else -> "error_unknown ($code)"
}

internal fun sttErrorOutcome(errorName: String): SttErrorOutcome = when (errorName) {
    "error_no_match", "error_speech_timeout" -> SttErrorOutcome.EmptyFinal
    "error_permission", "error_insufficient_permissions" -> SttErrorOutcome.Failure(
        SpeechEngineException(PERMISSION_MESSAGE, permissionDenied = true),
    )
    "error_language_not_supported", "error_language_unavailable" -> SttErrorOutcome.Failure(
        SpeechEngineException("This language is not available for speech recognition on this phone."),
    )
    "error_network", "error_network_timeout", "error_server", "error_server_disconnected" ->
        SttErrorOutcome.Failure(
            SpeechEngineException(
                "Speech recognition needs its offline language pack or a network connection.",
            ),
        )
    else -> SttErrorOutcome.Failure(SpeechEngineException("Speech recognition error ($errorName)."))
}

/**
 * Android's built-in speech recogniser ([SpeechRecognizer]).
 *
 * The platform service owns the microphone and does its own end-of-speech detection. With
 * [preferOnDevice] the recogniser is asked to stay offline (works when the language pack is
 * installed on the phone).
 *
 * Threading: every [SpeechRecognizer] call is made on the main thread, whichever thread the
 * caller is on, so the object and its methods may be used from any coroutine.
 */
class AndroidSpeechToText(
    private val context: Context,
    /**
     * Force offline recognition. Fails on phones without the offline language pack, so it is off
     * by default; the system recogniser still prefers on-device models when it has them.
     */
    private val preferOnDevice: Boolean = false,
    /** Silence that ends the utterance. */
    private val pauseFor: Duration = 2.seconds,
    /** Hard cap on one utterance. */
    private val listenFor: Duration = 60.seconds,
) : SpeechToText {

    private class Session(val scope: ProducerScope<SttEvent>, val recognizer: SpeechRecognizer) {
        var lastWords: String = ""
    }

    // Main thread only.
    private var active: Session? = null
    private var shared: SpeechRecognizer? = null
    private var lastEndedAt = 0L

    override val id: String get() = "system"

    override val label: String get() = "Android speech recognition"

    override suspend fun prepare(): Boolean = withContext(Dispatchers.Main.immediate) {
        try {
            SpeechRecognizer.isRecognitionAvailable(context)
        } catch (e: Exception) {
            throw SpeechEngineException("Could not start speech recognition: $e")
        }
    }

    override fun listen(locale: String?): Flow<SttEvent> = callbackFlow {
        // One utterance at a time: a new listen replaces the previous one.
        active?.scope?.close()
        active = null

        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw SpeechEngineException(PERMISSION_MESSAGE, permissionDenied = true)
        }

        val recognizer = try {
            recognizer()
        } catch (e: Exception) {
            throw SpeechEngineException("Listening failed: $e")
        }
        val session = Session(this, recognizer)
        active = session
        var doneJob: Job? = null
        var finished = false

        // The recogniser has stopped by itself. Recorded here, not when the flow is torn down:
        // the collector may start the next listen before this flow's clean-up has run.
        fun ended() {
            finished = true
            doneJob?.cancel()
            lastEndedAt = SystemClock.elapsedRealtime()
            if (active === session) active = null
        }

        fun finish(text: String, source: String) {
            if (finished) return
            ended()
            val queued = trySend(SttFinal(text)).isSuccess
            println("HermesVoice: android_stt final source=$source empty=${text.isBlank()} queued=$queued")
            close()
        }

        fun fail(e: SpeechEngineException) {
            if (finished) return
            ended()
            close(e)
        }

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (!finished) println("HermesVoice: android_stt ready")
            }
            override fun onBeginningOfSpeech() {
                if (!finished) println("HermesVoice: android_stt speech_detected")
            }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit

            override fun onRmsChanged(rmsdB: Float) {
                if (!finished) trySend(SttLevel(sttLevelFromDb(rmsdB)))
            }

            override fun onEndOfSpeech() {
                // "Done" without a final result yet: give a late one a moment to arrive first.
                if (finished || doneJob != null) return
                doneJob = launch {
                    delay(250.milliseconds)
                    finish(session.lastWords, source = "partial_after_end_of_speech")
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (finished) return
                val text = firstResult(partialResults) ?: return
                session.lastWords = text
                if (text.isNotEmpty()) trySend(SttPartial(text))
            }

            override fun onResults(results: Bundle?) {
                val text = firstResult(results) ?: session.lastWords
                session.lastWords = text
                finish(text, source = "results")
            }

            override fun onError(error: Int) {
                if (finished) return
                val name = sttErrorName(error)
                println("HermesVoice: android_stt error code=$error name=$name")
                when (val outcome = sttErrorOutcome(name)) {
                    SttErrorOutcome.EmptyFinal -> finish(session.lastWords, source = name)
                    is SttErrorOutcome.Failure -> fail(outcome.exception)
                }
            }
        })

        // The recognition service needs a moment to wind down the utterance before; started
        // straight after one ended (a quiet timeout followed by a hands-free retry), it fails
        // at once with a language error.
        val sinceLast = SystemClock.elapsedRealtime() - lastEndedAt
        if (sinceLast < RESTART_GAP_MS) delay(RESTART_GAP_MS - sinceLast)

        try {
            recognizer.startListening(recognizerIntent(locale))
        } catch (e: Exception) {
            fail(SpeechEngineException("Listening failed: $e"))
        }

        // Hard cap on one utterance; the recogniser then answers with its final result.
        val capJob = launch {
            delay(listenFor)
            if (!finished) {
                println("HermesVoice: android_stt listen_limit")
                recognizer.stopListening()
            }
        }

        awaitClose {
            capJob.cancel()
            doneJob?.cancel()
            if (active === session) active = null
            // Only an utterance cut short still has the recogniser running. One that ended by
            // itself must not be cancelled here: the recogniser is shared, and by now it may
            // already be listening for the next utterance.
            if (!finished) {
                finished = true
                try {
                    recognizer.cancel()
                } catch (_: Exception) {
                }
                lastEndedAt = SystemClock.elapsedRealtime()
            }
        }
        // RMS and partial updates can be dropped under load. Keep the final event
        // even if the collector has not drained those updates yet.
    }.buffer(capacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        .flowOn(Dispatchers.Main.immediate)

    /**
     * The one recogniser this engine keeps for its whole life. Destroying it after each
     * utterance and creating another for the next unbinds and rebinds the recognition service
     * back to back, and the late unbind then cancels the listen that has just started.
     */
    private fun recognizer(): SpeechRecognizer =
        shared ?: (
            if (preferOnDevice && Build.VERSION.SDK_INT >= 33 &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            ) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
            ).also { shared = it }

    private fun firstResult(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    private fun recognizerIntent(locale: String?): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOnDevice)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            if (locale != null) {
                val tag = locale.replace('_', '-')
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, tag)
            }
            // The recogniser reads these as Int and silently ignores a Long.
            val silence = pauseFor.inWholeMilliseconds.toInt()
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, silence)
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                silence,
            )
            if (Build.VERSION.SDK_INT >= 33) {
                putExtra(
                    RecognizerIntent.EXTRA_ENABLE_FORMATTING,
                    RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY,
                )
            }
        }

    override suspend fun stop() {
        // The recogniser answers with a final result (or "done"), which ends the flow through
        // the normal path.
        withContext(Dispatchers.Main.immediate) {
            val session = active ?: return@withContext
            try {
                session.recognizer.stopListening()
            } catch (_: Exception) {
            }
        }
    }

    override suspend fun cancel() {
        withContext(Dispatchers.Main.immediate) {
            val session = active
            active = null
            session?.scope?.close()
        }
    }

    override suspend fun dispose() {
        cancel()
        withContext(Dispatchers.Main.immediate) {
            shared?.destroy()
            shared = null
        }
    }
}
