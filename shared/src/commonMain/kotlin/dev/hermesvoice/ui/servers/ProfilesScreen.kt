package dev.hermesvoice.ui.servers

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hermesvoice.connection.hostLabelOf
import dev.hermesvoice.hermes.profileUrl
import dev.hermesvoice.servers.HermesProfile
import dev.hermesvoice.servers.ServerProfile
import dev.hermesvoice.ui.components.AppCard
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.CircleIconButton
import dev.hermesvoice.ui.components.Pill
import dev.hermesvoice.ui.components.PrimaryButton
import dev.hermesvoice.ui.components.SecondaryButton
import dev.hermesvoice.ui.settings.SwitchRow
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppSpacing
import dev.hermesvoice.ui.theme.AppText
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

@Composable
internal fun ProfilePickerContent(
    server: ServerProfile,
    activeRoute: String?,
    canSwitch: Boolean,
    status: String?,
    onSelect: (HermesProfile) -> Unit,
    onServers: () -> Unit,
    onManage: () -> Unit,
    working: Boolean = false,
) {
    val host = hostLabelOf(server.baseUrl)
    val serverLabel = if (server.name == host) host else "${server.name} · $host"
    Column(
        Modifier.fillMaxWidth().testTag("profile-switcher").padding(horizontal = AppSpacing.screen).padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Talk to…", style = AppText.screenTitle, modifier = Modifier.semantics { heading() })
                Text(serverLabel, style = AppText.caption)
            }
            TextButton(onClick = onServers, enabled = !working) { Text("Servers") }
        }
        ProfileStatus(status)
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            server.profiles.forEach { profile ->
                val selected = profile.route == activeRoute
                Row(
                    Modifier.fillMaxWidth()
                        .testTag("profile-${server.id}-${profile.route}")
                        .clip(RoundedCornerShape(AppRadius.field))
                        .background(if (selected) AppColors.accentSoft else AppColors.surface)
                        .selectable(selected, enabled = canSwitch, role = Role.RadioButton, onClick = { onSelect(profile) })
                        .heightIn(min = 54.dp)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProfileAvatar(profile)
                    Column(Modifier.weight(1f)) {
                        Text(profile.label, style = AppText.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        profile.description?.let { Text(it, style = AppText.caption, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    if (selected) AppIconView(AppIcons.check(), size = 18.dp, color = AppColors.accent)
                    else profile.lastUsed?.let { Text(lastUsedLabel(it), style = AppText.caption) }
                }
            }
        }
        Text("Switching starts a fresh turn. Your chat stays with its profile.", style = AppText.caption)
        SecondaryButton("Manage profiles", onPressed = onManage.takeUnless { working })
    }
}

@Composable
internal fun ProfileListContent(
    server: ServerProfile,
    activeRoute: String?,
    confirmSwitch: Boolean,
    working: Boolean,
    canSwitch: Boolean,
    status: String?,
    voiceName: (HermesProfile) -> String,
    onBack: () -> Unit,
    onRefresh: (() -> Unit)?,
    onSelect: (HermesProfile) -> Unit,
    onDetails: (String) -> Unit,
    onAdd: () -> Unit,
    onConfirmSwitch: (Boolean) -> Unit,
) {
    Column(
        Modifier.fillMaxSize().testTag("profiles-manage").padding(horizontal = AppSpacing.screen),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ProfileToolbar(onBack, onRefresh, showRefresh = true)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = AppSpacing.screen),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Profiles", style = AppText.screenTitle, modifier = Modifier.semantics { heading() })
                Text("Separate agents on ${server.name}. Pick who you’re talking to.", style = AppText.bodyMuted)
            }
            ProfileStatus(status)
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                server.profiles.forEach { profile ->
                    val selected = profile.route == activeRoute
                    AppCard(
                        modifier = Modifier.fillMaxWidth(),
                        padding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                        radius = AppRadius.cardSmall,
                        borderColor = AppColors.accent.takeIf { selected },
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = selected,
                                enabled = canSwitch,
                                onClick = { onSelect(profile) },
                                colors = RadioButtonDefaults.colors(selectedColor = AppColors.accent),
                                modifier = Modifier.testTag("profile-use-${profile.route}").semantics { contentDescription = "Use ${profile.label}" },
                            )
                            Row(
                                Modifier.weight(1f).clip(RoundedCornerShape(AppRadius.field))
                                    .clickable(enabled = !working, role = Role.Button, onClickLabel = "Open ${profile.label} details") { onDetails(profile.route) }
                                    .testTag("profile-details-${profile.route}")
                                    .padding(vertical = 8.dp, horizontal = 3.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ProfileAvatar(profile)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                        Text(profile.label, style = AppText.title)
                                        if (selected) Pill("In use", AppColors.onDeviceSoft, AppColors.deviceSoft)
                                    }
                                    profile.description?.let {
                                        Text(it, style = AppText.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                    val skills = profile.skillCount?.let { "$it ${if (it == 1) "skill" else "skills"}" }
                                    Text(listOfNotNull(skills, "Speaks as ${voiceName(profile)}").joinToString(" · "), style = AppText.caption)
                                }
                                AppIconView(AppIcons.chevronRight(), color = AppColors.muted, size = 16.dp)
                            }
                        }
                    }
                }
            }
            Column(
                Modifier.fillMaxWidth().background(AppColors.accentSoft, RoundedCornerShape(AppRadius.cardSmall)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Each profile keeps its own", style = AppText.tag.copy(color = AppColors.onAccentSoft))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (label in listOf("Memory", "Chats", "Skills", "Model", "Keys", "Persona")) {
                        Pill(label, AppColors.text, AppColors.surface)
                    }
                }
                Text("The app also keeps each profile’s voice and local chat separately.", style = AppText.caption)
            }
            AppCard(modifier = Modifier.fillMaxWidth(), radius = AppRadius.cardSmall, padding = PaddingValues(horizontal = 12.dp)) {
                SwitchRow(
                    title = "Ask before switching",
                    caption = "Confirm when a voice turn is running",
                    value = confirmSwitch,
                    tag = "profiles-confirm-switch",
                    onChanged = onConfirmSwitch,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(enabled = onRefresh != null, onClick = { onRefresh?.invoke() }) { Text("Find profiles") }
                TextButton(enabled = !working, onClick = onAdd) { Text("Add profile") }
            }
            Text("Create new agents on the server with the Hermes dashboard or hermes profile create.", style = AppText.caption)
        }
    }
}

