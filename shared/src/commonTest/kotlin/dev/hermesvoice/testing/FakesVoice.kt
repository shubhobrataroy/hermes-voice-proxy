package dev.hermesvoice.testing

import dev.hermesvoice.voice.SpeechToText
import dev.hermesvoice.voice.SttEvent
import dev.hermesvoice.voice.SttFinal
import dev.hermesvoice.voice.PrefetchingTextToSpeech
import dev.hermesvoice.voice.TextToSpeech
import dev.hermesvoice.voice.audio.MicSource
import dev.hermesvoice.voice.engines.PcmPlayer
import dev.hermesvoice.voice.engines.SynthesizedAudio
import dev.hermesvoice.voice.engines.Synthesizer
import dev.hermesvoice.voice.engines.Transcriber
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle

/** Lets every queued coroutine and zero-duration delay run. */
fun TestScope.settle() = advanceUntilIdle()

/** [ms] of a 220 Hz tone at [amplitude] (int16 units), 16 kHz PCM16 little-endian. */
fun tone(ms: Int, amplitude: Double): ByteArray {
    val n = 16 * ms
    val data = ByteArray(n * 2)
    for (i in 0 until n) {
        val v = (amplitude * sin(2 * PI * 220 * i / 16000)).roundToInt()
        data[i * 2] = v.toByte()
        data[i * 2 + 1] = (v shr 8).toByte()
    }
    return data
}

/** A [SpeechToText] that never hears anything. */
class FakeSpeechToText : SpeechToText {
    override val id: String get() = "fake"
    override val label: String get() = "Fake"

    override suspend fun prepare(): Boolean = true

    override fun listen(locale: String?): Flow<SttEvent> = flow { }

    override suspend fun stop() {}

    override suspend fun cancel() {}

    override suspend fun dispose() {}
}

/** Records what was spoken. */
class FakeTextToSpeech : TextToSpeech {
    val spoken: MutableList<String> = mutableListOf()

    /** When set, [speak] waits for it (to test the "Stop" state). */
    var gate: CompletableDeferred<Unit>? = null
    private var speaking = false

    override val id: String get() = "fake"
    override val label: String get() = "Fake"

    override suspend fun prepare(): Boolean = true

    override suspend fun speak(text: String, locale: String?) {
        spoken.add(text)
        speaking = true
        try {
            gate?.await()
        } finally {
            speaking = false
        }
    }

    override suspend fun stop() {
        val g = gate
        if (speaking && g != null && !g.isCompleted) g.complete(Unit)
    }

    override suspend fun dispose() {}
}

/** Scriptable recogniser: a listen is driven by the test through [hear]. */
class FakeStt : SpeechToText {
    private var current: Channel<SttEvent>? = null
    var listenCount = 0
        private set
    var stopCount = 0
        private set
    var cancelCount = 0
        private set
    var available = true
    var lastLocale: String? = null
        private set

    /** True while a listen is open. */
    val listening: Boolean get() = current != null

    override val id: String get() = "fake"
    override val label: String get() = "Fake STT"

    override suspend fun prepare(): Boolean = available

    override fun listen(locale: String?): Flow<SttEvent> {
        listenCount++
        lastLocale = locale
        val c = Channel<SttEvent>(Channel.UNLIMITED)
        current = c
        return c.receiveAsFlow()
    }

    /** Pushes any event into the open listen. */
    fun emit(event: SttEvent) {
        current!!.trySend(event)
    }

    /** Simulates the user saying [text] and pausing. */
    fun hear(text: String) {
        val c = current!!
        current = null
        c.trySend(SttFinal(text))
        c.close()
    }

    override suspend fun stop() {
        stopCount++
        if (current != null) hear("stopped early")
    }

    override suspend fun cancel() {
        cancelCount++
        val c = current
        current = null
        c?.close()
    }

    override suspend fun dispose() {}
}

/** Records what was spoken; each sentence lasts until [finishSentence] or [stop]. */
open class FakeTts : TextToSpeech {
    val spoken: MutableList<String> = mutableListOf()
    private var inFlight: CompletableDeferred<Unit>? = null
    var stopCount = 0
        private set
    var failWith: Throwable? = null

    override val id: String get() = "fake"
    override val label: String get() = "Fake TTS"

    override suspend fun prepare(): Boolean = true

    val isSpeaking: Boolean get() = inFlight != null

