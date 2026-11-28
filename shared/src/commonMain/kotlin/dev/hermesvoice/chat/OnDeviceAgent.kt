package dev.hermesvoice.chat

import dev.hermesvoice.hermes.ChatStreamDone
import dev.hermesvoice.hermes.ChatStreamEvent
import dev.hermesvoice.hermes.ChatStreamOpened
import dev.hermesvoice.hermes.ChatTextDelta
import dev.hermesvoice.hermes.ChatTurnMessage
import dev.hermesvoice.hermes.HermesCapabilities
import dev.hermesvoice.hermes.HermesEndpoint
import dev.hermesvoice.hermes.HermesApi
import dev.hermesvoice.hermes.HermesProtocolError
import dev.hermesvoice.voice.companion.CompanionException
import dev.hermesvoice.voice.companion.CompanionModel
import dev.hermesvoice.voice.companion.CompanionRequest
import kotlin.time.Duration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** The address an on-device turn reports; never a network address. */
const val ON_DEVICE_ENDPOINT = "on-device://this-phone"

/** Shown when phone-only mode has no on-device model to answer with. */
const val NO_ON_DEVICE_MODEL_MESSAGE =
    "No server is set up, and no on-device model is installed to answer. " +
        "Download Gemma 4 E2B on the Models tab, or connect a Hermes server."

/**
 * "Use this phone only": the [HermesApi] the conversation talks to when there is no server.
 * Each turn is answered by the on-device language model (Gemma 4 E2B today) instead of Hermes,
 * so chat and voice work offline. The model is looked up for every turn, so one installed after
 * onboarding is used at once.
 *
 * It has no tools and no memory beyond the last few turns of this conversation, and says so
 * when asked.
 */
class OnDeviceHermesApi(
    private val model: () -> CompanionModel?,
    private val historyTurns: Int = 6,
) : HermesApi {
    override val endpoint: HermesEndpoint = HermesEndpoint(ON_DEVICE_ENDPOINT)

    override suspend fun health() {}

    override suspend fun capabilities(): HermesCapabilities =
        HermesCapabilities(audioApi = false, realtimeVoice = false, chatStreaming = true, runStop = false, runSteer = false)

    override suspend fun checkAuth() {}

    override fun streamChat(
        messages: List<ChatTurnMessage>,
        sessionId: String?,
        idleTimeout: Duration,
        metadata: Map<String, String>,
    ): Flow<ChatStreamEvent> = flow {
        emit(ChatStreamOpened(sessionId = null))
        val companion = model() ?: throw HermesProtocolError(NO_ON_DEVICE_MODEL_MESSAGE)
        if (!companion.prepare()) throw HermesProtocolError(NO_ON_DEVICE_MODEL_MESSAGE)
        try {
            companion.generate(onDeviceRequest(messages, historyTurns)).collect { emit(ChatTextDelta(it)) }
        } catch (e: CompanionException) {
            throw HermesProtocolError("The on-device model could not answer: ${e.message}")
        }
        emit(ChatStreamDone("stop"))
    }

    override fun close() {}
}

/**
 * The prompt for one on-device turn: the last [turns] user and assistant messages as a plain
 * transcript, ending with the new question. The gateway's system notes are for Hermes and are
 * left out.
 */
internal fun onDeviceRequest(messages: List<ChatTurnMessage>, turns: Int): CompanionRequest {
    val talk = messages.filter { it.role == "user" || it.role == "assistant" }.takeLast(turns)
    val prompt = buildString {
        for (m in talk) {
            append(if (m.role == "user") "User: " else "Assistant: ")
            append(m.content.trim())
            append('\n')
        }
        append("Assistant:")
    }
    return CompanionRequest(
        prompt = prompt,
        system = ON_DEVICE_SYSTEM,
        maxTokens = 512,
        temperature = 0.6,
    )
}

private const val ON_DEVICE_SYSTEM =
    "You are Hermes Voice running entirely on this phone, without the Hermes server. " +
        "Answer briefly and plainly, in the language the user writes in. You cannot run tools, " +
        "browse, or see the user's server; if asked to, say that needs a Hermes server."