@Composable
internal fun ProfileDetailContent(
    server: ServerProfile,
    profile: HermesProfile,
    details: HermesProfile?,
    active: Boolean,
    status: String?,
    working: Boolean,
    canSwitch: Boolean,
    canChangeLocal: Boolean,
    voiceName: String,
    voiceChoices: List<Pair<String?, String>>,
    onVoiceChange: (String?) -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onTalk: () -> Unit,
) {
    var chooseVoice by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var showAllSkills by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().testTag("profile-detail").padding(horizontal = AppSpacing.screen),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ProfileToolbar(onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                ProfileAvatar(profile, large = true)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(profile.label, style = AppText.screenTitle, modifier = Modifier.semantics { heading() })
                    if (active) Pill("In use on ${server.name}", AppColors.onDeviceSoft, AppColors.deviceSoft)
                    else Text(server.name, style = AppText.caption)
                }
            }
            ProfileStatus(status)
            AppCard(Modifier.fillMaxWidth(), radius = AppRadius.cardSmall) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (details?.personaSummary != null) "Persona from SOUL.md" else "Persona", style = AppText.tag)
                    Text(details?.personaSummary ?: profile.description ?: "No description available.", style = AppText.bodyMuted)
                }
            }
            AppCard(Modifier.fillMaxWidth(), radius = AppRadius.cardSmall) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("On the server", style = AppText.tag)
                    ProfileFact("Model", profile.model ?: "Unavailable")
                    HorizontalDivider(color = AppColors.line)
                    val skills = details?.skills
                    ProfileFact("Skills", (profile.skillCount ?: skills?.size)?.toString() ?: "Unavailable")
                    if (!skills.isNullOrEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            val visible = if (showAllSkills) skills else skills.take(8)
                            visible.forEach { Pill(it, AppColors.text, AppColors.surface2) }
                        }
                        if (skills.size > 8) {
                            TextButton(onClick = { showAllSkills = !showAllSkills }) {
                                Text(if (showAllSkills) "Show fewer skills" else "+${skills.size - 8} more skills")
                            }
                        }
                    }
                    HorizontalDivider(color = AppColors.line)
                    ProfileFact("Gateway", profileUrl(server.baseUrl, profile.route))
                    TextButton(onClick = onEdit, enabled = !working) { Text("Edit connection") }
                }
            }
            AppCard(Modifier.fillMaxWidth(), radius = AppRadius.cardSmall) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("On this phone", style = AppText.tag.copy(color = AppColors.onDeviceSoft))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIconView(AppIcons.speaker(), color = AppColors.device, size = 20.dp)
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text("Voice for ${profile.label}", style = AppText.caption)
                            Text(voiceName, style = AppText.title)
                        }
                        TextButton(onClick = { chooseVoice = true }, enabled = canChangeLocal) { Text("Change") }
                    }
                    HorizontalDivider(color = AppColors.line)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIconView(AppIcons.chat(), color = AppColors.muted, size = 20.dp)
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text("Chat history on phone", style = AppText.caption)
                            Text("Kept separately", style = AppText.title)
                        }
                        TextButton(onClick = { confirmClear = true }, enabled = canChangeLocal) {
                            Text("Clear", color = if (canChangeLocal) AppColors.onDangerSoft else AppColors.muted)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("All profiles", Modifier.weight(1f), onPressed = onBack.takeUnless { working })
            PrimaryButton("Talk to ${profile.label}", Modifier.weight(1.3f), onPressed = onTalk.takeIf { canSwitch }, height = 48.dp)
        }
    }

    if (chooseVoice) {
        AlertDialog(
            onDismissRequest = { chooseVoice = false },
            containerColor = AppColors.surface,
            title = { Text("Voice for ${profile.label}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                    voiceChoices.forEach { (id, label) ->
                        val selected = profile.voiceModelId == id
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = AppSizes.minTouchTarget)
                                .selectable(selected, role = Role.RadioButton) {
                                    chooseVoice = false
                                    onVoiceChange(id)
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Text(label, style = AppText.body)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { chooseVoice = false }) { Text("Cancel") } },
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = AppColors.surface,
            title = { Text("Clear ${profile.label}’s chat?") },
            text = { Text("This removes chat history from this device. Hermes keeps its server-side sessions.") },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; onClear() }) {
                    Text("Clear chat", color = AppColors.onDangerSoft)
                }
            },
        )
    }
}