    override suspend fun speakPreview(text: String, onPlaybackStarted: () -> Unit) {
        failWith?.let { throw it }
        onPlaybackStarted()
        speak(text, null)
    }

    override suspend fun speak(text: String, locale: String?) {
        failWith?.let { throw it }
        spoken.add(text)
        val c = CompletableDeferred<Unit>()
        inFlight = c
        c.await()
    }

    /** Simulates the current sentence finishing playback. */
    fun finishSentence() {
        val c = inFlight
        inFlight = null
        c?.complete(Unit)
    }

    override suspend fun stop() {
        stopCount++
        finishSentence()
    }

    override suspend fun dispose() {}
}

/** [FakeTts] that also records prefetch hints, like the Kokoro and Piper voices. */
class FakePrefetchTts(override val lookAhead: Int = 1) : FakeTts(), PrefetchingTextToSpeech {
    val prefetched: MutableList<String> = mutableListOf()

    override fun prefetch(text: String) {
        prefetched.add(text)
    }
}

/** Microphone driven by the test through [channel]; [cancelled] once capture stopped. */
class FakeMic : MicSource {
    val channel = Channel<ByteArray>(Channel.UNLIMITED)
    var cancelled = false
        private set

    override val sampleRate: Int get() = 16000

    override fun open(): Flow<ByteArray> = flow {
        try {
            for (chunk in channel) emit(chunk)
        } finally {
            cancelled = true
        }
    }

    fun add(chunk: ByteArray) {
        channel.trySend(chunk)
    }
}

/** Returns [results] in order, then [fallback]; throws [failure] when set. */
class FakeTranscriber : Transcriber {
    var received: ByteArray? = null
    var calls = 0
    var failure: Throwable? = null
    val results: MutableList<String> = mutableListOf()
    var fallback = "hello world"

    override val id: String get() = "fake"
    override val label: String get() = "Fake"

    override suspend fun load(): Boolean = true

    override suspend fun unload() {}

    override suspend fun transcribe(pcm16: ByteArray, sampleRate: Int, locale: String?): String {
        received = pcm16
        calls++
        failure?.let { throw it }
        return if (results.isEmpty()) fallback else results.removeAt(0)
    }
}

/** Records synthesis requests. Can fail, or hold synthesis open until told. */
class FakeSynth : Synthesizer {
    var loadCount = 0
    var loadError: Throwable? = null
    var synthError: Throwable? = null

    /** When set, [synthesize] waits for this before returning audio. */
    var hold: CompletableDeferred<Unit>? = null
    val texts: MutableList<String> = mutableListOf()

    /** When set, [load] waits for this. */
    var loadHold: CompletableDeferred<Unit>? = null

    override suspend fun load() {
        loadCount++
        loadHold?.await()
        loadError?.let { throw it }
    }

    private val worker = kotlinx.coroutines.sync.Mutex()

    /** Virtual milliseconds each text takes to make (0: instant). */
    var delayMs: (String) -> Long = { 0L }

    /** Samples per clip; at 22050 Hz, 22050 is one second of speech. */
    var samples: Int = 100

    override suspend fun synthesize(text: String): SynthesizedAudio {
        texts.add(text)
        synthError?.let { throw it }
        hold?.await()
        val wait = delayMs(text)
        // Like the real backend, one clip is made at a time.
        if (wait > 0) worker.withLock { kotlinx.coroutines.delay(wait) }
        return SynthesizedAudio(FloatArray(samples), 22050)
    }
}

/** One clip handed to [FakePlayer.play]. */
data class PlayedClip(val length: Int, val sampleRate: Int)

/**
 * Records playback. Each [play] lasts until the test calls [finish] or
 * [stop] is called.
 */
class FakePlayer : PcmPlayer {
    val plays: MutableList<PlayedClip> = mutableListOf()
    var stopCount = 0
        private set
    var playError: Throwable? = null
    private var inFlight: CompletableDeferred<Unit>? = null

    override suspend fun play(samples: FloatArray, sampleRate: Int) {
        playError?.let { throw it }
        plays.add(PlayedClip(samples.size, sampleRate))
        val c = CompletableDeferred<Unit>()
        inFlight = c
        c.await()
    }

    /** Simulates the current clip reaching its end. */
    fun finish() {
        val c = inFlight
        inFlight = null
        c?.complete(Unit)
    }

    override suspend fun stop() {
        stopCount++
        finish()
    }
}
