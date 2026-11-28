package dev.hermesvoice.onboarding

import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.models.finder.DeviceProfile
import dev.hermesvoice.models.finder.FinderAnswers
import dev.hermesvoice.models.finder.FinderMatch
import dev.hermesvoice.models.finder.Priority
import dev.hermesvoice.models.finder.findModels
import dev.hermesvoice.models.finder.modelsToFetch
import dev.hermesvoice.models.finder.voiceChoices
import dev.hermesvoice.models.finder.voiceIdToUse
import dev.hermesvoice.models.finder.voicePlans

/** One language and what will speak it: a downloaded voice ([voice]), or the phone's own (null). */
data class LanguageVoice(
    val code: String,
    val voice: ModelSpec?,
    val installed: Boolean,
)

/**
 * What the onboarding voice step recommends: the model finder's best match for the chosen
 * languages on this phone, and the voice for each language.
 */
data class VoiceSetupPlan(
    /** The answers the plan was made from (the languages, offline when phone-only). */
    val answers: FinderAnswers,
    /** The finder's best fit, or null for the phone's own recogniser. */
    val match: FinderMatch?,
    /** One entry per chosen language, in order. */
    val voices: List<LanguageVoice>,
    /** The one downloaded voice to set, or null for the phone's voice. */
    val ttsModelId: String?,
    /** Everything still to download for this plan, catalogue sizes. */
    val toDownload: List<ModelSpec>,
    /** False when downloaded models cannot run here: the phone does everything. */
    val runsModels: Boolean,
) {
    val recogniser: ModelSpec? get() = match?.candidate?.main

    /** The recogniser also writes text: it answers offline and rewrites replies. */
    val recogniserThinks: Boolean get() = recogniser?.writesText == true

    val downloadBytes: Long get() = toDownload.sumOf { it.downloadBytes }

    val priority: Priority get() = answers.priority
}

/**
 * Builds the voice step's recommendation from the model finder, for [languages] (codes such as
 * `en`, `bn`) on [device]. Nothing is hardcoded: the candidates, sizes and languages come from
 * [catalog], and a language no downloaded voice reads (Bangla today) gets the phone's voice.
 *
 * With [phoneOnly] the plan is offline only, so it must be able to answer without a server.
 */
fun planVoiceSetup(
    languages: List<String>,
    device: DeviceProfile,
    catalog: List<ModelSpec>,
    statuses: Map<String, ModelStatus>,
    freeBytes: Long?,
    runsModels: Boolean,
    phoneOnly: Boolean,
    formatBytes: (Long) -> String,
): VoiceSetupPlan {
    // English first when chosen, as the finder expects.
    val ordered = languages.distinct().sortedBy { if (it == "en") 0 else 1 }.ifEmpty { listOf("en") }
    val answers = FinderAnswers(languages = ordered, offlineOnly = phoneOnly)
    val result = findModels(answers, device, catalog, statuses, freeBytes, runsModels, formatBytes)
    val match = result.best
    val choices = voiceChoices(answers, catalog, statuses, runsModels, formatBytes)
    val plans = voicePlans(answers, match?.candidate, choices)
    val byId = catalog.associateBy { it.id }
    fun installed(spec: ModelSpec) = statuses[spec.id]?.phase == ModelPhase.installed

    val voices = ordered.zip(plans).map { (code, plan) ->
        val spec = plan.voiceId?.let(byId::get)
        LanguageVoice(code, spec, installed = spec == null || installed(spec))
    }
    val ttsId = voiceIdToUse(answers, plans)
    val voice = ttsId?.let(byId::get)
    return VoiceSetupPlan(
        answers = answers,
        match = match,
        voices = voices,
        ttsModelId = ttsId,
        toDownload = modelsToFetch(match?.candidate, voice, byId::get, statuses),
        runsModels = runsModels,
    )
}
