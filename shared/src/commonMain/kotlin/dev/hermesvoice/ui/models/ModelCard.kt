package dev.hermesvoice.ui.models

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hermesvoice.models.ModelKind
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.ui.components.AppCard
import dev.hermesvoice.ui.theme.AppAlpha
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

/** Bytes above which a download asks for confirmation first. */
internal const val BIG_DOWNLOAD_BYTES: Long = 500L * 1000 * 1000

private const val UNAVAILABLE_ALPHA = 0.6f
private val CARD_RADIUS = 14.dp
private val BUTTON_RADIUS = 12.dp
private val BUTTON_MIN_SIZE = 44.dp
private val BUTTON_PADDING = 16.dp
private val PROGRESS_HEIGHT = 4.dp
private val PROGRESS_RADIUS = 2.dp
private val ROW_GAP = 8.dp

/** A number with [decimals] places, rounded half up (Dart `toStringAsFixed` for positives). */
internal fun fixed(value: Double, decimals: Int): String {
    var scale = 1L
    repeat(decimals) { scale *= 10 }
    val scaled = (value * scale).roundToLong()
    if (decimals == 0) return scaled.toString()
    val whole = scaled / scale
    val frac = (scaled % scale).toString().padStart(decimals, '0')
    return "$whole.$frac"
}

/** "21 MB" / "2.6 GB" (decimal units). */
fun formatBytes(bytes: Long): String {
    if (bytes >= 1000L * 1000 * 1000) return "${fixed(bytes / 1e9, 1)} GB"
    if (bytes >= 1000L * 1000) return "${(bytes / 1e6).roundToLong()} MB"
    if (bytes >= 1000L) return "${(bytes / 1e3).roundToLong()} KB"
    return "$bytes B"
}

/** "Download 3.2 GB, plus about 5.2 GB written on first use." */
internal fun storageLine(download: Long, working: Long): String =
    "Download ${formatBytes(download)}, plus about ${formatBytes(working)} written on first use."

/** "Depth decoder on GPU: 1.42 s per second of speech.\nOn CPU: 1.80.\n..." */
fun describeLfm3Benchmark(r: Map<String, Any?>): String {
    fun part(key: String, label: String, first: Boolean): String {
        val v = r[key]
        if (v !is Map<*, *>) return "${if (first) "" else "On "}$label: not run."
        if (v["error"] != null) return "$label: could not run (${v["error"]})."
        val rtf = (v["rtf"] as? Number)?.toDouble() ?: return "$label: no result."
        return if (first) {
            "Depth decoder on $label: ${fixed(rtf, 2)} s per second of speech."
        } else {
            "On $label: ${fixed(rtf, 2)}."
        }
    }

    val lines = mutableListOf(
        part("gpu16", "GPU", first = true),
        part("cpu", "CPU", first = false),
    )
    when (r["chosen"]) {
        "gpu16" -> lines.add("Using GPU.")
        "cpu" -> lines.add("Using CPU.")
    }
    return lines.joinToString("\n")
}

internal val titleStyle: TextStyle
    @Composable get() = AppText.body.copy(
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        color = AppColors.text,
    )

/** What the confirmation dialog is asking, and what to do on yes. */
internal class ConfirmRequest(
    val title: String,
    val body: String,
    val action: String,
    val onConfirm: () -> Unit,
)

@Composable
internal fun Tag(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        style = AppText.caption.copy(fontWeight = FontWeight.SemiBold, color = color),
        modifier = modifier,
    )
}

@Composable
internal fun SmallButton(
    label: String,
    onPressed: () -> Unit,
    tag: String,
    primary: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
) {
    val color = if (danger) AppColors.danger else AppColors.amber
    val shape = RoundedCornerShape(BUTTON_RADIUS)
    Box(
        modifier = Modifier
            .alpha(if (enabled) 1f else AppAlpha.disabled)
            .defaultMinSize(minHeight = BUTTON_MIN_SIZE, minWidth = BUTTON_MIN_SIZE)
            .clip(shape)
            .background(if (primary) AppColors.amber else AppColors.transparent, shape)
            .border(AppSizes.borderWidth, if (primary) AppColors.amber else color, shape)
            .testTag(tag)
            .semantics(mergeDescendants = true) {}
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onPressed,
            )
            .padding(horizontal = BUTTON_PADDING),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = AppText.body.copy(
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (primary) AppColors.onAmber else color,
            ),
        )
    }
}

