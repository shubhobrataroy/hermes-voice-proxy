package dev.hermesvoice.ui.finder

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hermesvoice.models.ModelManager
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.models.finder.DeviceProfile
import dev.hermesvoice.models.finder.FinderAnswers
import dev.hermesvoice.models.finder.FinderMatch
import dev.hermesvoice.models.finder.findModels
import dev.hermesvoice.models.finder.languageNote
import dev.hermesvoice.models.finder.modelsToFetch
import dev.hermesvoice.models.finder.voiceChoices
import dev.hermesvoice.models.finder.voiceIdToUse
import dev.hermesvoice.models.finder.voicePlans
import dev.hermesvoice.nav.FinderKey
import dev.hermesvoice.nav.FinderNavigator
import dev.hermesvoice.nav.FinderStep
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.settings.VoiceRoutePreference
import dev.hermesvoice.ui.models.BIG_DOWNLOAD_BYTES
import dev.hermesvoice.ui.models.fixed
import dev.hermesvoice.ui.models.formatBytes
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppText
import kotlin.time.TimeSource

/**
 * The answers and test times of one run of "Find the right model". It lives above the
 * journey's steps, so going back and forth keeps what was chosen.
 */
class FinderSession {
    var answers by mutableStateOf(FinderAnswers())
    var speeds by mutableStateOf<Map<String, String>>(emptyMap())
    var testing by mutableStateOf(false)
}

/** What the journey needs from the app. */
class FinderDeps(
    val manager: ModelManager,
    val settings: SettingsController,
    val device: DeviceProfile,
    val freeSpace: () -> Long?,
    val runsModels: Boolean,
    /** Transcribes the sample recording with an installed recogniser (spec, its folder). */
    val recogniserTest: suspend (ModelSpec, String) -> Unit,
    /** Runs work that must outlive the screen (settings writes, the test). */
    val launch: (suspend () -> Unit) -> Unit,
    /**
     * Starts downloading these models (in order); [fromOnboarding] when the finder was opened
     * from onboarding. Defaults to the manager in [launch].
     */
    val download: (ids: List<String>, fromOnboarding: Boolean) -> Unit = { ids, _ ->
        launch { ids.forEach { manager.download(it) } }
    },
)

/** A free-space figure at or above 1 PiB is a sentinel for "unknown". */
private const val UNKNOWN_FREE_SPACE = 1L shl 50

