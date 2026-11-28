package dev.hermesvoice.voice

import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.models.ModelStatus

/** The name the phone's own text-to-speech goes by. */
const val PHONE_VOICE_NAME = "Phone voice"

/**
 * The voice that actually speaks for [ttsModelId]: the chosen model when it and every model
 * it needs are installed, otherwise null (the phone's voice). Matches what
 * [VoiceEngines.textToSpeech] builds.
 */
fun effectiveVoiceId(
    catalog: List<ModelSpec>,
    statuses: Map<String, ModelStatus>,
    ttsModelId: String?,
): String? {
    fun installed(id: String) = statuses[id]?.phase == ModelPhase.installed
    val spec = catalog.firstOrNull { it.id == ttsModelId } ?: return null
    if (!spec.available || !installed(spec.id) || !spec.requires.all(::installed)) return null
    return spec.id
}

/** The display name of the voice that speaks for [ttsModelId]. */
fun effectiveVoiceName(
    catalog: List<ModelSpec>,
    statuses: Map<String, ModelStatus>,
    ttsModelId: String?,
): String {
    val id = effectiveVoiceId(catalog, statuses, ttsModelId) ?: return PHONE_VOICE_NAME
    return catalog.first { it.id == id }.name
}
