package dev.hermesvoice.models.finder

import dev.hermesvoice.models.ModelKind
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelRuntime
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.models.ModelStatus

/**
 * "Find the right model": three questions about the phone and its use, then a ranked list of
 * the on-device listening models with the reasons for each. Pure logic, no UI.
 */

/** What the app could read about this device. Any field may be unknown. */
data class DeviceProfile(
    /** Maker and model, such as "OnePlus CPH2447". */
    val name: String? = null,
    /** Total memory in bytes. */
    val memoryBytes: Long? = null,
    /** The system-on-chip, such as "SM8550". */
    val chip: String? = null,
    /** What can speed up AI work here, such as "GPU" or "GPU + NPU". */
    val accelerator: String? = null,
)

/** How large a model this phone can run. */
enum class DeviceTier { small, medium, large }

/** Memory below this runs small models only. */
private const val SMALL_PHONE_BYTES = 5_000_000_000L

/** Memory below this (and above [SMALL_PHONE_BYTES]) runs small and medium models. */
private const val MEDIUM_PHONE_BYTES = 10_000_000_000L

/** Storage a small model takes, at most. */
private const val SMALL_MODEL_BYTES = 500_000_000L

/** Storage a medium model takes, at most. */
private const val MEDIUM_MODEL_BYTES = 3_000_000_000L

private const val GIB = 1L shl 30

/** Memory sizes phones are sold with, in GB. */
val memorySizesGb: List<Int> = listOf(2, 3, 4, 6, 8, 12, 16, 24)

fun tierFor(memoryBytes: Long?): DeviceTier? = when {
    memoryBytes == null -> null
    memoryBytes < SMALL_PHONE_BYTES -> DeviceTier.small
    memoryBytes < MEDIUM_PHONE_BYTES -> DeviceTier.medium
    else -> DeviceTier.large
}

/**
 * The size a phone with [memoryBytes] is sold as. The system reports a little less than that
 * (the kernel and the modem keep some), so this is the smallest sold size at or above it.
 */
fun nominalMemoryGb(memoryBytes: Long): Int =
    memorySizesGb.firstOrNull { it * GIB >= memoryBytes } ?: ((memoryBytes + GIB - 1) / GIB).toInt()

enum class Priority(val label: String) {
    fast("Fast replies"),
    balanced("Balanced"),
    best("Best answers"),
}

enum class SpaceLimit(val label: String, val bytes: Long?, val amount: String?) {
    under500mb("Under 500 MB", 500_000_000L, "500 MB"),
    upTo3gb("Up to 3 GB", 3_000_000_000L, "3 GB"),
    noLimit("No limit", null, null),
}

enum class UseCase(val label: String, val caption: String) {
    talk("Talk out loud", "Voice back and forth"),
    chat("Chat and write", "Answers, drafts, notes"),
    commands("Run commands", "Tools and servers"),
    translate("Translate", "Between languages"),
}

enum class Depth(val label: String, val caption: String) {
    quick("Quick", "Timers, facts"),
    everyday("Everyday", "Explain, plan"),
    deep("Deep", "Reason, code"),
}

/** What matters most in a voice, asked on the "How it sounds" step. */
enum class VoicePriority(val label: String, val caption: String) {
    natural("Natural", "Sounds human"),
    quick("Quick", "Starts at once"),
    small("Small", "Least space"),
}

/** A language the person may speak. [native] is its own name in its own script. */
data class FinderLanguage(val code: String, val name: String, val native: String? = null)

/** Shown first on the "Your use" step. */
val mainLanguages: List<FinderLanguage> = listOf(
    FinderLanguage("en", "English"),
    FinderLanguage("bn", "Bangla", "বাংলা"),
    FinderLanguage("hi", "Hindi", "हिन्दी"),
    FinderLanguage("ar", "Arabic", "العربية"),
)

/** Shown after "More". */
val moreLanguages: List<FinderLanguage> = listOf(
    FinderLanguage("ur", "Urdu"),
    FinderLanguage("es", "Spanish"),
    FinderLanguage("fr", "French"),
    FinderLanguage("de", "German"),
    FinderLanguage("pt", "Portuguese"),
    FinderLanguage("zh", "Chinese"),
    FinderLanguage("ja", "Japanese"),
)

fun languageName(code: String): String =
    (mainLanguages + moreLanguages).firstOrNull { it.code == code }?.name ?: code

