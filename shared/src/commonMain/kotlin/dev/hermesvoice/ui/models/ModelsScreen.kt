package dev.hermesvoice.ui.models

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.cardShadow
import dev.hermesvoice.ui.theme.AppBrushes
import dev.hermesvoice.ui.theme.AppIconStroke
import dev.hermesvoice.ui.theme.AppRadius
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelKind
import dev.hermesvoice.models.ModelManager
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelRuntime
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.ui.components.Pill
import dev.hermesvoice.ui.components.SectionLabel
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppSpacing
import dev.hermesvoice.ui.theme.AppText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val PREVIEW_LINE = "Hello. This is how I will sound when I read replies to you."

private val OMNI_IDS = listOf(ModelIds.lfm3Omni, ModelIds.lfm3OmniVoice)

/** A free-space figure at or above 1 PiB is a sentinel for "unknown". */
private const val UNKNOWN_FREE_SPACE = 1L shl 50

private val SCREEN_PADDING =
    PaddingValues(start = AppSpacing.screen, top = 20.dp, end = AppSpacing.screen, bottom = 24.dp)
private val CARD_GAP = 10.dp
private val SECTION_GAP = 18.dp

/**
 * On-device voice models: choose, download, pause, delete.
 *
 * @param manager the model manager; its [ModelManager.statuses] drive every card.
 * @param settings written when a voice or recogniser is chosen or its model deleted.
 * @param freeSpace free bytes on the phone, or null when unknown (the line is then hidden).
 * @param recogniserTest transcribes a short sample with the given installed recogniser
 *   (spec, installed folder) and returns the report text.
 * @param speakPreview speaks one line aloud with the active voice.
 * @param lfm3FirstSoundMs milliseconds to first sound of the last spoken line when the
 *   active voice is LFM3 Omni, else null.
 * @param lfm3VoiceReady whether the LFM3 voice files are fully installed, so its speed panel
 *   can be shown. Replaces `lfm3VoicePaths(manager) != null`.
 * @param lfm3SpeedRtf the measured real-time factor of the LFM3 voice (seconds of work per
 *   second of speech), or null when never measured. Replaces `lfm3SpeedProvider`
 *   (`Lfm3Speed.read(...)?.rtf`). Called again after each speed test.
 * @param lfm3Benchmark runs the LFM3 voice speed test and returns its raw result map (keys
 *   `gpu16`, `cpu`, `chosen`). Replaces `lfm3VoiceBenchmarkProvider`.
 * @param onFindModel opens "Find the right model"; null hides its card.
 */