/** Determinate ([fraction] given) or indeterminate progress bar. */
@Composable
internal fun DownloadProgress(fraction: Double?) {
    val shape = RoundedCornerShape(PROGRESS_RADIUS)
    val modifier = Modifier
        .fillMaxWidth()
        .height(PROGRESS_HEIGHT)
        .clip(shape)
        .semantics {
            contentDescription = "Download progress"
            if (fraction != null) stateDescription = "${(fraction * 100).roundToLong()}%"
        }
    if (fraction == null) {
        LinearProgressIndicator(
            modifier = modifier,
            color = AppColors.amber,
            trackColor = AppColors.line,
            gapSize = 0.dp,
        )
    } else {
        LinearProgressIndicator(
            progress = { fraction.toFloat() },
            modifier = modifier,
            color = AppColors.amber,
            trackColor = AppColors.line,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
    }
}

/** A built-in (no download) voice or recogniser choice. */
@Composable
internal fun BuiltInRow(
    title: String,
    caption: String,
    selected: Boolean,
    onTap: () -> Unit,
    tag: String,
) {
    AppCard(
        radius = CARD_RADIUS,
        borderColor = if (selected) AppColors.teal else null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .clickable(
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = titleStyle)
                Spacer(Modifier.height(2.dp))
                Text(caption, style = AppText.caption)
            }
            Spacer(Modifier.width(12.dp))
            Tag(
                if (selected) "In use" else "Use",
                color = if (selected) AppColors.teal else AppColors.muted,
            )
        }
    }
}

