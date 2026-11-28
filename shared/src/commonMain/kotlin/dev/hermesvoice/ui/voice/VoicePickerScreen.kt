package dev.hermesvoice.ui.voice

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelKind
import dev.hermesvoice.models.ModelManager
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.settings.VoiceRoutePreference
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.CircleIconButton
import dev.hermesvoice.ui.components.Pill
import dev.hermesvoice.ui.components.cardShadow
import dev.hermesvoice.ui.models.formatBytes
import dev.hermesvoice.ui.theme.AppAlpha
import dev.hermesvoice.ui.theme.AppBrushes
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppIconStroke
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppSpacing
import dev.hermesvoice.ui.theme.AppText
import dev.hermesvoice.voice.PHONE_VOICE_NAME
import dev.hermesvoice.voice.VoicePick
import dev.hermesvoice.voice.VoicePreview
import dev.hermesvoice.voice.VoicePreviewPhase
import dev.hermesvoice.voice.effectiveVoiceId
import dev.hermesvoice.voice.effectiveVoiceName
import kotlinx.coroutines.launch

private val CARD_GAP = 8.dp
private val SECTION_GAP = 6.dp
private val SECTION_DOT = 8.dp
private val ROW_GAP = 12.dp
private val ICON_TILE = 44.dp
private val ICON_TILE_RADIUS = 14.dp
private val BAR_WIDTH = 3.dp

/** Heights of the five bars of the "playing" status, in dp. */
private val PLAYING_BARS = listOf(6, 14, 9, 16, 7)

/** Ends the phone voice's test tags, where a model's voice has its id. */
private const val PHONE_KEY = "phone"

/** What the server offers, for the "From the Hermes server" card. */
data class ServerVoiceInfo(
    /** Host shown under "Server voice", or null when no server is connected. */
    val host: String?,
    /** Whether the server has a voice model of its own. */
    val hasVoice: Boolean,
)

/**
 * "How Hermes sounds": one place to pick the voice. The Automatic card says which voice speaks
 * now and opens the route setting; "On this phone" lists the downloaded voices (use one, or
 * hear any of them first) and the ones still to fetch from Models; "From the Hermes server"
 * says whether the server has a voice.
 *
 * @param preview plays a voice's preview; any preview stops when the screen goes away.
 * @param previewBlocked true while a voice session runs, when no preview starts.
 * @param onOpenModels opens Models, where voices are downloaded.
 * @param onChangeRoute opens the route setting ("Who does the talking").
 */
