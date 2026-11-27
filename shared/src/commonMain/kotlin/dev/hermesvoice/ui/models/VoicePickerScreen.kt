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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hermesvoice.hermes.HermesCapabilities
import dev.hermesvoice.models.ModelManager
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelRuntime
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.settings.VoiceRoutePreference
import dev.hermesvoice.ui.components.AppCard
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.CircleIconButton
import dev.hermesvoice.ui.components.Pill
import dev.hermesvoice.ui.components.SectionLabel
import dev.hermesvoice.ui.theme.AppAlpha
import dev.hermesvoice.ui.theme.AppBrushes
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppIconStroke
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppSpacing
import dev.hermesvoice.ui.theme.AppText
import dev.hermesvoice.voice.ActiveVoiceRoute
import dev.hermesvoice.voice.PREVIEW_LINE
import dev.hermesvoice.voice.ServerVoiceStatus
import dev.hermesvoice.voice.VoiceOption
import dev.hermesvoice.voice.VoiceOptionState
import dev.hermesvoice.voice.VoicePreview
import dev.hermesvoice.voice.effectiveVoiceName
import dev.hermesvoice.voice.resolveVoiceRoute
import dev.hermesvoice.voice.serverVoiceStatus
import dev.hermesvoice.voice.voiceOptions
import kotlin.math.roundToLong
import kotlinx.coroutines.launch

private val PICKER_PADDING = PaddingValues(start = AppSpacing.screen, top = 12.dp, end = AppSpacing.screen, bottom = 24.dp)
private val VOICE_CARD_PADDING = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
private val CARD_GAP = 8.dp
private val SECTION_GAP = 14.dp
private val DOT = 8.dp
private val DASH_ON = 6.dp
private val DASH_OFF = 4.dp

/** "Hello. This is how I will sound…", the start of the preview line. */
private val PREVIEW_SHORT = PREVIEW_LINE.substringBefore(" when") + "…"

/** Test-tag key for a voice: its model id, or `phone` for the phone's own voice. */
internal fun voiceKey(option: VoiceOption): String = option.spec?.id ?: "phone"