/** Everything the person told the finder. */
data class FinderAnswers(
    val priority: Priority = Priority.balanced,
    val space: SpaceLimit = SpaceLimit.upTo3gb,
    val offlineOnly: Boolean = false,
    val uses: Set<UseCase> = setOf(UseCase.talk, UseCase.chat),
    /** Language codes, English first when chosen. */
    val languages: List<String> = listOf("en"),
    val depth: Depth = Depth.everyday,
    /** Memory the person set by hand when the app read it wrong, in bytes. */
    val memoryOverride: Long? = null,
    val voicePriority: VoicePriority = VoicePriority.quick,
    /** Voices picked by hand on the "How it sounds" step: language code to voice id. */
    val voicePicks: Map<String, String> = emptyMap(),
    /**
     * Whether a server's own voice should speak when it has one (route Automatic) or the phone
     * should always speak (On this phone). Null leaves the route as it is.
     */
    val preferServerVoice: Boolean? = null,
) {
    /**
     * These answers for the languages picked somewhere else (onboarding's voice step): English
     * first when chosen, no repeats, and hand-picked voices kept only for languages still chosen.
     * An empty [codes] changes nothing.
     */
    fun withLanguages(codes: List<String>): FinderAnswers {
        val picked = codes.distinct().sortedBy { if (it == "en") 0 else 1 }
        if (picked.isEmpty() || picked == languages) return this
        return copy(languages = picked, voicePicks = voicePicks.filterKeys { it in picked })
    }
}

/** One model the finder can suggest: a listening model and any part it needs to speak. */
data class Candidate(
    val main: ModelSpec,
    /** [main] first, then the parts installed with it (LFM3 Omni's voice). */
    val parts: List<ModelSpec>,
) {
    val id: String get() = main.id
    val name: String get() = main.name
    val downloadBytes: Long get() = parts.sumOf { it.downloadBytes }

    /** Download plus what the runtime writes next to it on first use. */
    val storageBytes: Long get() = parts.sumOf { it.downloadBytes + it.workingBytes }

    /** The part that speaks, when the model has its own voice. */
    val voice: ModelSpec? get() = parts.firstOrNull { it.kind == ModelKind.tts }

    val tier: DeviceTier
        get() = when {
            storageBytes <= SMALL_MODEL_BYTES -> DeviceTier.small
            storageBytes <= MEDIUM_MODEL_BYTES -> DeviceTier.medium
            else -> DeviceTier.large
        }
}

/** How a candidate fares against the answers. */
data class FinderMatch(
    val candidate: Candidate,
    /** Null when it fits; otherwise the one reason it does not, shown as "Not a fit · …". */
    val misfit: String?,
    /** Why it fits (green ticks). */
    val reasons: List<String>,
    /** Things to know (amber), even when it fits. */
    val caveats: List<String>,
    val score: Int,
    /** Every part is on the phone already. */
    val installed: Boolean,
    /** Bytes still to download. */
    val toDownload: Long,
) {
    val fits: Boolean get() = misfit == null
}

/** How one chosen language will be spoken back. */
data class VoicePlan(
    val language: String,
    val voiceName: String,
    /** "Installed", "Built in", or the download size. */
    val state: String,
    /** True when this runs a downloaded model rather than the phone's own voice. */
    val neural: Boolean,
    /** Catalogue id of the voice, or null for the phone's own voice. */
    val voiceId: String? = null,
)

/** One voice that can read a language, as the "How it sounds" step lists it. */
data class VoiceOption(
    /** Catalogue id, or null for the phone's own voice. */
    val id: String?,
    val name: String,
    /** "Natural, starts fast · 21 MB". */
    val caption: String,
    val installed: Boolean,
    /** Bytes still to download for it, the model it needs included. */
    val toDownload: Long,
    /** More than the space the person set aside on the first step. */
    val overBudget: Boolean,
)

/** The voices for one language: the one that will speak, and the others it could be. */
data class LanguageVoices(
    val code: String,
    val language: String,
    val chosen: VoiceOption,
    val others: List<VoiceOption>,
    /** [chosen] is the top pick for the voice priority rather than one picked by hand. */
    val bestForPriority: Boolean,
)

/** The finder's answer. */
data class FinderResult(
    /** The best fit, or null when nothing fits (the phone's own recogniser is then the pick). */
    val best: FinderMatch?,
    /** Every other candidate, fits first. */
    val others: List<FinderMatch>,
    val voices: List<VoicePlan>,
    /** Short chips that say what the result is based on. */
    val basedOn: List<String>,
)

