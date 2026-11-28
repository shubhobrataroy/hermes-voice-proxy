package dev.hermesvoice.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hermesvoice.connection.ConnectionController
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.phonetools.PhoneTools
import dev.hermesvoice.settings.AppSettings
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.settings.VoiceRoutePreference
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.AppSwitch
import dev.hermesvoice.ui.components.SectionLabel
import dev.hermesvoice.ui.components.cardShadow
import dev.hermesvoice.ui.theme.AppAlpha
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppSpacing
import dev.hermesvoice.ui.theme.AppText
import kotlinx.coroutines.launch
import dev.hermesvoice.voice.PHONE_VOICE_NAME

/** Spoken-language choices: tag (null = auto-detect) and display name. */
private val languages: List<Pair<String?, String>> = listOf(
    null to "Auto-detect",
    "en-US" to "English (US)",
    "en-GB" to "English (UK)",
    "en-IN" to "English (India)",
    "hi-IN" to "Hindi",
    "bn-IN" to "Bengali",
    "es-ES" to "Spanish",
    "fr-FR" to "French",
    "de-DE" to "German",
)

private fun languageName(tag: String?): String =
    languages.firstOrNull { it.first == tag }?.second ?: tag ?: "Auto-detect"

private class RouteOption(val value: VoiceRoutePreference, val title: String, val caption: String, val tag: String)

private val routeOptions = listOf(
    RouteOption(
        VoiceRoutePreference.automatic,
        "Automatic",
        "Hermes voice when the server has it, this phone otherwise",
        "route-automatic",
    ),
    RouteOption(
        VoiceRoutePreference.onDevice,
        "Always on-device",
        "Audio never leaves the phone; only text is sent",
        "route-on-device",
    ),
    RouteOption(
        VoiceRoutePreference.hermes,
        "Always Hermes",
        "Falls back to text chat if the server has no voice",
        "route-hermes",
    ),
)

private val groupShape = RoundedCornerShape(AppRadius.cardSmall)
private val rowInset = 16.dp
private val radioSize = 20.dp
private val radioGap = 12.dp
private val rowMinHeight = 50.dp

/**
 * Settings tab content. The app shell supplies navigation and safe area.
 *
 * [companionSpec] is the installed model that can word spoken updates and rewrite replies (or
 * null). [voiceName] is the voice that speaks now, shown on the "Voice" row. [modelName]
 * resolves a catalogue id to its display name for the "Voice models" row, which names the
 * recogniser; ids it does not know show the phone's built-in one. [onChangeServer] opens Servers, whose
 * row shows [activeServerName] (the server in use);
 * [onOpenModels] opens the Models tab and [onOpenVoice] opens "How Hermes sounds". [phoneTools] is the phone's MCP server for Hermes; the
 * "Hermes on this phone" section is left out where there is none.
 */