/** Draws the step named by [key] and carries out what it asks. */
@Composable
fun FinderRoute(key: FinderKey, nav: FinderNavigator, session: FinderSession, deps: FinderDeps) {
    val statuses by deps.manager.statuses.collectAsStateWithLifecycle()
    val current by deps.settings.state.collectAsStateWithLifecycle()
    val answers = session.answers
    val free = deps.freeSpace()?.takeIf { it < UNKNOWN_FREE_SPACE }
    val result = remember(answers, statuses, free) {
        findModels(answers, deps.device, deps.manager.catalog, statuses, free, deps.runsModels, ::formatBytes)
    }
    val voices = remember(answers, statuses) {
        voiceChoices(answers, deps.manager.catalog, statuses, deps.runsModels, ::formatBytes)
    }
    val preferServer = answers.preferServerVoice ?: (current.voiceRoute == VoiceRoutePreference.automatic)
    var confirm by remember { mutableStateOf<PendingUse?>(null) }

    /** The voice to set and fetch with [match], or null for the phone's own voice. */
    fun voiceToUse(match: FinderMatch?): ModelSpec? =
        voiceIdToUse(answers, voicePlans(answers, match?.candidate, voices))?.let { deps.manager.spec(it) }

    fun routeToUse(now: VoiceRoutePreference) = when {
        answers.offlineOnly -> VoiceRoutePreference.onDevice
        answers.preferServerVoice == true -> VoiceRoutePreference.automatic
        answers.preferServerVoice == false -> VoiceRoutePreference.onDevice
        else -> now
    }

    /** Parts still to download for [match] and its voice (with any model the voice needs). */
    fun toFetch(match: FinderMatch?): List<ModelSpec> =
        modelsToFetch(match?.candidate, voiceToUse(match), deps.manager::spec, statuses)

    fun apply(match: FinderMatch?) {
        val voice = voiceToUse(match)
        deps.launch {
            deps.settings.update {
                it.copy(
                    sttModelId = match?.candidate?.id,
                    ttsModelId = voice?.id,
                    voiceRoute = routeToUse(it.voiceRoute),
                )
            }
        }
        deps.download(toFetch(match).map { it.id }, key.fromOnboarding)
        nav.done()
    }

    fun choose(match: FinderMatch?) {
        if (toFetch(match).sumOf { it.downloadBytes } > BIG_DOWNLOAD_BYTES) confirm = PendingUse(match) else apply(match)
    }

    when (key.step) {
        FinderStep.device -> FinderDeviceScreen(
            device = deps.device,
            freeBytes = free,
            answers = answers,
            onAnswers = { session.answers = it },
            onBack = nav.back,
            onSkip = { nav.go(FinderStep.results, null) },
            onNext = { nav.go(FinderStep.use, null) },
        )
        FinderStep.use -> FinderUseScreen(
            answers = answers,
            onAnswers = { session.answers = it },
            languageNote = languageNote(answers.languages, deps.manager.catalog),
            onBack = nav.back,
            onSkip = { nav.go(FinderStep.results, null) },
            onNext = { nav.go(FinderStep.voice, null) },
        )
        FinderStep.voice -> FinderVoiceScreen(
            answers = answers,
            onAnswers = { session.answers = it },
            choices = voices,
            preferServer = preferServer,
            onBack = nav.back,
            onSkip = { nav.go(FinderStep.results, null) },
            onNext = { nav.go(FinderStep.results, null) },
        )
        FinderStep.results -> {
            val best = result.best
            // The match and the voice chosen for it: what pressing the button fetches.
            val fetchBytes = toFetch(best).sumOf { it.downloadBytes }
            val inUse = best != null && fetchBytes == 0L && current.sttModelId == best.candidate.id &&
                voiceToUse(best)?.id == current.ttsModelId && routeToUse(current.voiceRoute) == current.voiceRoute
            FinderResultsScreen(
                result = result,
                offlineOnly = answers.offlineOnly,
                chooseLabel = when {
                    best == null && fetchBytes > 0 -> "Download ${formatBytes(fetchBytes)} and use"
                    best == null -> if (current.sttModelId == null) "Keep the phone's recogniser" else "Use the phone's recogniser"
                    inUse -> "Already in use · back to models"
                    fetchBytes == 0L -> "Use ${best.candidate.name}"
                    else -> "Download ${formatBytes(fetchBytes)} and use"
                },
                onBack = nav.back,
                onEdit = { nav.backTo(FinderStep.device) },
                onCompare = { id -> nav.go(FinderStep.compare, id) },
                onChoose = { if (inUse) nav.done() else choose(best) },
                onChangeVoices = { nav.backTo(FinderStep.voice) },
            )
        }
        FinderStep.compare -> {
            val best = result.best
            val other = (result.others).firstOrNull { it.candidate.id == key.compareId }
            if (best == null || other == null) {
                // The answers changed underneath; there is nothing to compare any more.
                LaunchedEffect(key) { nav.back() }
                return
            }
            FinderCompareScreen(
                best = best,
                other = other,
                languageCode = answers.languages.firstOrNull { it != "en" } ?: answers.languages.firstOrNull() ?: "en",
                speeds = session.speeds,
                testing = session.testing,
                onRunTest = { runSpeedTest(listOf(best, other), session, deps) },
                onBack = nav.back,
                onUse = { choose(it) },
            )
        }
    }

    confirm?.let { pending ->
        val m = pending.match
        val name = m?.candidate?.name ?: voiceToUse(null)?.name.orEmpty()
        AlertDialog(
            onDismissRequest = { confirm = null },
            containerColor = AppColors.surface,
            title = { Text("Download $name?", style = AppText.title) },
            text = {
                Text(
                    "This is a ${formatBytes(toFetch(m).sumOf { it.downloadBytes })} download. Use Wi-Fi. It keeps going on the " +
                        "Models tab, and the model is used as soon as it is ready.",
                    style = AppText.bodyMuted,
                )
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
            confirmButton = {
                TextButton(
                    modifier = Modifier.testTag("finder-confirm-download"),
                    onClick = {
                        confirm = null
                        apply(m)
                    },
                ) { Text("Download") }
            },
        )
    }
}

/** A choice waiting for the big-download confirmation; [match] is null when only a voice is fetched. */
private class PendingUse(val match: FinderMatch?)

/** Times the sample recording on each installed model; a model not on the phone says so. */
private fun runSpeedTest(matches: List<FinderMatch>, session: FinderSession, deps: FinderDeps) {
    if (session.testing) return
    session.testing = true
    deps.launch {
        try {
            for (m in matches) {
                val spec = m.candidate.main
                val dir = deps.manager.installedPath(spec.id)
                val text = if (dir == null) {
                    "Download first"
                } else {
                    val mark = TimeSource.Monotonic.markNow()
                    try {
                        deps.recogniserTest(spec, dir)
                        "${fixed(mark.elapsedNow().inWholeMilliseconds / 1000.0, 1)} s"
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        "Failed"
                    }
                }
                session.speeds = session.speeds + (spec.id to text)
            }
        } finally {
            session.testing = false
        }
    }
}