/** Things about a runtime the catalogue does not say: rough speed and answer quality, 1–3. */
private data class Traits(val speed: Int, val quality: Int, val speaks: Boolean)

private fun traits(runtime: ModelRuntime): Traits = when (runtime) {
    ModelRuntime.sherpaMoonshine, ModelRuntime.sherpaWhisper -> Traits(speed = 3, quality = 1, speaks = false)
    ModelRuntime.litertGemma -> Traits(speed = 1, quality = 3, speaks = false)
    ModelRuntime.litertLfm3 -> Traits(speed = 2, quality = 2, speaks = true)
    else -> Traits(speed = 1, quality = 1, speaks = false)
}

/** True when [spec] understands the language with [code]. */
fun understands(spec: ModelSpec, code: String): Boolean = when {
    spec.languages.startsWith("Multilingual") -> true
    spec.languageCodes.isNotEmpty() -> code in spec.languageCodes
    else -> code == "en" && spec.languages.startsWith("English")
}

/** The listening models in [catalog], each with the voice part that needs it. */
fun candidates(catalog: List<ModelSpec>): List<Candidate> =
    catalog.filter { it.kind == ModelKind.stt }.map { main ->
        val extra = catalog.filter { it.kind == ModelKind.tts && main.id in it.requires }
        Candidate(main, listOf(main) + extra)
    }

private fun joinNames(names: List<String>): String = when (names.size) {
    0 -> ""
    1 -> names[0]
    else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
}

/**
 * Ranks the listening models in [catalog] for [answers] on [device].
 *
 * @param statuses download state by model id; installed models cost no space.
 * @param freeBytes free storage, or null when unknown.
 * @param runsModels false where downloaded models cannot run (desktop, iOS).
 * @param formatBytes how sizes are written ("2.6 GB").
 */
fun findModels(
    answers: FinderAnswers,
    device: DeviceProfile,
    catalog: List<ModelSpec>,
    statuses: Map<String, ModelStatus>,
    freeBytes: Long?,
    runsModels: Boolean,
    formatBytes: (Long) -> String,
): FinderResult {
    val memory = answers.memoryOverride ?: device.memoryBytes
    val phoneTier = tierFor(memory)
    val langs = answers.languages.ifEmpty { listOf("en") }

    fun installed(spec: ModelSpec) = statuses[spec.id]?.phase == ModelPhase.installed

    val matches = candidates(catalog).map { c ->
        val t = traits(c.main.runtime)
        val allInstalled = c.parts.all(::installed)
        val toDownload = c.parts.filterNot(::installed).sumOf { it.downloadBytes }
        val needsStorage = c.parts.filterNot(::installed).sumOf { it.downloadBytes + it.workingBytes }
        val missing = langs.filterNot { understands(c.main, it) }

        val misfit = when {
            !runsModels -> "Downloaded models don't run on this device"
            !c.main.available -> c.main.unavailableReason
            missing.isNotEmpty() -> "Not a fit · ${c.main.languages} only"
            phoneTier != null && c.tier > phoneTier -> "Not a fit · needs a phone with more memory"
            !allInstalled && answers.space.bytes != null && c.storageBytes > answers.space.bytes ->
                "Not a fit · needs ${formatBytes(c.storageBytes)}, more than the ${answers.space.amount} you set"
            freeBytes != null && needsStorage > freeBytes ->
                "Not a fit · needs ${formatBytes(needsStorage)} free, this phone has ${formatBytes(freeBytes)}"
            else -> null
        }

        val reasons = buildList {
            val names = langs.map(::languageName)
            add(if (names.size == 1) "Understands ${names[0]}" else "Understands ${joinNames(names)}")
            val limit = answers.space.bytes
            add(
                if (allInstalled) "Already on this phone"
                else if (limit != null) "Fits in the ${answers.space.amount} you set aside"
                else "Needs ${formatBytes(c.storageBytes)} on the phone",
            )
            add(if (t.speaks) "Hears you and speaks, all offline" else "Hears you on the phone, offline")
            if (c.main.writesText) add("Also words spoken updates and replies")
            if (t.speed == 3) add("The fastest to turn speech into text")
        }

        val caveats = buildList {
            if (UseCase.translate in answers.uses && !c.main.writesText) {
                add("Can't translate on the phone")
            }
            if (answers.depth == Depth.deep || UseCase.commands in answers.uses) {
                add("Hard questions and commands go to Hermes, so it must be online")
            }
            if (c.tier == DeviceTier.large && !allInstalled) add("The first load takes a few minutes")
        }

        var score = when (answers.priority) {
            Priority.fast -> t.speed * 3 + t.quality
            Priority.balanced -> t.speed * 2 + t.quality * 2
            Priority.best -> t.speed + t.quality * 3
        }
        if (c.main.writesText && (UseCase.chat in answers.uses || UseCase.translate in answers.uses)) score += 2
        if (answers.depth == Depth.quick) score += t.speed
        if (answers.depth == Depth.deep) score += t.quality
        if (t.speaks && UseCase.talk in answers.uses) score += 1
        if (allInstalled) score += 1

        FinderMatch(c, misfit, reasons, caveats, score, allInstalled, toDownload)
    }

    val ranked = matches.sortedWith(
        compareByDescending<FinderMatch> { it.fits }
            .thenByDescending { it.score }
            .thenBy { it.candidate.storageBytes },
    )
    val best = ranked.firstOrNull()?.takeIf { it.fits }
    val others = if (best == null) ranked else ranked.drop(1)

    val choices = voiceChoices(answers, catalog, statuses, runsModels, formatBytes)
    val voices = voicePlans(answers, best?.candidate, choices)

    val basedOn = buildList {
        add(answers.priority.label)
        add(answers.space.label)
        val useNames = answers.uses.sortedBy { it.ordinal }.map {
            when (it) {
                UseCase.talk -> "Voice"
                UseCase.chat -> "chat"
                UseCase.commands -> "commands"
                UseCase.translate -> "translation"
            }
        }
        if (useNames.isNotEmpty()) add(useNames.joinToString(" + ").replaceFirstChar { it.uppercase() })
        add(langs.joinToString(", ") { languageName(it) })
        if (answers.offlineOnly) add("Offline only")
    }

    return FinderResult(best, others, voices, basedOn)
}