@Composable
fun VoicePickerScreen(
    manager: ModelManager,
    settings: SettingsController,
    server: ServerVoiceInfo,
    onBack: () -> Unit,
    onOpenModels: () -> Unit,
    onChangeRoute: () -> Unit,
    preview: VoicePreview,
    modifier: Modifier = Modifier,
    previewBlocked: Boolean = false,
) {
    val statuses by manager.statuses.collectAsStateWithLifecycle()
    val current by settings.state.collectAsStateWithLifecycle()
    val previewState by preview.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    DisposableEffect(preview) { onDispose { preview.stop() } }

    fun installed(id: String) = statuses[id]?.phase == ModelPhase.installed
    val voices = manager.catalog.filter { it.kind == ModelKind.tts && it.available }
    val inUse = effectiveVoiceId(manager.catalog, statuses, current.ttsModelId)
    val inUseName = effectiveVoiceName(manager.catalog, statuses, current.ttsModelId)

    fun use(id: String?) {
        preview.stop()
        scope.launch { settings.update { it.copy(ttsModelId = id) } }
    }

    fun previewOf(id: String?): VoicePreviewControl {
        val pick = VoicePick(id)
        val phase = previewState.phase.takeIf { previewState.pick == pick }
        return VoicePreviewControl(
            phase = phase,
            enabled = phase != null || !previewBlocked,
            error = previewState.error.takeIf { previewState.failed == pick },
            onTap = { if (phase != null) preview.stop() else preview.play(pick) },
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(start = AppSpacing.screen, top = 16.dp, end = AppSpacing.screen),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(
                icon = AppIcons.chevronLeft(AppIconStroke.bold),
                semanticLabel = "Back",
                onPressed = onBack,
                raised = true,
                modifier = Modifier.testTag("voice-picker-back"),
            )
            Spacer(Modifier.width(ROW_GAP))
            Text(
                "How Hermes sounds",
                style = AppText.screenTitle.copy(fontSize = 26.sp),
                modifier = Modifier.weight(1f).semantics { heading() },
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = AppSpacing.screen, top = 12.dp, end = AppSpacing.screen, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(CARD_GAP),
        ) {
            AutomaticCard(
                route = current.voiceRoute,
                now = inUseName,
                onChange = onChangeRoute,
            )
            if (previewBlocked) {
                Text(
                    "Previews are off while a voice session is running.",
                    style = AppText.caption,
                    modifier = Modifier.testTag("voice-preview-blocked"),
                )
            }
            Spacer(Modifier.height(SECTION_GAP))
            SectionHeading("On this phone", AppColors.device)
            for (spec in voices) {
                val missing = spec.requires.filter { !installed(it) }.mapNotNull { manager.spec(it) }
                VoiceCard(
                    spec = spec,
                    installed = installed(spec.id),
                    selected = inUse == spec.id,
                    missing = missing,
                    busy = busyLabel((listOf(spec.id) + spec.requires).filterNot(::installed).map { statuses[it] }),
                    preview = previewOf(spec.id),
                    onUse = { use(spec.id) },
                    onGet = onOpenModels,
                )
            }
            PhoneVoiceCard(
                selected = inUse == null,
                preview = previewOf(null),
                onUse = { use(null) },
            )
            Spacer(Modifier.height(SECTION_GAP))
            SectionHeading("From the Hermes server", AppColors.accent)
            ServerVoiceCard(server)
            Row(Modifier.padding(top = 2.dp)) {
                AppIconView(AppIcons.info(AppIconStroke.bold), size = 16.dp, color = AppColors.muted)
                Spacer(Modifier.width(8.dp))
                Text(
                    "Sentences your voice can't read, such as Bangla, are spoken by the phone voice.",
                    style = AppText.caption,
                )
            }
        }
    }
}

/** The preview button and status of one voice card. */
private class VoicePreviewControl(
    val phase: VoicePreviewPhase?,
    val enabled: Boolean,
    val error: String?,
    val onTap: () -> Unit,
)

/**
 * "Downloading 42%", "Verifying…" or "Unpacking…" when every model a voice still lacks
 * ([pending]) is on its way; null while there is something left to get.
 */
private fun busyLabel(pending: List<ModelStatus?>): String? {
    val labels = pending.map { status ->
        when (status?.phase) {
            ModelPhase.downloading -> "Downloading ${(status.progress * 100).toLong()}%"
            ModelPhase.verifying -> "Verifying…"
            ModelPhase.unpacking -> "Unpacking…"
            else -> return null
        }
    }
    return labels.firstOrNull()
}

/** Short descriptions of the catalogue's voices, in the words of the design. */
private fun blurb(spec: ModelSpec): String = when (spec.id) {
    ModelIds.kokoro -> "The most natural. Slower to start each sentence."
    ModelIds.lfm3OmniVoice -> "Starts speaking mid-sentence."
    else -> spec.summary
}

@Composable
private fun SectionHeading(text: String, dot: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(SECTION_DOT).background(dot, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(text, style = AppText.sectionLabel, modifier = Modifier.semantics { heading() })
    }
}

@Composable
private fun AutomaticCard(route: VoiceRoutePreference, now: String, onChange: () -> Unit) {
    val (title, rule) = when (route) {
        VoiceRoutePreference.automatic -> "Automatic" to "Server voice if there is one."
        VoiceRoutePreference.onDevice -> "On this phone" to "Audio never leaves the phone."
        VoiceRoutePreference.hermes -> "Hermes only" to "The server's voice, or text."
    }
    VoiceSurface(padding = Modifier.padding(start = 14.dp, top = 12.dp, end = 6.dp, bottom = 12.dp), tag = "voice-automatic") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(ICON_TILE).background(AppBrushes.accentDiagonal, RoundedCornerShape(ICON_TILE_RADIUS)),
                contentAlignment = Alignment.Center,
            ) {
                AppIconView(AppIcons.spark(AppIconStroke.regular), size = 22.dp, color = AppColors.onPrimary)
            }
            Spacer(Modifier.width(ROW_GAP))
            Column(Modifier.weight(1f)) {
                Text(title, style = AppText.title)
                Text(
                    buildAnnotatedString {
                        append("$rule Now: ")
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = AppColors.onDeviceSoft)) {
                            append(now)
                        }
                        append(".")
                    },
                    style = AppText.caption,
                    modifier = Modifier.testTag("voice-now"),
                )
            }
            TextAction("Change", onChange, tag = "voice-change-route")
        }
    }
}

