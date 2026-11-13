package dev.hermesvoice.voice.companion

import kotlinx.coroutines.flow.Flow

/*
 * The on-device language model that sits between Hermes and the voice.
 *
 * It is the same model that listens (Gemma on LiteRT-LM today; any omni
 * model such as LFM later): besides transcribing the user it writes the
 * short spoken updates while Hermes works, and turns Hermes's written reply
 * into a script a voice can read.
 */

data class CompanionRequest(
    val prompt: String,
    /** Standing instructions for this one request. */
    val system: String? = null,
    val maxTokens: Int = 256,
    val temperature: Double = 0.4,
)

class CompanionException(override val message: String) : Exception(message) {
    override fun toString(): String = "CompanionException: $message"
}

/**
 * A small text-generating model running on the phone.
 *
 * One request runs at a time: starting a new one cancels the one in flight,
 * because the newest question (the reply is ready) always matters more than
 * the older one (a progress update).
 */
interface CompanionModel {
    /** Stable id, e.g. `gemma-4-e2b`. */
    val id: String

    /** Label for UI. */
    val label: String

    /**
     * Loads the model. Returns false when it cannot run on this device. Safe
     * to call repeatedly; cheap once loaded.
     */
    suspend fun prepare(): Boolean

    /**
     * Generates text for [request] as deltas. Errors are thrown from the flow
     * as [CompanionException]. Cancelling the collector stops generation.
     */
    fun generate(request: CompanionRequest): Flow<String>

    /** Stops any generation in flight. */
    suspend fun cancel()

    suspend fun dispose()
}