/**
 * How each of [answers]'s languages will be spoken when [match] is the recogniser (null: the
 * phone's own). [choices] come from [voiceChoices].
 */
fun voicePlans(answers: FinderAnswers, match: Candidate?, choices: List<LanguageVoices>): List<VoicePlan> {
    val byCode = choices.associateBy { it.code }
    return answers.languages.ifEmpty { listOf("en") }.map { code ->
        val choice = byCode[code]
        val byHand = choice != null && answers.voicePicks[code] == voicePickKey(choice.chosen)
        voiceFor(code, match, choice, byHand)
    }
}

/**
 * The one voice to set for [plans]: that of the first language with a downloaded voice, or with
 * the phone's voice picked by hand. Null means the phone's own voice.
 */
fun voiceIdToUse(answers: FinderAnswers, plans: List<VoicePlan>): String? =
    answers.languages.ifEmpty { listOf("en") }.zip(plans)
        .firstOrNull { (code, plan) -> plan.voiceId != null || answers.voicePicks[code] == PHONE_VOICE }
        ?.second?.voiceId

/** A voice picked by hand wins over the one [match] brings with it. */
private fun voiceFor(code: String, match: Candidate?, choice: LanguageVoices?, byHand: Boolean): VoicePlan {
    val language = languageName(code)
    val own = match?.voice
    if (own != null && understands(own, code) && (!byHand || choice?.chosen?.id == own.id)) {
        return VoicePlan(language, own.name, "Comes with it", neural = true, voiceId = own.id)
    }
    val voice = choice?.chosen
    return if (voice == null || voice.id == null) {
        VoicePlan(language, PHONE_VOICE, "Built in", neural = false)
    } else {
        VoicePlan(
            language,
            voice.name,
            if (voice.installed) "Installed" else voice.caption.substringAfterLast(" · "),
            neural = true,
            voiceId = voice.id,
        )
    }
}

/** How natural a voice sounds and how soon it starts, 0–3. The catalogue does not say. */
private data class VoiceTraits(val natural: Int, val quick: Int, val words: String)

private fun voiceTraits(runtime: ModelRuntime): VoiceTraits = when (runtime) {
    ModelRuntime.sherpaPiper -> VoiceTraits(natural = 2, quick = 3, words = "Natural, starts fast")
    ModelRuntime.sherpaKokoro -> VoiceTraits(natural = 3, quick = 1, words = "Most natural, slower to start")
    ModelRuntime.litertLfm3Voice -> VoiceTraits(natural = 2, quick = 2, words = "Speaks mid-sentence")
    else -> VoiceTraits(natural = 1, quick = 1, words = "On-device voice")
}

private const val PHONE_VOICE = "Phone voice"

