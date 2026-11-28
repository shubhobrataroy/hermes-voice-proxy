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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.settings.VoiceRoutePreference
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.CircleIconButton
import dev.hermesvoice.ui.components.Pill
import dev.hermesvoice.ui.components.cardShadow
import dev.hermesvoice.ui.models.formatBytes
import dev.hermesvoice.ui.theme.AppBrushes
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppIconStroke
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppSpacing
import dev.hermesvoice.ui.theme.AppText
import kotlinx.coroutines.launch

/** The line spoken by the preview button. */
internal const val VOICE_PREVIEW_LINE = "Hello. This is how I will sound when I read replies to you."

private val CARD_GAP = 8.dp
private val SECTION_GAP = 6.dp
private val SECTION_DOT = 8.dp
private val ROW_GAP = 12.dp
private val ICON_TILE = 44.dp
private val ICON_TILE_RADIUS = 14.dp
private val BAR_WIDTH = 3.dp

/** Heights of the five bars of the "playing" status, in dp. */
private val PLAYING_BARS = listOf(6, 14, 9, 16, 7)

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
 * hear the one in use) and the ones still to fetch from Models; "From the Hermes server" says
 * whether the server has a voice.
 *
 * Only the voice in use can be previewed: changing voices rebuilds the speech engines, so the
 * others offer Use first.
 *
 * @param speaking whether Hermes is speaking now; a preview shows its status while it is.
 * @param speakPreview speaks [VOICE_PREVIEW_LINE] with the voice in use.
 * @param stopPreview stops speaking.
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
    modifier: Modifier = Modifier,
    speaking: Boolean = false,
    speakPreview: suspend () -> Unit = {},
    stopPreview: suspend () -> Unit = {},
) {
    val statuses by manager.statuses.collectAsStateWithLifecycle()
    val current by settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var previewing by remember { mutableStateOf(false) }
    var previewRun by remember { mutableStateOf(0) }
    // A preview ends when Hermes stops speaking.
    LaunchedEffect(speaking) { if (!speaking) previewing = false }

    fun installed(id: String) = statuses[id]?.phase == ModelPhase.installed
    val voices = manager.catalog.filter { it.kind == ModelKind.tts && it.available }
    val inUse = current.ttsModelId?.takeIf { id ->
        installed(id) && manager.spec(id)?.requires.orEmpty().all { installed(it) }
    }
    val inUseName = inUse?.let { manager.spec(it)?.name } ?: PHONE_VOICE

    fun use(id: String?) {
        previewing = false
        scope.launch { settings.update { it.copy(ttsModelId = id) } }
    }

    fun togglePreview() {
        if (previewing) {
            previewing = false
            scope.launch { stopPreview() }
        } else {
            previewing = true
            val run = ++previewRun
            scope.launch {
                // Speech that fails or ends at once may never show as [speaking].
                speakPreview()
                if (run == previewRun) previewing = false
            }
        }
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
            Spacer(Modifier.height(SECTION_GAP))
            SectionHeading("On this phone", AppColors.device)
            for (spec in voices) {
                val missing = spec.requires.filter { !installed(it) }.mapNotNull { manager.spec(it) }
                VoiceCard(
                    spec = spec,
                    installed = installed(spec.id),
                    selected = inUse == spec.id,
                    missing = missing,
                    previewing = previewing && inUse == spec.id,
                    onUse = { use(spec.id) },
                    onPreview = ::togglePreview,
                    onGet = onOpenModels,
                )
            }
            PhoneVoiceCard(
                selected = inUse == null,
                previewing = previewing && inUse == null,
                onUse = { use(null) },
                onPreview = ::togglePreview,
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

private const val PHONE_VOICE = "Phone voice"

/** Short descriptions of the catalogue's voices, in the words of the design. */
private fun blurb(spec: ModelSpec): String = when (spec.id) {
    ModelIds.piperLessac -> "Natural, and quick to answer."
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
    previewing: Boolean,
    onUse: () -> Unit,
    onPreview: () -> Unit,
    onGet: () -> Unit,
) {
    val meta = "${spec.languages} · ${formatBytes(spec.downloadBytes)}"
    // A voice that reads another model's files is ready only when those are on the phone too.
    val ready = installed && missing.isEmpty()
    val needs = missing.joinToString(" and ") { "${it.name} (${formatBytes(it.downloadBytes)})" }
    val note = buildString {
        append(blurb(spec))
        when {
            !installed && missing.isNotEmpty() -> append(" Not downloaded; also needs $needs.")
            !installed -> append(" Not downloaded.")
            missing.isNotEmpty() -> append(" Needs $needs.")
        }
    }
    VoiceSurface(selected = selected, tag = "voice-${spec.id}") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when {
                !ready -> DashedIcon()
                selected -> PreviewButton(spec.name, previewing, onPreview)
                else -> QuietIcon()
            }
            Spacer(Modifier.width(ROW_GAP))
            Column(Modifier.weight(1f)) {
                Text(spec.name, style = AppText.title)
                Text(meta, style = AppText.caption)
            }
            Spacer(Modifier.width(8.dp))
            when {
                selected && ready -> InUsePill()
                ready -> OutlineAction("Use", onUse, tag = "voice-use-${spec.id}")
                else -> GetAction(spec.name, onGet, tag = "voice-get-${spec.id}")
            }
        }
        if (selected && spec.id == ModelIds.piperLessac) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill("Recommended", color = AppColors.onAccentSoft, background = AppColors.accentSoft)
                Spacer(Modifier.width(8.dp))
                Text(note, style = AppText.caption)
            }
        } else {
            Text(note, style = AppText.caption)
        }
        if (previewing) PlayingStatus()
    }
}