@Composable
fun SettingsScreen(
    settings: SettingsController,
    connection: ConnectionController,
    companionSpec: ModelSpec?,
    onChangeServer: () -> Unit,
    modifier: Modifier = Modifier,
    modelName: (String) -> String? = { null },
    onOpenModels: () -> Unit = {},
    onOpenVoice: () -> Unit = {},
    phoneTools: PhoneTools? = null,
    activeServerName: String? = null,
    voiceName: String = PHONE_VOICE_NAME,
    /** Settings → About → "Replay onboarding". Null hides the About section. */
    onReplayOnboarding: (() -> Unit)? = null,
) {
    val current by settings.state.collectAsStateWithLifecycle()
    val conn by connection.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var pickingLanguage by rememberSaveable { mutableStateOf(false) }

    fun change(f: (AppSettings) -> AppSettings) {
        scope.launch { settings.update(f) }
    }

    Column(modifier = modifier.verticalScroll(rememberScrollState())) {
        Box(Modifier.padding(start = AppSpacing.screen, top = 20.dp, end = AppSpacing.screen)) {
            Text("Settings", style = AppText.screenTitle, modifier = Modifier.semantics { heading() })
        }
        Column(Modifier.padding(start = AppSpacing.screen, top = 12.dp, end = AppSpacing.screen, bottom = 20.dp)) {
            SectionLabel("Who does the talking")
            Spacer(Modifier.height(8.dp))
            Group {
                routeOptions.forEachIndexed { i, o ->
                    if (i > 0) GroupDivider(inset = rowInset + radioSize + radioGap)
                    RadioRow(
                        title = o.title,
                        caption = o.caption,
                        selected = current.voiceRoute == o.value,
                        tag = o.tag,
                        onTap = { change { it.copy(voiceRoute = o.value) } },
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            SectionLabel("Conversation")
            Spacer(Modifier.height(8.dp))
            Group {
                SwitchRow(
                    title = "Hands-free",
                    caption = "Notices when you start and stop speaking",
                    value = current.handsFree,
                    tag = "switch-hands-free",
                    onChanged = { v -> change { it.copy(handsFree = v) } },
                )
                GroupDivider()
                SwitchRow(
                    title = "Interrupt by speaking",
                    caption = "Not available yet — tap the mic button to interrupt",
                    value = current.interruptBySpeaking,
                    tag = "switch-interrupt",
                    onChanged = null,
                )
                GroupDivider()
                SwitchRow(
                    title = "Keep screen awake",
                    caption = "During a voice session",
                    value = current.keepScreenAwake,
                    tag = "switch-keep-awake",
                    onChanged = { v -> change { it.copy(keepScreenAwake = v) } },
                )
                GroupDivider()
                SwitchRow(
                    title = "Keep me company while Hermes works",
                    caption = "Short spoken updates on what it is doing",
                    value = current.narrateThinking,
                    tag = "switch-narrate",
                    onChanged = { v -> change { it.copy(narrateThinking = v) } },
                )
                GroupDivider()
                SwitchRow(
                    title = "Rewrite replies for listening",
                    caption = if (companionSpec == null) {
                        "Needs Gemma 4 E2B from the Models screen"
                    } else {
                        "On-device, by ${companionSpec.name}"
                    },
                    value = current.rewriteReplies && companionSpec != null,
                    tag = "switch-rewrite",
                    onChanged = if (companionSpec == null) null else { v -> change { it.copy(rewriteReplies = v) } },
                )
            }
            Spacer(Modifier.height(18.dp))
            SectionLabel("Server and speech")
            Spacer(Modifier.height(8.dp))
            Group {
                NavRow(
                    title = "Servers",
                    value = activeServerName
                        ?: if (conn.serverUrl == null) "Not connected" else conn.hostLabel,
                    mono = activeServerName == null && conn.serverUrl != null,
                    tag = "row-server",
                    onTap = onChangeServer,
                )
                GroupDivider()
                NavRow(
                    title = "Voice",
                    value = voiceName,
                    tag = "row-voice",
                    onTap = onOpenVoice,
                )
                GroupDivider()
                NavRow(
                    title = "Voice models",
                    value = recogniserSummary(current, modelName),
                    tag = "row-model",
                    onTap = onOpenModels,
                )
                GroupDivider()
                NavRow(
                    title = "Spoken language",
                    value = languageName(current.spokenLanguage),
                    tag = "row-language",
                    onTap = { pickingLanguage = true },
                )
            }
            if (phoneTools != null) PhoneToolsSection(phoneTools)
            if (onReplayOnboarding != null) {
                SectionLabel("About")
                Group {
                    NavRow(
                        title = "Replay onboarding",
                        value = "Show the first-run setup again",
                        tag = "row-replay-onboarding",
                        onTap = onReplayOnboarding,
                    )
                }
            }
        }
    }

    if (pickingLanguage) {
        LanguageSheet(
            current = current.spokenLanguage,
            onPicked = { tag ->
                change { it.copy(spokenLanguage = tag) }
                pickingLanguage = false
            },
            onDismiss = { pickingLanguage = false },
        )
    }
}

/** The recogniser's name, or the phone's built-in one when unset. The voice has its own row. */
private fun recogniserSummary(settings: AppSettings, modelName: (String) -> String?): String =
    settings.sttModelId?.let(modelName) ?: "Phone recogniser"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguageSheet(current: String?, onPicked: (String?) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = AppColors.surface,
        shape = RoundedCornerShape(topStart = AppRadius.card, topEnd = AppRadius.card),
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("language-sheet")
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding(),
        ) {
            Box(Modifier.padding(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 8.dp)) {
                SectionLabel("Spoken language")
            }
            for ((tag, name) in languages) {
                val isCurrent = tag == current
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = rowMinHeight)
                        .testTag("language-${tag ?: "auto"}")
                        .semantics(mergeDescendants = true) { contentDescription = name }
                        .clickable(
                            role = Role.Button,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onPicked(tag) },
                        )
                        .semantics { selected = isCurrent }
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        name,
                        style = AppText.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
                        modifier = Modifier.weight(1f),
                    )
                    if (isCurrent) {
                        AppIconView(AppIcons.check(2.2f), size = 18.dp, color = AppColors.accent)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** White card whose children are separated by hairlines. */
@Composable
internal fun Group(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .cardShadow(groupShape)
            .background(AppColors.surface, groupShape)
            .clip(groupShape),
    ) {
        content()
    }
}

/** Hairline between two rows of a [Group], starting [inset] in so it lines up with the text. */
@Composable
internal fun GroupDivider(inset: Dp = rowInset) {
    Box(
        Modifier
            .padding(start = inset)
            .fillMaxWidth()
            .height(AppSizes.borderWidth)
            .background(AppColors.line),
    )
}

@Composable
private fun RadioRow(title: String, caption: String, selected: Boolean, tag: String, onTap: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .semantics(mergeDescendants = true) { contentDescription = "$title. $caption" }
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            )
            .padding(horizontal = rowInset, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(radioSize)
                .background(AppColors.surface, CircleShape)
                .border(if (selected) 6.dp else 2.dp, if (selected) AppColors.accent else AppColors.muted, CircleShape),
        )
        Spacer(Modifier.width(radioGap))
        Column(Modifier.weight(1f)) {
            Text(title, style = AppText.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
            Spacer(Modifier.height(2.dp))
            Text(caption, style = AppText.caption)
        }
    }
}

@Composable
internal fun SwitchRow(title: String, caption: String, value: Boolean, tag: String, onChanged: ((Boolean) -> Unit)?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (onChanged == null) AppAlpha.disabled else 1f)
            .padding(horizontal = rowInset, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The switch carries the spoken label; the visible texts are not read a second time.
        Column(Modifier.weight(1f).clearAndSetSemantics {}) {
            Text(title, style = AppText.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium))
            Spacer(Modifier.height(2.dp))
            Text(caption, style = AppText.caption)
        }
        Spacer(Modifier.width(12.dp))
        AppSwitch(
            value = value,
            onChanged = onChanged,
            semanticLabel = if (onChanged == null) "$title. $caption" else title,
            modifier = Modifier.testTag(tag),
        )
    }
}

@Composable
internal fun NavRow(title: String, value: String, tag: String, onTap: () -> Unit, mono: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = rowMinHeight)
            .testTag(tag)
            .semantics(mergeDescendants = true) { contentDescription = "$title, $value" }
            .clickable(
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            )
            .padding(horizontal = rowInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Text(title, style = AppText.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium))
        Spacer(Modifier.width(12.dp))
        // The value takes the rest of the row and sits against the chevron.
        Text(
            value,
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            textAlign = TextAlign.End,
            style = if (mono) {
                AppText.mono(12.sp, color = AppColors.muted)
            } else {
                AppText.bodyMuted.copy(fontSize = 13.sp)
            },
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        AppIconView(AppIcons.chevronRight(2f), size = 16.dp, color = AppColors.muted)
    }
}
