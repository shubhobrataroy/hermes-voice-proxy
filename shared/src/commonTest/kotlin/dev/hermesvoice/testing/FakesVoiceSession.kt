package dev.hermesvoice.testing

import dev.hermesvoice.chat.AgentActivity
import dev.hermesvoice.chat.ConversationActions
import dev.hermesvoice.chat.MessageOrigin
import dev.hermesvoice.voice.SpeechToText
import dev.hermesvoice.voice.SttEvent
import dev.hermesvoice.voice.SttFinal
import dev.hermesvoice.voice.TextToSpeech
import dev.hermesvoice.voice.PrefetchingTextToSpeech
import dev.hermesvoice.voice.VoiceLanguages
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow

/**
 * Recogniser the test drives through [current], the open listen's channel
 * (null when no listen is open). [hear] ends the open listen with a final
 * transcript; [stop] ends it with "stopped early"; [cancel] closes it.
 */
class ScriptedStt : SpeechToText {
    var current: Channel<SttEvent>? = null
    var listenCount = 0
    var stopCount = 0
    var cancelCount = 0
    var available = true
    var pendingPreparation: CompletableDeferred<Boolean>? = null
    var lastLocale: String? = null

    override val id: String get() = "fake"
    override val label: String get() = "Fake STT"

    override suspend fun prepare(): Boolean = pendingPreparation?.await() ?: available

    override fun listen(locale: String?): Flow<SttEvent> {
        listenCount++
        lastLocale = locale
        val c = Channel<SttEvent>(Channel.UNLIMITED)
        current = c
        return flow { for (event in c) emit(event) }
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

/**
 * A stream of text the test feeds by hand. [flow] can be collected once at a
 * time; [listening] says whether somebody is collecting right now.
 */
class ReplyFeed {
    private val channel = Channel<String>(Channel.UNLIMITED)

    var listening = false
        private set

    val flow: Flow<String> = flow {
        listening = true
        try {
            for (delta in channel) emit(delta)
        } finally {
            listening = false
        }
    }

    fun add(text: String) {
        channel.trySend(text)
    }

    /** Ends the stream normally. */
    fun close() {
        channel.close()
    }

    /** Ends the stream with [error], after whatever was added before. */
    fun fail(error: Throwable) {
        channel.close(error)
    }
}

/** A voice that says which languages it reads and records what it was given. */
class LangTts(override val languages: Set<String>) : TextToSpeech, VoiceLanguages {
    val spoken: MutableList<String> = mutableListOf()
    val locales: MutableList<String?> = mutableListOf()

    override val id: String get() = "lang"
    override val label: String get() = "Lang TTS"

    override suspend fun prepare(): Boolean = true

    override suspend fun speak(text: String, locale: String?) {
        locales.add(locale)
        spoken.add(text)
    }

    override suspend fun stop() {}

    override suspend fun dispose() {}
}

/** A voice with no language list that takes prefetch hints, like LFM3's. */
class PrefetchTts : TextToSpeech, PrefetchingTextToSpeech {
    val spoken: MutableList<String> = mutableListOf()
    val prefetched: MutableList<String> = mutableListOf()
    var stops = 0

    override val id: String get() = "prefetch"
    override val label: String get() = "Prefetch TTS"

    override suspend fun prepare(): Boolean = true

    override suspend fun speak(text: String, locale: String?) {
        spoken.add(text)
    }

    override fun prefetch(text: String) {
        prefetched.add(text)
    }

    override suspend fun stop() {
        stops++
    }

    override suspend fun dispose() {}
}

/** [ConversationActions] that records what is sent and cancelled. */
class FakeConversation : ConversationActions {
    val sent: MutableList<Pair<String, MessageOrigin>> = mutableListOf()
    var cancels = 0

    /** What [send] streams back; empty unless a test sets it. */
    var reply: Flow<String> = emptyFlow()

    private val feed = MutableSharedFlow<AgentActivity>(extraBufferCapacity = 64)

    override val activity: SharedFlow<AgentActivity> get() = feed

    override fun send(text: String, origin: MessageOrigin): Flow<String> {
        sent.add(text to origin)
        return reply
    }

    override suspend fun cancel() {
        cancels++
    }

    override suspend fun newConversation() {}
}