@Composable
private fun PhoneVoiceCard(selected: Boolean, previewing: Boolean, onUse: () -> Unit, onPreview: () -> Unit) {
    VoiceSurface(selected = selected, tag = "voice-phone") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selected) PreviewButton(PHONE_VOICE, previewing, onPreview) else QuietIcon()
            Spacer(Modifier.width(ROW_GAP))
            Column(Modifier.weight(1f)) {
                Text(PHONE_VOICE, style = AppText.title)
                Text("Many languages · built in", style = AppText.caption)
            }
            Spacer(Modifier.width(8.dp))
            if (selected) InUsePill() else OutlineAction("Use", onUse, tag = "voice-use-phone")
        }
        Text("No download. Sounds robotic. Reads the most languages.", style = AppText.caption)
        if (previewing) PlayingStatus()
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
            if (server.hasVoice) {
                Pill("Offered", color = AppColors.onAccentSoft, background = AppColors.accentSoft)
            } else {
                Pill("Not offered", color = AppColors.muted, background = AppColors.surface)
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

@Composable
private fun PreviewButton(name: String, playing: Boolean, onTap: () -> Unit) {
    CircleIconButton(
        icon = if (playing) AppIcons.stop(AppIconStroke.bold) else AppIcons.play(AppIconStroke.bold),
        semanticLabel = if (playing) "Stop preview of $name" else "Preview $name",
        onPressed = onTap,
        iconColor = if (playing) AppColors.onPrimary else AppColors.text,
        background = if (playing) AppColors.primary else AppColors.surface,
        modifier = Modifier
            .then(if (playing) Modifier else Modifier.border(AppSizes.borderWidth, AppColors.line, CircleShape))
            .testTag("voice-preview"),
    )
}

/** A downloaded voice that is not in use: a speaker, since only the voice in use can play. */
@Composable
private fun QuietIcon() {
    Box(
        Modifier.size(ICON_TILE).border(AppSizes.borderWidth, AppColors.line, CircleShape).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        AppIconView(AppIcons.speaker(AppIconStroke.bold), size = 16.dp, color = AppColors.muted)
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
private fun PlayingStatus() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.surface2, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.height(16.dp).clearAndSetSemantics {},
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (h in PLAYING_BARS) {
                Box(Modifier.width(BAR_WIDTH).height(h.dp).background(AppColors.text, RoundedCornerShape(2.dp)))
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            "Playing “Hello. This is how I will sound…”",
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
