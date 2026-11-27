package dev.hermesvoice.platform

import dev.hermesvoice.voice.SpeechEngineException
import dev.hermesvoice.voice.SpeechToText
import dev.hermesvoice.voice.SttEvent
import dev.hermesvoice.voice.SttFinal
import dev.hermesvoice.voice.SttLevel
import dev.hermesvoice.voice.SttPartial
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryOptionAllowBluetooth
import platform.AVFAudio.setActive
import platform.Foundation.NSLocale
import platform.Speech.SFSpeechAudioBufferRecognitionRequest
import platform.Speech.SFSpeechRecognitionTask
import platform.Speech.SFSpeechRecognizer
import platform.Speech.SFSpeechRecognizerAuthorizationStatus

private const val PERMISSION_MESSAGE = "Microphone permission is needed to listen."

/**
 * The iOS speech recogniser (`SFSpeechRecognizer` fed by an `AVAudioEngine` tap).
 *
 * Utterances end when the recogniser reports its final result, when [silenceAfterWords] pass
 * without a new partial after something was heard, or on [stop].
 */
@OptIn(ExperimentalForeignApi::class)
class IosSpeechToText(
    private val silenceAfterWords: Duration = 1400.milliseconds,
    private val stopGrace: Duration = 1500.milliseconds,
) : SpeechToText {
    override val id: String = "system"
    override val label: String = "iOS speech recognition"

    private sealed interface Raw {
        data class Level(val level: Double) : Raw
        data class Partial(val text: String) : Raw
        data class Final(val text: String) : Raw
        data class Failed(val error: SpeechEngineException) : Raw
        data object Stop : Raw
        data object Cancel : Raw
    }

    private var current: Channel<Raw>? = null

    override suspend fun prepare(): Boolean {
        val status = suspendCoroutine<SFSpeechRecognizerAuthorizationStatus> { continuation ->
            SFSpeechRecognizer.requestAuthorization { continuation.resume(it) }
        }
        if (status != SFSpeechRecognizerAuthorizationStatus.SFSpeechRecognizerAuthorizationStatusAuthorized) {
            throw SpeechEngineException(PERMISSION_MESSAGE, permissionDenied = true)
        }
        return true
    }

    override fun listen(locale: String?): Flow<SttEvent> = flow {
        // One utterance at a time: a new listen replaces the previous one.
        current?.trySend(Raw.Cancel)
        val events = Channel<Raw>(Channel.UNLIMITED)
        current = events

        val recognizer = if (locale != null) {
            SFSpeechRecognizer(locale = NSLocale(localeIdentifier = locale.replace('_', '-')))
        } else {
            SFSpeechRecognizer()
        }
        if (!recognizer.isAvailable()) {
            current = null
            throw SpeechEngineException(
                "This language is not available for speech recognition on this phone.",
            )
        }

        val request = SFSpeechAudioBufferRecognitionRequest()
        request.shouldReportPartialResults = true
        val engine = AVAudioEngine()
        var task: SFSpeechRecognitionTask? = null

        fun teardown() {
            try {
                engine.inputNode.removeTapOnBus(0u)
                if (engine.isRunning()) engine.stop()
                request.endAudio()
                task?.cancel()
            } catch (_: Throwable) {
            }
        }

        try {
            val session = AVAudioSession.sharedInstance()
            val configured = session.setCategory(
                AVAudioSessionCategoryPlayAndRecord,
                withOptions = AVAudioSessionCategoryOptionDefaultToSpeaker or AVAudioSessionCategoryOptionAllowBluetooth,
                error = null,
            )
            if (!configured || !session.setActive(true, error = null)) {
                throw SpeechEngineException("Listening failed: the audio session could not be started.")
            }

            val input = engine.inputNode
            val format = input.outputFormatForBus(0u)
            input.installTapOnBus(0u, 1024u, format) { buffer, _ ->
                if (buffer == null) return@installTapOnBus
                request.appendAudioPCMBuffer(buffer)
                val frames = buffer.frameLength.toInt()
                val channel = buffer.floatChannelData?.get(0)
                if (channel != null && frames > 0) {
                    var sum = 0.0
                    for (i in 0 until frames) {
                        val s = channel[i].toDouble()
                        sum += s * s
                    }
                    events.trySend(Raw.Level(rmsToLevel(kotlin.math.sqrt(sum / frames))))
                }
            }

            task = recognizer.recognitionTaskWithRequest(request) { result, error ->
                if (result != null) {
                    val text = result.bestTranscription.formattedString
                    events.trySend(if (result.isFinal()) Raw.Final(text) else Raw.Partial(text))
                } else if (error != null) {
                    events.trySend(Raw.Failed(mapError(error.code, error.localizedDescription)))
                }
            }

            engine.prepare()
            if (!engine.startAndReturnError(null)) {
                throw SpeechEngineException("Listening failed: the microphone could not be started.")
            }
        } catch (e: SpeechEngineException) {
            teardown()
            current = null
            throw e
        } catch (e: Throwable) {
            teardown()
            current = null
            throw SpeechEngineException("Listening failed: $e")
        }

        val clock = TimeSource.Monotonic
        var lastWords = ""
        var deadline: TimeSource.Monotonic.ValueTimeMark? = null
        var finished = false
        try {
            while (!finished) {
                val limit = deadline
                val event = if (limit == null) {
                    events.receive()
                } else {
                    val remaining = -limit.elapsedNow()
                    withTimeoutOrNull(if (remaining.isPositive()) remaining else Duration.ZERO) { events.receive() }
                }
                when (event) {
                    null -> {
                        emit(SttFinal(lastWords))
                        finished = true
                    }
                    is Raw.Level -> emit(SttLevel(event.level))
                    is Raw.Partial -> {
                        lastWords = event.text
                        if (lastWords.isNotEmpty()) {
                            emit(SttPartial(lastWords))
                            deadline = clock.markNow() + silenceAfterWords
                        }
                    }
                    is Raw.Final -> {
                        emit(SttFinal(event.text.ifEmpty { lastWords }))
                        finished = true
                    }
                    is Raw.Failed -> {
                        // Silence or an unintelligible utterance is a normal, empty result.
                        if (event.error.message == NO_SPEECH || event.error.message == CANCELLED) {
                            emit(SttFinal(lastWords))
                            finished = true
                        } else {
                            throw event.error
                        }
                    }
                    Raw.Stop -> {
                        // The recogniser answers with its final result; if it does not, take
                        // what was heard after a short grace period.
                        request.endAudio()
                        if (engine.isRunning()) engine.stop()
                        deadline = clock.markNow() + stopGrace
                    }
                    Raw.Cancel -> finished = true
                }
            }
        } finally {
            teardown()
            if (current === events) current = null
            events.close()
        }
    }

    override suspend fun stop() {
        current?.trySend(Raw.Stop)
    }

    override suspend fun cancel() {
        current?.trySend(Raw.Cancel)
    }

    override suspend fun dispose() = cancel()

    private fun mapError(code: Long, description: String): SpeechEngineException = when (code) {
        // kAFAssistantErrorDomain 1110: no speech detected.
        1110L -> SpeechEngineException(NO_SPEECH)
        // 216 / 301: recognition cancelled or the request was ended by us.
        216L, 301L -> SpeechEngineException(CANCELLED)
        203L, 1101L, 1107L -> SpeechEngineException(
            "Speech recognition needs its offline language pack or a network connection.",
        )
        else -> SpeechEngineException("Speech recognition error ($description).")
    }

    private companion object {
        const val NO_SPEECH = "no-speech"
        const val CANCELLED = "cancelled"
    }
}