@Composable
internal fun MissingProfile(onBack: () -> Unit) {
    Column(Modifier.padding(AppSpacing.screen), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ProfileToolbar(onBack)
        Text("This profile is no longer available.", style = AppText.bodyMuted)
    }
}

@Composable
private fun ProfileToolbar(onBack: () -> Unit, onRefresh: (() -> Unit)? = null, showRefresh: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        CircleIconButton(AppIcons.chevronLeft(), "Back", onPressed = onBack, raised = true)
        if (showRefresh) CircleIconButton(AppIcons.refresh(), "Refresh profiles from server", onPressed = onRefresh, raised = true)
    }
}

@Composable
private fun ProfileAvatar(profile: HermesProfile, large: Boolean = false) {
    val colors = when (profile.id.hashCode().mod(3)) {
        0 -> AppColors.deviceSoft to AppColors.onDeviceSoft
        1 -> AppColors.accentSoft to AppColors.onAccentSoft
        else -> AppColors.warningSoft to AppColors.onWarningSoft
    }
    Box(Modifier.size(if (large) 52.dp else 36.dp).background(colors.first, CircleShape), contentAlignment = Alignment.Center) {
        AppIconView(if (profile.route.isEmpty()) AppIcons.spark() else AppIcons.terminal(), color = colors.second, size = if (large) 22.dp else 16.dp)
    }
}

@Composable
private fun ProfileFact(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(label, Modifier.weight(0.36f), style = AppText.caption)
        Text(value, Modifier.weight(0.64f), style = AppText.mono(13.sp))
    }
}

@Composable
private fun ProfileStatus(status: String?) {
    if (status != null) Text(status, style = AppText.caption, modifier = Modifier.testTag("profile-status")
        .semantics { liveRegion = LiveRegionMode.Polite })
}

private fun lastUsedLabel(epochMillis: Long): String {
    val age = (Clock.System.now().toEpochMilliseconds() - epochMillis).coerceAtLeast(0).milliseconds
    return when {
        age.inWholeMinutes < 1 -> "Just now"
        age.inWholeHours < 1 -> "${age.inWholeMinutes} min ago"
        age.inWholeDays < 1 -> "${age.inWholeHours} h ago"
        age.inWholeDays == 1L -> "1 day ago"
        else -> "${age.inWholeDays} days ago"
    }
}