/**
 * "How Hermes sounds": every voice this phone can speak with, which one is in use, a preview
 * of each installed one, and what the Hermes server offers.
 *
 * Choosing a voice writes [dev.hermesvoice.settings.AppSettings.ttsModelId] (null for the
 * phone's voice). A voice that is not downloaded sends the user to Models with [onGet].
 * [onChangeRoute] opens Settings, where "Who does the talking" is chosen. [capabilities] are
 * the probed capabilities of the active server (null when there is none) and [serverHost]
 * its host label. Previews go through [preview]; [previewBlocked] is true while a voice
 * session runs, and then no preview starts. Any preview stops when the screen goes away.
 *
 * [lfm3VoiceReady], [lfm3SpeedRtf] and [lfm3Benchmark] drive the LFM3 Omni voice's speed
 * panel, as on the Models screen before.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoicePickerScreen(
    manager: ModelManager,
    settings: SettingsController,
    preview: VoicePreview,
    capabilities: HermesCapabilities?,
    serverHost: String,
    onBack: () -> Unit,
    onGet: () -> Unit,
    onChangeRoute: () -> Unit,
    modifier: Modifier = Modifier,
    previewBlocked: Boolean = false,
    lfm3VoiceReady: () -> Boolean = { false },
    lfm3SpeedRtf: suspend () -> Double? = { null },
    lfm3Benchmark: suspend () -> Map<String, Any?> = {
        throw IllegalStateException("LFM3 Omni is not fully downloaded.")
    },
) {
    val statuses by manager.statuses.collectAsStateWithLifecycle()
    val current by settings.state.collectAsStateWithLifecycle()
    val previewState by preview.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    DisposableEffect(preview) { onDispose { preview.stop() } }

    val options = voiceOptions(manager.catalog, statuses, current.ttsModelId)
    val voiceName = effectiveVoiceName(manager.catalog, statuses, current.ttsModelId)
    val route = resolveVoiceRoute(current.voiceRoute, capabilities)

    fun choose(option: VoiceOption) {
        preview.stop()
        scope.launch { settings.update { it.copy(ttsModelId = option.spec?.id) } }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, end = AppSpacing.screen),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(
                icon = AppIcons.chevronLeft(AppIconStroke.bold),
                semanticLabel = "Back",
                onPressed = onBack,
                raised = true,
                modifier = Modifier.testTag("voice-picker-back"),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "How Hermes sounds",
                style = AppText.screenTitle.copy(fontSize = 26.sp),
                modifier = Modifier.weight(1f).semantics { heading() },
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(PICKER_PADDING),
        ) {
            RouteCard(current.voiceRoute, route, voiceName, onChangeRoute)
            if (previewBlocked) {
                Spacer(Modifier.height(CARD_GAP))
                Text(
                    "Previews are off while a voice session is running.",
                    style = AppText.caption,
                    modifier = Modifier.testTag("voice-preview-blocked"),
                )
            }
            Spacer(Modifier.height(SECTION_GAP))
            DotLabel("On this phone", AppColors.device)
            for (option in options) {
                Spacer(Modifier.height(CARD_GAP))
                val key = voiceKey(option)
                val isLfm3 = option.spec?.runtime == ModelRuntime.litertLfm3Voice
                VoiceCard(
                    option = option,
                    playing = previewState.playing == option.pick,
                    error = if (previewState.failed == option.pick) previewState.error else null,
                    canPreview = option.playable && !previewBlocked,
                    onPreview = {
                        if (previewState.playing == option.pick) preview.stop() else preview.play(option.pick)
                    },
                    onUse = { choose(option) },
                    onGet = {
                        preview.stop()
                        onGet()
                    },
                    footer = if (isLfm3 && option.playable && lfm3VoiceReady()) {
                        {
                            Lfm3VoicePanel(
                                spec = option.spec!!,
                                previewNote = previewState.lfm3FirstSoundMs?.let {
                                    "First sound after ${fixed(it / 1000, 1)} s."
                                },
                                speedRtf = lfm3SpeedRtf,
                                benchmark = lfm3Benchmark,
                            )
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.testTag("voice-card-$key"),
                )
            }
            Spacer(Modifier.height(SECTION_GAP))
            DotLabel("From the Hermes server", AppColors.accent)
            Spacer(Modifier.height(CARD_GAP))
            ServerVoiceCard(serverVoiceStatus(capabilities), serverHost)
            Spacer(Modifier.height(SECTION_GAP))
            Row(Modifier.testTag("voice-language-note")) {
                AppIconView(AppIcons.info(2f), size = 16.dp, color = AppColors.muted, modifier = Modifier.padding(top = 1.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "Sentences your voice can't read, such as Bangla, are spoken by the phone voice.",
                    style = AppText.caption,
                )
            }
        }
    }
}

@Composable
private fun DotLabel(text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(DOT).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        SectionLabel(text)
    }
}

/** The route card at the top: who does the talking, and which voice that means now. */
@Composable
private fun RouteCard(
    preference: VoiceRoutePreference,
    route: ActiveVoiceRoute,
    voiceName: String,
    onChange: () -> Unit,
) {
    val title = when (preference) {
        VoiceRoutePreference.automatic -> "Automatic"
        VoiceRoutePreference.onDevice -> "Always on-device"
        VoiceRoutePreference.hermes -> "Always Hermes"
    }
    val lead = when (preference) {
        VoiceRoutePreference.automatic -> "Server voice if there is one."
        VoiceRoutePreference.onDevice -> "This phone speaks."
        VoiceRoutePreference.hermes -> "The server's voice only."
    }
    val now = when (route) {
        ActiveVoiceRoute.onDevice -> voiceName
        ActiveVoiceRoute.hermesNative -> "the server's voice, which this build cannot play yet"
        ActiveVoiceRoute.textOnly -> "text chat only, the server has no voice"
    }
    AppCard(
        radius = AppRadius.cardSmall,
        padding = PaddingValues(start = 14.dp, top = 12.dp, end = 6.dp, bottom = 12.dp),
        modifier = Modifier.fillMaxWidth().testTag("voice-route-card"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(AppSizes.circleIconButton).background(AppBrushes.accent, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                AppIconView(AppIcons.route(1.8f), size = AppSizes.iconDefault, color = AppColors.onPrimary)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = AppText.title)
                Spacer(Modifier.height(2.dp))
                Text(
                    buildAnnotatedString {
                        append("$lead Now: ")
                        withStyle(
                            SpanStyle(
                                fontWeight = FontWeight.SemiBold,
                                color = if (route == ActiveVoiceRoute.onDevice) AppColors.onDeviceSoft else AppColors.text,
                            ),
                        ) { append(now) }
                        append(".")
                    },
                    style = AppText.caption,
                    modifier = Modifier.testTag("voice-route-now"),
                )
            }
            Box(
                modifier = Modifier
                    .heightIn(min = AppSizes.circleIconButton)
                    .testTag("voice-route-change")
                    .clickable(
                        role = Role.Button,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onChange,
                    )
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Change",
                    style = AppText.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppColors.onAccentSoft),
                )
            }
        }
    }
}