/**
 * The voices that can read each of [answers]'s languages, best first for its voice priority,
 * with the person's own picks honoured. The phone's voice is always last and always fits.
 */
fun voiceChoices(
    answers: FinderAnswers,
    catalog: List<ModelSpec>,
    statuses: Map<String, ModelStatus>,
    runsModels: Boolean,
    formatBytes: (Long) -> String,
): List<LanguageVoices> {
    fun installed(spec: ModelSpec) = statuses[spec.id]?.phase == ModelPhase.installed
    val byId = catalog.associateBy { it.id }
    val limit = answers.space.bytes
    val phone = VoiceOption(null, PHONE_VOICE, "Built in · sounds robotic", installed = true, toDownload = 0, overBudget = false)

    return answers.languages.ifEmpty { listOf("en") }.map { code ->
        val voices = if (!runsModels) emptyList() else catalog
            .filter { it.kind == ModelKind.tts && it.available && code in it.languageCodes }
            .map { spec ->
                val t = voiceTraits(spec.runtime)
                val needs = spec.requires.mapNotNull { byId[it] }.filterNot(::installed)
                val own = if (installed(spec)) 0L else spec.downloadBytes
                val toDownload = own + needs.sumOf { it.downloadBytes }
                val size = buildString {
                    append(formatBytes(spec.downloadBytes))
                    for (n in needs) append(" + ${formatBytes(n.downloadBytes)} model")
                }
                spec to VoiceOption(
                    id = spec.id,
                    name = spec.name,
                    caption = "${t.words} · $size",
                    installed = installed(spec) && needs.isEmpty(),
                    toDownload = toDownload,
                    overBudget = limit != null && toDownload > limit,
                )
            }
        val ranked = voices.sortedWith(
            compareBy<Pair<ModelSpec, VoiceOption>> { it.second.overBudget }
                .thenByDescending {
                    val t = voiceTraits(it.first.runtime)
                    when (answers.voicePriority) {
                        // The asked-for trait leads; the other only breaks ties.
                        VoicePriority.natural -> t.natural * 3 + t.quick
                        VoicePriority.quick -> t.quick * 3 + t.natural
                        VoicePriority.small -> 0
                    }
                }
                .thenBy { if (answers.voicePriority == VoicePriority.small) it.second.toDownload else 0L }
                .thenByDescending { it.second.installed },
        ).map { it.second } + phone
        val top = ranked.first()
        val picked = answers.voicePicks[code]?.let { id ->
            ranked.firstOrNull { (it.id ?: PHONE_VOICE) == id && !it.overBudget }
        }
        val chosen = picked ?: top
        LanguageVoices(
            code = code,
            language = languageName(code),
            chosen = chosen,
            others = ranked - chosen,
            bestForPriority = chosen == top && voices.isNotEmpty(),
        )
    }
}

/** The key a hand-picked voice is stored under in [FinderAnswers.voicePicks]. */
fun voicePickKey(option: VoiceOption): String = option.id ?: PHONE_VOICE

/** The phrase under the size bar on the "Your phone" step. */
fun tierSentence(tier: DeviceTier?): String = when (tier) {
    null -> "Couldn't read this phone's memory. Tap Edit to set it."
    DeviceTier.small -> "This phone runs small models. Medium and large ones need more memory."
    DeviceTier.medium -> "This phone runs small and medium models. Large ones need more memory."
    DeviceTier.large -> "This phone runs models of every size here."
}

/** The note under the language chips: which models a language rules out. */
fun languageNote(languages: List<String>, catalog: List<ModelSpec>): String? {
    val other = languages.firstOrNull { it != "en" } ?: return null
    val ruledOut = candidates(catalog).filter { !understands(it.main, other) }.map { it.name }
    if (ruledOut.isEmpty()) return null
    return "${languageName(other)} rules out English-only models like ${joinNames(ruledOut)}."
}

/**
 * The models still to download to use [candidate] with [voice]: the candidate's parts, the
 * voice, and any model the voice needs, each once and only if not installed yet.
 */
fun modelsToFetch(
    candidate: Candidate?,
    voice: ModelSpec?,
    specOf: (String) -> ModelSpec?,
    statuses: Map<String, ModelStatus>,
): List<ModelSpec> {
    val wanted = (candidate?.parts.orEmpty() + listOfNotNull(voice) + voice?.requires.orEmpty().mapNotNull(specOf))
        .distinctBy { it.id }
    return wanted.filter { statuses[it.id]?.phase != ModelPhase.installed }
}
