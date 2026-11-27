package dev.hermesvoice.voice

import dev.hermesvoice.hermes.HermesCapabilities
import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelKind
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelRuntime
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.models.ModelStatus

/** The name the phone's own text-to-speech goes by. */
const val PHONE_VOICE_NAME = "Phone voice"

/** What the voice picker offers for one voice. */
enum class VoiceOptionState {
    /** It is the voice that speaks now. */
    inUse,

    /** Installed and ready; choosing it is one tap. */
    use,

    /** It, or a model it needs, is not downloaded: get it on the Models screen. */
    get,

    /** It, or a model it needs, is downloading, verifying or unpacking. */
    busy,

    /** This build cannot run it. */
    unavailable,
}

/**
 * One voice in the picker. [spec] is null for the phone's own voice. [missing] are the
 * models it needs ([ModelSpec.requires]) that are not installed. [busyStatus] is the status
 * of the download in flight when [state] is [VoiceOptionState.busy].
 */
data class VoiceOption(
    val spec: ModelSpec?,
    val state: VoiceOptionState,
    /** Its own files are installed (true for the phone's voice). */
    val installed: Boolean = true,
    val recommended: Boolean = false,
    val missing: List<ModelSpec> = emptyList(),
    val busyStatus: ModelStatus? = null,
) {
    val pick: VoicePick get() = VoicePick(spec?.id)
    val name: String get() = spec?.name ?: PHONE_VOICE_NAME

    /** Installed with everything it needs, so it can speak a preview. */
    val playable: Boolean get() = state == VoiceOptionState.inUse || state == VoiceOptionState.use
}

private fun ModelStatus?.isInstalled() = this?.phase == ModelPhase.installed

private fun ModelStatus?.inFlight() = when (this?.phase) {
    ModelPhase.downloading, ModelPhase.verifying, ModelPhase.unpacking -> true
    else -> false
}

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
    val spec = catalog.firstOrNull { it.id == ttsModelId } ?: return null
    if (!spec.available || !statuses[spec.id].isInstalled()) return null
    if (spec.requires.any { !statuses[it].isInstalled() }) return null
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

/**
 * Every voice the picker lists, in catalogue order, then the phone's own voice: what state
 * each is in for the chosen [ttsModelId] and the model [statuses].
 */
fun voiceOptions(
    catalog: List<ModelSpec>,
    statuses: Map<String, ModelStatus>,
    ttsModelId: String?,
): List<VoiceOption> {
    val inUse = effectiveVoiceId(catalog, statuses, ttsModelId)
    val voices = catalog.filter { it.kind == ModelKind.tts }.map { spec ->
        val missing = spec.requires.filter { !statuses[it].isInstalled() }
            .map { id -> catalog.firstOrNull { it.id == id } ?: unknownModel(id) }
        val inFlight = (listOf(spec.id) + spec.requires).firstOrNull { statuses[it].inFlight() }
        val state = when {
            !spec.available -> VoiceOptionState.unavailable
            inFlight != null -> VoiceOptionState.busy
            !statuses[spec.id].isInstalled() || missing.isNotEmpty() -> VoiceOptionState.get
            spec.id == inUse -> VoiceOptionState.inUse
            else -> VoiceOptionState.use
        }
        VoiceOption(
            spec = spec,
            state = state,
            installed = statuses[spec.id].isInstalled(),
            recommended = spec.id == ModelIds.piperLessac,
            missing = missing,
            busyStatus = inFlight?.let { statuses[it] },
        )
    }
    val phone = VoiceOption(
        spec = null,
        state = if (inUse == null) VoiceOptionState.inUse else VoiceOptionState.use,
    )
    return voices + phone
}

private fun unknownModel(id: String) =
    ModelSpec(id = id, name = id, kind = ModelKind.tts, runtime = ModelRuntime.none, summary = "")

/** What the "From the Hermes server" card says about the server's own voice. */
enum class ServerVoiceStatus {
    /** No server, or it has not been reached yet. */
    notConnected,

    /** Connected, and the server has no voice model. */
    notOffered,

    /** The server has a voice, but this build cannot play it yet. */
    notSupported,
}

/** [caps] are the probed capabilities of the active server, null when there is none. */
fun serverVoiceStatus(caps: HermesCapabilities?): ServerVoiceStatus = when {
    caps == null -> ServerVoiceStatus.notConnected
    caps.hasNativeVoice -> ServerVoiceStatus.notSupported
    else -> ServerVoiceStatus.notOffered
}