/** A dashed outline following a rounded rectangle of [radius]. */
private fun Modifier.dashedOutline(color: Color, radius: Dp, width: Dp = AppSizes.borderWidth): Modifier =
    drawBehind {
        val stroke = width.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = Size(size.width - stroke, size.height - stroke),
            cornerRadius = CornerRadius(radius.toPx()),
            style = Stroke(
                width = stroke,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH_ON.toPx(), DASH_OFF.toPx())),
            ),
        )
    }

/** Round preview button: play, stop while playing, or a dashed placeholder when it can't play. */
@Composable
private fun PreviewButton(name: String, playing: Boolean, playable: Boolean, enabled: Boolean, onTap: () -> Unit, tag: String) {
    val size = AppSizes.circleIconButton
    if (!playable) {
        Box(
            modifier = Modifier.size(size).dashedOutline(AppColors.idleBar, size / 2).testTag(tag)
                .semantics { contentDescription = "No preview: $name is not ready"; disabled() },
            contentAlignment = Alignment.Center,
        ) {
            AppIconView(AppIcons.play(AppIconStroke.bold), size = 16.dp, color = AppColors.muted)
        }
        return
    }
    Box(
        modifier = Modifier
            .size(size)
            .alpha(if (enabled || playing) 1f else AppAlpha.disabled)
            .clip(CircleShape)
            .background(if (playing) AppColors.primary else AppColors.surface, CircleShape)
            .then(if (playing) Modifier else Modifier.border(AppSizes.borderWidth, AppColors.line, CircleShape))
            .testTag(tag)
            .semantics {
                contentDescription = if (playing) "Stop preview of $name" else "Preview $name"
                selected = playing
            }
            .clickable(
                enabled = enabled || playing,
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (playing) {
            AppIconView(AppIcons.stop(AppIconStroke.bold), size = 14.dp, color = AppColors.onPrimary)
        } else {
            AppIconView(AppIcons.play(AppIconStroke.bold), size = 16.dp, color = AppColors.text)
        }
    }
}

/** What a voice card says under its name: what the voice is like, then what it still needs. */
internal fun voiceDescription(option: VoiceOption): String {
    val spec = option.spec
        ?: return "No download. Sounds robotic. Reads every language the phone has a voice for."
    spec.unavailableReason?.let { return "${spec.summary} $it" }
    val needs = option.missing.joinToString(" and ") { "${it.name} (${formatBytes(it.downloadBytes)})" }
    val tail = when {
        option.state != VoiceOptionState.get -> null
        !option.installed && needs.isNotEmpty() -> "Not downloaded; also needs $needs."
        !option.installed -> "Not downloaded."
        needs.isNotEmpty() -> "Also needs $needs, which is not downloaded."
        else -> null
    }
    return if (tail == null) spec.summary else "${spec.summary} $tail"
}

/** "Downloading 42%", "Verifying…" or "Unpacking…" for the download in flight. */
internal fun busyLine(status: ModelStatus): String = when (status.phase) {
    ModelPhase.verifying -> "Verifying…"
    ModelPhase.unpacking -> "Unpacking…"
    else -> "Downloading ${(status.progress * 100).roundToLong()}%"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceCard(
    option: VoiceOption,
    playing: Boolean,
    error: String?,
    canPreview: Boolean,
    onPreview: () -> Unit,
    onUse: () -> Unit,
    onGet: () -> Unit,
    modifier: Modifier = Modifier,
    footer: (@Composable () -> Unit)? = null,
) {
    val key = voiceKey(option)
    val spec = option.spec
    val inUse = option.state == VoiceOptionState.inUse
    val meta = if (spec == null) "Many languages · built in" else "${spec.languages} · ${formatBytes(spec.downloadBytes)}"
    AppCard(
        radius = AppRadius.cardSmall,
        padding = VOICE_CARD_PADDING,
        borderColor = if (inUse) AppColors.device else null,
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (option.state == VoiceOptionState.unavailable) AppAlpha.disabled else 1f)
            .semantics { selected = inUse },
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PreviewButton(
                    name = option.name,
                    playing = playing,
                    playable = option.playable,
                    enabled = canPreview,
                    onTap = onPreview,
                    tag = "voice-preview-$key",
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(option.name, style = AppText.title)
                    Spacer(Modifier.height(2.dp))
                    Text(meta, style = AppText.caption)
                }
                Spacer(Modifier.width(8.dp))
                when (option.state) {
                    VoiceOptionState.inUse -> Tag("In use", TagTone.inUse, Modifier.testTag("voice-in-use-$key"))
                    VoiceOptionState.use -> SmallButton("Use", onUse, "voice-use-$key")
                    VoiceOptionState.get -> SmallButton(
                        "Get", onGet, "voice-get-$key",
                        primary = true,
                        icon = AppIcons.download(AppIconStroke.bold),
                    )
                    VoiceOptionState.busy -> Tag(
                        busyLine(option.busyStatus ?: ModelStatus()),
                        TagTone.quiet,
                        Modifier.testTag("voice-busy-$key"),
                    )
                    VoiceOptionState.unavailable -> Tag("Not available", TagTone.quiet)
                }
            }
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (option.recommended) Tag("Recommended", TagTone.recommended)
                Text(voiceDescription(option), style = AppText.caption, modifier = Modifier.testTag("voice-description-$key"))
            }
            if (playing) {
                Spacer(Modifier.height(6.dp))
                PlayingStrip()
            }
            if (error != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    error,
                    style = AppText.caption.copy(color = AppColors.warning),
                    modifier = Modifier.testTag("voice-preview-error-$key"),
                )
            }
            footer?.invoke()
        }
    }
}