@Composable
private fun VoiceCard(
    spec: ModelSpec,
    installed: Boolean,
    selected: Boolean,
    missing: List<ModelSpec>,
    busy: String?,
    preview: VoicePreviewControl,
    onUse: () -> Unit,
    onGet: () -> Unit,
) {
    val meta = "${spec.languages} · ${formatBytes(spec.downloadBytes)}"
    // A voice that reads another model's files is ready only when those are on the phone too.
    val ready = installed && missing.isEmpty()
    val needs = missing.joinToString(" and ") { "${it.name} (${formatBytes(it.downloadBytes)})" }
    val note = buildString {
        append(blurb(spec))
        when {
            // The tag on the card says how far the download is.
            busy != null -> Unit
            !installed && missing.isNotEmpty() -> append(" Not downloaded; also needs $needs.")
            !installed -> append(" Not downloaded.")
            missing.isNotEmpty() -> append(" Needs $needs.")
        }
    }
    VoiceSurface(selected = selected, tag = "voice-${spec.id}") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (ready) PreviewButton(spec.name, spec.id, preview) else DashedIcon()
            Spacer(Modifier.width(ROW_GAP))
            Column(Modifier.weight(1f)) {
                Text(spec.name, style = AppText.title)
                Text(meta, style = AppText.caption)
            }
            Spacer(Modifier.width(8.dp))
            when {
                selected -> InUsePill()
                ready -> OutlineAction("Use", onUse, tag = "voice-use-${spec.id}")
                busy != null -> Pill(
                    busy,
                    color = AppColors.muted,
                    background = AppColors.surface2,
                    modifier = Modifier.testTag("voice-busy-${spec.id}"),
                )
                else -> GetAction(spec.name, onGet, tag = "voice-get-${spec.id}")
            }
        }
        if (selected && spec.id == ModelIds.kokoro) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill("Recommended", color = AppColors.onAccentSoft, background = AppColors.accentSoft)
                Spacer(Modifier.width(8.dp))
                Text(note, style = AppText.caption)
            }
        } else {
            Text(note, style = AppText.caption)
        }
        PreviewStatus(spec.id, preview)
    }
}

@Composable
private fun PhoneVoiceCard(selected: Boolean, preview: VoicePreviewControl, onUse: () -> Unit) {
    VoiceSurface(selected = selected, tag = "voice-phone") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PreviewButton(PHONE_VOICE_NAME, PHONE_KEY, preview)
            Spacer(Modifier.width(ROW_GAP))
            Column(Modifier.weight(1f)) {
                Text(PHONE_VOICE_NAME, style = AppText.title)
                Text("Many languages · built in", style = AppText.caption)
            }
            Spacer(Modifier.width(8.dp))
            if (selected) InUsePill() else OutlineAction("Use", onUse, tag = "voice-use-phone")
        }
        Text("No download. Sounds robotic. Reads the most languages.", style = AppText.caption)
        PreviewStatus(PHONE_KEY, preview)
    }
}

@Composable
private fun ServerVoiceCard(server: ServerVoiceInfo) {
    val shape = RoundedCornerShape(AppRadius.cardSmall)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.surface.copy(alpha = SERVER_CARD_ALPHA), shape)
            .dashedBorder(AppColors.lineDashed, AppRadius.cardSmall)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) {}
            .testTag("voice-server"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(ICON_TILE).background(AppColors.accentSoft, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                AppIconView(AppIcons.server(AppIconStroke.regular), size = 20.dp, color = AppColors.onAccentSoft)
            }
            Spacer(Modifier.width(ROW_GAP))
            Column(Modifier.weight(1f)) {
                Text("Server voice", style = AppText.title.copy(color = AppColors.subtle))
                Text(server.host ?: "Not connected", style = AppText.mono(12.sp, AppColors.muted))
            }
            Spacer(Modifier.width(8.dp))
            // With no server connected, nothing is known about its voice.
            when {
                server.host == null -> Unit
                server.hasVoice -> Pill("Offered", color = AppColors.onAccentSoft, background = AppColors.accentSoft)
                else -> Pill("Not offered", color = AppColors.muted, background = AppColors.surface)
            }
        }
        Text(
            when {
                server.host == null -> "Connect to a server to see whether it has a voice."
                server.hasVoice -> "This server can speak, but this build can't use its voice yet. For voice turns, choose Always on-device."
                else -> "No voice on this server, so your phone speaks."
            },
            style = AppText.caption,
        )
    }
}

private const val SERVER_CARD_ALPHA = 0.55f