@Composable
fun ModelsScreen(
    manager: ModelManager,
    settings: SettingsController,
    freeSpace: () -> Long?,
    recogniserTest: suspend (ModelSpec, String) -> String,
    modifier: Modifier = Modifier,
    speakPreview: suspend (String) -> Unit = {},
    lfm3FirstSoundMs: () -> Double? = { null },
    lfm3VoiceReady: () -> Boolean = { false },
    lfm3SpeedRtf: suspend () -> Double? = { null },
    onFindModel: (() -> Unit)? = null,
    lfm3Benchmark: suspend () -> Map<String, Any?> = {
        throw IllegalStateException("LFM3 Omni is not fully downloaded.")
    },
) {
    val statuses by manager.statuses.collectAsStateWithLifecycle()
    val current by settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var confirm by remember { mutableStateOf<ConfirmRequest?>(null) }
    var testName by remember { mutableStateOf<String?>(null) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testJob by remember { mutableStateOf<Job?>(null) }
    var previewNote by remember { mutableStateOf<String?>(null) }

    val omniSpecs = OMNI_IDS.mapNotNull { manager.spec(it) }
    val hasOmni = omniSpecs.size == OMNI_IDS.size

    fun of(kind: ModelKind) = manager.catalog.filter { it.kind == kind }
    fun st(id: String) = statuses[id] ?: ModelStatus()
    fun installed(id: String?) = id != null && st(id).phase == ModelPhase.installed

    val free = freeSpace()?.takeIf { it < UNKNOWN_FREE_SPACE }
    val ttsBuiltIn = !installed(current.ttsModelId)
    val sttBuiltIn = !installed(current.sttModelId)

    fun blockedReason(m: ModelSpec): String? {
        val missing = m.requires.filter { !installed(it) }.map { manager.spec(it)?.name ?: it }
        if (missing.isEmpty()) return null
        return "Needs ${missing.joinToString(" and ")}, which is not downloaded."
    }

    fun download(m: ModelSpec) {
        if (m.downloadBytes > BIG_DOWNLOAD_BYTES) {
            confirm = ConfirmRequest(
                title = "Download ${m.name}?",
                body = "This is a ${formatBytes(m.downloadBytes)} download. Use Wi-Fi.",
                action = "Download",
            ) { scope.launch { manager.download(m.id) } }
        } else {
            scope.launch { manager.download(m.id) }
        }
    }

    fun delete(m: ModelSpec, selectedId: String?) {
        confirm = ConfirmRequest(
            title = "Delete ${m.name}?",
            body = "You can download it again later.",
            action = "Delete",
        ) {
            scope.launch {
                if (selectedId == m.id) {
                    settings.update {
                        if (m.kind == ModelKind.tts) it.copy(ttsModelId = null)
                        else it.copy(sttModelId = null)
                    }
                }
                manager.delete(m.id)
            }
        }
    }

    fun test(m: ModelSpec) {
        val dir = manager.installedPath(m.id) ?: return
        testJob?.cancel()
        testName = m.name
        testResult = null
        testJob = scope.launch {
            testResult = try {
                recogniserTest(m, dir)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "The test failed: ${e.message ?: e}"
            }
        }
    }

    fun preview(m: ModelSpec) {
        scope.launch {
            speakPreview(PREVIEW_LINE)
            if (m.runtime != ModelRuntime.litertLfm3Voice) return@launch
            val ms = lfm3FirstSoundMs() ?: return@launch
            previewNote = "First sound after ${fixed(ms / 1000, 1)} s."
        }
    }

    @Composable
    fun Card(m: ModelSpec, selectedId: String?) {
        ModelCard(
            spec = m,
            status = st(m.id),
            selected = selectedId == m.id,
            blockedReason = blockedReason(m),
            recommended = m.id == ModelIds.piperLessac,
            onUse = {
                scope.launch {
                    settings.update {
                        if (m.kind == ModelKind.tts) it.copy(ttsModelId = m.id)
                        else it.copy(sttModelId = m.id)
                    }
                }
            },
            onDownload = { download(m) },
            onPause = { scope.launch { manager.cancel(m.id) } },
            onDelete = { delete(m, selectedId) },
            onPreview = { preview(m) },
            onTest = { test(m) },
            footer = if (m.runtime == ModelRuntime.litertLfm3Voice && lfm3VoiceReady()) {
                {
                    Lfm3VoicePanel(
                        spec = m,
                        previewNote = previewNote,
                        speedRtf = lfm3SpeedRtf,
                        benchmark = lfm3Benchmark,
                    )
                }
            } else {
                null
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(SCREEN_PADDING),
    ) {
        Text("On-device voice", style = AppText.screenTitle, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(6.dp))
        Text(
            "Used when the Hermes server has no voice of its own. Models run on this phone " +
                "and work offline.",
            style = AppText.bodyMuted,
        )
        if (free != null) {
            Spacer(Modifier.height(CARD_GAP))
            Pill(
                "${formatBytes(free)} free on this phone",
                color = AppColors.muted,
                background = AppColors.surface,
                modifier = Modifier.testTag("free-space"),
            )
        }
        if (onFindModel != null) {
            Spacer(Modifier.height(SECTION_GAP))
            FindModelCard(onFindModel)
        }
        if (hasOmni) {
            // LFM3 Omni's two parts are listed with the other voices and recognisers, so its
            // voice can be picked on its own; the card here picks both.
            Spacer(Modifier.height(SECTION_GAP))
            SectionLabel("One model for listening and speaking")
            Spacer(Modifier.height(CARD_GAP))
            OmniCard(
                specs = omniSpecs,
                statuses = statuses,
                selected = current.sttModelId == ModelIds.lfm3Omni &&
                    current.ttsModelId == ModelIds.lfm3OmniVoice,
                onUseBoth = {
                    scope.launch {
                        settings.update {
                            it.copy(
                                sttModelId = ModelIds.lfm3Omni,
                                ttsModelId = ModelIds.lfm3OmniVoice,
                            )
                        }
                    }
                },
                onDownloadBoth = { toFetch, remaining ->
                    val start = {
                        for (m in toFetch) scope.launch { manager.download(m.id) }
                        Unit
                    }
                    if (remaining > BIG_DOWNLOAD_BYTES) {
                        confirm = ConfirmRequest(
                            title = "Download LFM3 Omni?",
                            body = "This is a ${formatBytes(remaining)} download. Use Wi-Fi.",
                            action = "Download",
                            onConfirm = start,
                        )
                    } else {
                        start()
                    }
                },
            )
        }
        Spacer(Modifier.height(SECTION_GAP))
        SectionLabel("How Hermes sounds")
        Spacer(Modifier.height(CARD_GAP))
        BuiltInRow(
            tag = "builtin-tts",
            title = "Phone voice",
            caption = "Built in, no download. Sounds robotic.",
            selected = ttsBuiltIn,
            onTap = { scope.launch { settings.update { it.copy(ttsModelId = null) } } },
        )
        for (m in of(ModelKind.tts)) {
            Spacer(Modifier.height(CARD_GAP))
            Card(m, current.ttsModelId)
        }
        Spacer(Modifier.height(SECTION_GAP))
        SectionLabel("How Hermes hears you")
        Spacer(Modifier.height(CARD_GAP))
        BuiltInRow(
            tag = "builtin-stt",
            title = "Phone speech recognition",
            caption = "Built in, no download.",
            selected = sttBuiltIn,
            onTap = { scope.launch { settings.update { it.copy(sttModelId = null) } } },
        )
        for (m in of(ModelKind.stt)) {
            Spacer(Modifier.height(CARD_GAP))
            Card(m, current.sttModelId)
        }
        // The catalogue has no single-file omni models today; the heading shows only with one.
        val omni = of(ModelKind.omni)
        if (omni.isNotEmpty()) {
            Spacer(Modifier.height(SECTION_GAP))
            SectionLabel("Models that hear and speak")
            for (m in omni) {
                Spacer(Modifier.height(CARD_GAP))
                Card(m, null)
            }
        }
    }

    confirm?.let { request ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            containerColor = AppColors.surface,
            title = { Text(request.title, style = titleStyle) },
            text = { Text(request.body, style = AppText.bodyMuted) },
            dismissButton = {
                TextButton(onClick = { confirm = null }) { Text("Cancel") }
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.testTag("confirm-action"),
                    onClick = {
                        confirm = null
                        request.onConfirm()
                    },
                ) { Text(request.action) }
            },
        )
    }

    testName?.let { name ->
        AlertDialog(
            onDismissRequest = { testName = null },
            containerColor = AppColors.surface,
            title = { Text("Test $name", style = titleStyle) },
            text = {
                Text(
                    testResult
                        ?: "Transcribing a short sample recording… The first run also loads " +
                        "the model.",
                    style = AppText.bodyMuted,
                    modifier = Modifier.testTag("recogniser-test-result"),
                )
            },
            confirmButton = {
                TextButton(onClick = { testName = null }) { Text("Close") }
            },
        )
    }
}

/** The way into "Find the right model", at the top of the list. */
@Composable
private fun FindModelCard(onClick: () -> Unit) {
    val shape = RoundedCornerShape(AppRadius.cardSmall)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .cardShadow(shape)
            .background(AppColors.surface, shape)
            .clickable(
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("find-model"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).background(AppBrushes.accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            AppIconView(AppIcons.spark(filled = true), size = 18.dp, color = AppColors.onPrimary)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Not sure which to pick?", style = AppText.title)
            Text("Answer three questions and get a match for this phone.", style = AppText.caption)
        }
        Spacer(Modifier.width(8.dp))
        AppIconView(AppIcons.chevronRight(AppIconStroke.bold), size = 18.dp, color = AppColors.onAccentSoft)
    }
}