/** One catalogue model: what it is, its state, and the buttons that state offers. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelCard(
    spec: ModelSpec,
    status: ModelStatus,
    selected: Boolean,
    blockedReason: String?,
    recommended: Boolean,
    onUse: () -> Unit,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onDelete: () -> Unit,
    onPreview: () -> Unit,
    onTest: () -> Unit,
    modifier: Modifier = Modifier,
    footer: (@Composable () -> Unit)? = null,
) {
    val id = spec.id
    val unavailable = spec.unavailableReason != null
    val total = if (status.totalBytes > 0) status.totalBytes else spec.downloadBytes
    val amounts = if (total >= 1_000_000_000L) {
        "${fixed(status.receivedBytes / 1e9, 1)} of ${formatBytes(total)}"
    } else {
        "${(status.receivedBytes / 1e6).roundToLong()} of ${formatBytes(total)}"
    }
    val pct = "${(status.progress * 100).roundToLong()}%"

    var showProgress = false
    var progressFraction: Double? = null
    var line: String? = null
    var tag: (@Composable () -> Unit)? = null
    val buttons = mutableListOf<@Composable () -> Unit>()

    if (unavailable) {
        tag = { Tag("Not available", color = AppColors.muted) }
    } else {
        when (status.phase) {
            ModelPhase.notInstalled -> buttons.add {
                SmallButton("Download", onDownload, "model-download-$id", primary = true)
            }

            ModelPhase.downloading -> {
                showProgress = true
                progressFraction = status.progress
                line = "$pct · $amounts"
                buttons.add { SmallButton("Pause", onPause, "model-pause-$id") }
            }

            ModelPhase.verifying -> {
                showProgress = true
                line = "Verifying…"
            }

            ModelPhase.unpacking -> {
                showProgress = true
                line = "Unpacking…"
            }

            ModelPhase.paused -> {
                showProgress = true
                progressFraction = status.progress
                line = "Paused · $amounts"
                buttons.add { SmallButton("Resume", onDownload, "model-resume-$id", primary = true) }
                buttons.add { SmallButton("Delete", onDelete, "model-delete-$id", danger = true) }
            }

            ModelPhase.installed -> {
                tag = {
                    if (selected) Tag("In use", color = AppColors.teal)
                    else Tag("Installed", color = AppColors.muted)
                }
                if (!selected) {
                    buttons.add {
                        SmallButton(
                            "Use", onUse, "model-use-$id",
                            primary = true,
                            enabled = blockedReason == null,
                        )
                    }
                }
                if (selected && spec.kind == ModelKind.tts) {
                    buttons.add { SmallButton("Preview", onPreview, "model-preview-$id") }
                }
                if (spec.kind == ModelKind.stt) {
                    buttons.add { SmallButton("Test", onTest, "model-test-$id") }
                }
                buttons.add { SmallButton("Delete", onDelete, "model-delete-$id", danger = true) }
            }
        }
    }

    val meta = "${spec.languages} · ${formatBytes(spec.downloadBytes)}"

    AppCard(
        radius = CARD_RADIUS,
        borderColor = if (selected && !unavailable) AppColors.teal else null,
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (unavailable) UNAVAILABLE_ALPHA else 1f),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.Top) {
                Text(spec.name, style = titleStyle, modifier = Modifier.weight(1f))
                if (tag != null) {
                    Spacer(Modifier.width(ROW_GAP))
                    tag()
                }
            }
            if (recommended) {
                Spacer(Modifier.height(2.dp))
                Tag("Recommended", color = AppColors.teal)
            }
            Spacer(Modifier.height(2.dp))
            Text(spec.summary, style = AppText.caption)
            Spacer(Modifier.height(2.dp))
            if (!unavailable || spec.files.isNotEmpty()) {
                Text(meta, style = AppText.caption)
            } else {
                Text(spec.languages, style = AppText.caption)
            }
            if (spec.workingBytes > 0 && !unavailable && status.phase != ModelPhase.installed) {
                Spacer(Modifier.height(2.dp))
                Text(
                    storageLine(spec.downloadBytes, spec.workingBytes),
                    style = AppText.caption,
                    modifier = Modifier.testTag("model-storage-$id"),
                )
            }
            spec.note?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, style = AppText.caption)
            }
            spec.unavailableReason?.let {
                Spacer(Modifier.height(ROW_GAP))
                Text(it, style = AppText.caption)
            }
            if (showProgress) {
                Spacer(Modifier.height(10.dp))
                DownloadProgress(progressFraction)
            }
            line?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, style = AppText.caption)
            }
            if (status.error != null && !unavailable) {
                Spacer(Modifier.height(6.dp))
                Text(status.error, style = AppText.caption.copy(color = AppColors.amber))
            }
            if (blockedReason != null && !unavailable && status.phase == ModelPhase.installed) {
                Spacer(Modifier.height(6.dp))
                Text(
                    blockedReason,
                    style = AppText.caption.copy(color = AppColors.amber),
                    modifier = Modifier.testTag("model-requires-$id"),
                )
            }
            if (buttons.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(ROW_GAP),
                    verticalArrangement = Arrangement.spacedBy(ROW_GAP),
                ) {
                    for (button in buttons) button()
                }
            }
            footer?.invoke()
        }
    }
}

/** The summary card for LFM3 Omni: both parts, one download, one switch. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OmniCard(
    specs: List<ModelSpec>,
    statuses: Map<String, ModelStatus>,
    selected: Boolean,
    onUseBoth: () -> Unit,
    onDownloadBoth: (toFetch: List<ModelSpec>, remaining: Long) -> Unit,
) {
    fun phase(m: ModelSpec) = (statuses[m.id] ?: ModelStatus()).phase
    val total = specs.sumOf { it.downloadBytes }
    val working = specs.sumOf { it.workingBytes }
    val allInstalled = specs.all { phase(it) == ModelPhase.installed }
    val toFetch = specs.filter {
        it.available && (phase(it) == ModelPhase.notInstalled || phase(it) == ModelPhase.paused)
    }
    val remaining = toFetch.sumOf { it.downloadBytes }

    AppCard(
        radius = CARD_RADIUS,
        borderColor = if (selected) AppColors.teal else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("LFM3 Omni, both parts", style = titleStyle, modifier = Modifier.weight(1f))
                if (selected) Tag("In use", color = AppColors.teal)
            }
            Spacer(Modifier.height(2.dp))
            Text(
                "One model hears you and speaks the replies. English only.",
                style = AppText.caption,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "Both parts: ${formatBytes(total)}",
                style = AppText.caption,
                modifier = Modifier.testTag("lfm3-omni-total"),
            )
            if (working > 0 && !allInstalled) {
                Spacer(Modifier.height(2.dp))
                Text(
                    storageLine(total, working),
                    style = AppText.caption,
                    modifier = Modifier.testTag("lfm3-omni-storage"),
                )
            }
            Spacer(Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(ROW_GAP),
                verticalArrangement = Arrangement.spacedBy(ROW_GAP),
            ) {
                if (!allInstalled) {
                    SmallButton(
                        "Download both",
                        { onDownloadBoth(toFetch, remaining) },
                        "lfm3-omni-download-both",
                        primary = true,
                        enabled = toFetch.isNotEmpty(),
                    )
                }
                SmallButton(
                    if (selected) "In use" else "Use both",
                    onUseBoth,
                    "lfm3-omni-use-both",
                    primary = !selected,
                    enabled = allInstalled && !selected,
                )
            }
        }
    }
}

/** Speed line and Test button under the LFM3 voice card. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Lfm3VoicePanel(
    spec: ModelSpec,
    previewNote: String?,
    speedRtf: suspend () -> Double?,
    benchmark: suspend () -> Map<String, Any?>,
) {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    val speed by produceState<SpeedReading>(SpeedReading.Loading, refresh) {
        value = SpeedReading.Loaded(speedRtf())
    }
    val id = spec.id

    fun runTest() {
        running = true
        result = null
        scope.launch {
            val text = try {
                describeLfm3Benchmark(benchmark())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "The test failed: ${e.message ?: e}"
            }
            refresh++
            running = false
            result = text
        }
    }

    val speedText = (speed as? SpeedReading.Loaded)?.let { loaded ->
        val rtf = loaded.rtf
        when {
            rtf == null -> "Speed on this phone has not been measured yet. Tap Test."
            rtf < 1.0 ->
                "On this phone: ${fixed(rtf, 2)} s of work per second of speech. Keeps up with real time."
            else ->
                "On this phone: ${fixed(rtf, 2)} s of work per second of speech, slower than " +
                    "real time. Each sentence is held back before it plays so it does not pause " +
                    "in the middle; expect a wait before every sentence. Piper is the " +
                    "recommended voice on this phone."
        }
    }

    Column(Modifier.fillMaxWidth()) {
        if (speedText != null) {
            Spacer(Modifier.height(ROW_GAP))
            Text(speedText, style = AppText.caption, modifier = Modifier.testTag("lfm3-speed"))
        }
        if (previewNote != null) {
            Spacer(Modifier.height(4.dp))
            Text(previewNote, style = AppText.caption, modifier = Modifier.testTag("lfm3-first-sound"))
        }
        Spacer(Modifier.height(12.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(ROW_GAP),
            verticalArrangement = Arrangement.spacedBy(ROW_GAP),
        ) {
            SmallButton(
                if (running) "Testing…" else "Test",
                ::runTest,
                "model-test-$id",
                enabled = !running,
            )
        }
        if (running) {
            Spacer(Modifier.height(10.dp))
            DownloadProgress(null)
            Spacer(Modifier.height(6.dp))
            Text("Measuring speed. This can take a minute.", style = AppText.caption)
        }
        result?.let {
            Spacer(Modifier.height(ROW_GAP))
            Text(it, style = AppText.caption, modifier = Modifier.testTag("lfm3-benchmark-result"))
        }
    }
}

private sealed interface SpeedReading {
    data object Loading : SpeedReading
    data class Loaded(val rtf: Double?) : SpeedReading
}