/** A white card; the voice in use gets a teal outline. */
@Composable
private fun VoiceSurface(
    selected: Boolean = false,
    tag: String,
    padding: Modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(AppRadius.cardSmall)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .cardShadow(shape)
            .background(AppColors.surface, shape)
            .then(if (selected) Modifier.border(AppSizes.selectedBorderWidth, AppColors.device, shape) else Modifier)
            .then(padding)
            .testTag(tag),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

/** Play, or stop while this voice is preparing or playing. [key] ends the test tag. */
@Composable
private fun PreviewButton(name: String, key: String, preview: VoicePreviewControl) {
    val active = preview.phase != null
    CircleIconButton(
        icon = if (active) AppIcons.stop(AppIconStroke.bold) else AppIcons.play(AppIconStroke.bold),
        semanticLabel = if (active) "Stop preview of $name" else "Preview $name",
        onPressed = preview.onTap.takeIf { preview.enabled },
        iconColor = if (active) AppColors.onPrimary else AppColors.text,
        background = if (active) AppColors.primary else AppColors.surface,
        modifier = Modifier
            .alpha(if (preview.enabled) 1f else AppAlpha.disabled)
            .then(if (active) Modifier else Modifier.border(AppSizes.borderWidth, AppColors.line, CircleShape))
            .testTag("voice-preview-$key"),
    )
}

/** Under a card's description: the preview stage, or why the last preview failed. */
@Composable
private fun PreviewStatus(key: String, preview: VoicePreviewControl) {
    val label = when (preview.phase) {
        VoicePreviewPhase.loading -> if (key == PHONE_KEY) "Starting phone voice…" else "Loading voice model…"
        VoicePreviewPhase.preparing -> "Preparing preview audio…"
        VoicePreviewPhase.playing -> "Playing “Hello. This is how I will sound…”"
        null -> null
    }
    if (label != null) PreviewStatusLine(label, playing = preview.phase == VoicePreviewPhase.playing)
    preview.error?.let {
        Text(
            it,
            style = AppText.caption.copy(color = AppColors.onDangerSoft),
            modifier = Modifier.testTag("voice-preview-error-$key"),
        )
    }
}

/** A voice not downloaded yet. */
@Composable
private fun DashedIcon() {
    Box(
        Modifier.size(ICON_TILE).dashedBorder(AppColors.lineDashed, ICON_TILE / 2).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        AppIconView(AppIcons.download(AppIconStroke.bold), size = 16.dp, color = AppColors.muted)
    }
}

@Composable
private fun InUsePill() {
    Pill(
        "In use",
        color = AppColors.onDeviceSoft,
        background = AppColors.deviceSoft,
        icon = AppIcons.check(2.4f),
    )
}

@Composable
private fun PreviewStatusLine(label: String, playing: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.surface2, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (playing) {
            Row(
                Modifier.height(16.dp).clearAndSetSemantics {},
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (h in PLAYING_BARS) {
                    Box(Modifier.width(BAR_WIDTH).height(h.dp).background(AppColors.text, RoundedCornerShape(2.dp)))
                }
            }
        } else {
            CircularProgressIndicator(Modifier.size(16.dp), color = AppColors.device, strokeWidth = 2.dp)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            style = AppText.caption.copy(color = AppColors.text, fontWeight = FontWeight.Medium),
        )
    }
}

@Composable
private fun TextAction(label: String, onTap: () -> Unit, tag: String) {
    Box(
        modifier = Modifier
            .heightIn(min = AppSizes.cardButtonHeight)
            .clickable(
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            )
            .padding(horizontal = 10.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = AppText.buttonOutline.copy(fontSize = 14.sp, color = AppColors.onAccentSoft))
    }
}

@Composable
private fun OutlineAction(label: String, onTap: () -> Unit, tag: String) {
    val shape = RoundedCornerShape(AppSizes.cardButtonHeight / 2)
    Box(
        modifier = Modifier
            .height(AppSizes.cardButtonHeight)
            .background(AppColors.surface, shape)
            .border(AppSizes.borderWidth, AppColors.line, shape)
            .clickable(
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            )
            .padding(horizontal = 18.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = AppText.buttonOutline.copy(fontSize = 14.sp))
    }
}

@Composable
private fun GetAction(name: String, onTap: () -> Unit, tag: String) {
    val shape = RoundedCornerShape(AppSizes.cardButtonHeight / 2)
    Row(
        modifier = Modifier
            .height(AppSizes.cardButtonHeight)
            .background(AppColors.primary, shape)
            .clickable(
                role = Role.Button,
                onClickLabel = "Download $name in Models",
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            )
            .padding(horizontal = 14.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconView(AppIcons.download(AppIconStroke.bold), size = 14.dp, color = AppColors.onPrimary)
        Spacer(Modifier.width(6.dp))
        Text("Get", style = AppText.buttonPrimary.copy(fontSize = 14.sp))
    }
}

private fun Modifier.dashedBorder(color: androidx.compose.ui.graphics.Color, radius: Dp): Modifier = drawBehind {
    val w = 1.dp.toPx()
    drawRoundRect(
        color = color,
        topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2),
        size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius.toPx()),
        style = Stroke(width = w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
    )
}