@Composable
private fun PlayingStrip() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.surface2, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("voice-playing"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            for (h in listOf(6, 14, 9, 16, 7)) {
                Box(Modifier.width(3.dp).height(h.dp).background(AppColors.text, RoundedCornerShape(2.dp)))
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            "Playing “$PREVIEW_SHORT”",
            style = AppText.caption.copy(fontWeight = FontWeight.Medium, color = AppColors.text),
        )
    }
}

/** The server's own voice: offered or not, and why the phone speaks instead. */
@Composable
private fun ServerVoiceCard(status: ServerVoiceStatus, host: String) {
    val radius = AppRadius.cardSmall
    val (tag, reason) = when (status) {
        ServerVoiceStatus.notConnected ->
            "Not connected" to "Connect to a Hermes server to see whether it has a voice of its own."
        ServerVoiceStatus.notOffered ->
            "Not offered" to "No voice on this server, so your phone speaks."
        ServerVoiceStatus.notSupported ->
            "Not supported yet" to "This server has a voice, but this build cannot play it yet."
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.surface.copy(alpha = AppAlpha.ghostCard), RoundedCornerShape(radius))
            .dashedOutline(AppColors.idleBar, radius)
            .padding(VOICE_CARD_PADDING)
            .testTag("voice-server-card"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(AppSizes.circleIconButton).background(AppColors.accentSoft, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                AppIconView(AppIcons.server(1.8f), size = 20.dp, color = AppColors.onAccentSoft)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Server voice", style = AppText.title)
                Spacer(Modifier.height(2.dp))
                Text(
                    host.ifEmpty { "No server" },
                    style = if (host.isEmpty()) AppText.caption else AppText.mono(12.sp, color = AppColors.muted),
                    modifier = Modifier.testTag("voice-server-host"),
                )
            }
            Spacer(Modifier.width(8.dp))
            Pill(tag, color = AppColors.muted, background = AppColors.surface, modifier = Modifier.testTag("voice-server-tag"))
        }
        Spacer(Modifier.height(6.dp))
        Text(reason, style = AppText.caption, modifier = Modifier.testTag("voice-server-reason"))
    }
}
