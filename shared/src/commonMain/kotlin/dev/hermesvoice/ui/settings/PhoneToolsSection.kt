package dev.hermesvoice.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hermesvoice.phonetools.PhoneTools
import dev.hermesvoice.phonetools.PhoneToolsStatus
import dev.hermesvoice.phonetools.ScheduledEntry
import dev.hermesvoice.ui.components.PrimaryButton
import dev.hermesvoice.ui.components.SecondaryButton
import dev.hermesvoice.ui.components.SectionLabel
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppText
import kotlinx.coroutines.launch

private enum class PhoneToolsSheet { Connect, Scheduled }

/**
 * "Hermes on this phone": the switch that lets Hermes set alarms and reminders here, how to
 * connect Hermes, and what is waiting.
 */
@Composable
internal fun PhoneToolsSection(tools: PhoneTools) {
    val status by tools.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var sheet by rememberSaveable { mutableStateOf<PhoneToolsSheet?>(null) }

    // The Wi-Fi address and the notification permission can change while the app is away.
    LifecycleResumeEffect(tools) {
        tools.refresh()
        onPauseOrDispose {}
    }

    Spacer(Modifier.height(18.dp))
    SectionLabel("Hermes on this phone")
    Spacer(Modifier.height(8.dp))
    Group {
        SwitchRow(
            title = "Alarms and reminders",
            caption = caption(status),
            value = status.enabled,
            tag = "switch-phone-tools",
            onChanged = { on -> scope.launch { tools.setEnabled(on) } },
        )
        if (status.enabled) {
            GroupDivider()
            NavRow(
                title = "Connect Hermes",
                value = status.hostPort ?: "No Wi-Fi address",
                mono = status.hostPort != null,
                tag = "row-connect-hermes",
                onTap = { sheet = PhoneToolsSheet.Connect },
            )
            GroupDivider()
            NavRow(
                title = "Scheduled",
                value = if (status.items.isEmpty()) "Nothing yet" else "${status.items.size} waiting",
                tag = "row-scheduled",
                onTap = { sheet = PhoneToolsSheet.Scheduled },
            )
        }
    }

    when (sheet) {
        PhoneToolsSheet.Connect -> Sheet("connect-sheet", onDismiss = { sheet = null }) {
            ConnectContent(status, tools)
        }
        PhoneToolsSheet.Scheduled -> Sheet("scheduled-sheet", onDismiss = { sheet = null }) {
            ScheduledContent(status.items, tools::cancel)
        }
        null -> {}
    }
}

private fun caption(status: PhoneToolsStatus): String = when {
    !status.enabled -> "Let Hermes set them on this phone"
    !status.running -> status.error ?: "Starting…"
    !status.notificationsAllowed -> "Notifications are off, so nothing can be shown"
    else -> "Hermes can set them while this is on"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(tag: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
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
                .testTag(tag)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 16.dp),
        ) {
            content()
        }
    }
}

/** What to put in Hermes's config, with the key dotted out on screen. */
@Composable
private fun ConnectContent(status: PhoneToolsStatus, tools: PhoneTools) {
    var copied by remember { mutableStateOf(false) }
    val boxShape = RoundedCornerShape(AppRadius.field)

    SectionLabel("Connect Hermes")
    Spacer(Modifier.height(10.dp))
    Text(
        "Add this to ~/.hermes/config.yaml on the machine that runs Hermes, then restart Hermes. " +
            "The phone and Hermes must be on the same network.",
        style = AppText.bodyMuted.copy(fontSize = 13.sp, lineHeight = 18.sp),
    )
    Spacer(Modifier.height(12.dp))
    Box(
        Modifier
            .fillMaxWidth()
            .background(AppColors.background, boxShape)
            .border(AppSizes.borderWidth, AppColors.line, boxShape)
            .padding(12.dp),
    ) {
        Text(
            status.hermesConfig(revealKey = false),
            style = AppText.mono(12.sp).copy(lineHeight = 18.sp),
            modifier = Modifier.testTag("hermes-config"),
        )
    }
    Spacer(Modifier.height(10.dp))
    Text(
        if (status.hostPort == null) {
            "This phone has no Wi-Fi address right now. Connect to Wi-Fi to see the address to use."
        } else {
            "Copying includes the access key. Anyone who has it can set alarms on this phone, " +
                "so keep it to yourself."
        },
        style = AppText.caption,
    )
    Spacer(Modifier.height(14.dp))
    PrimaryButton(
        label = if (copied) "Copied" else "Copy setup",
        height = 48.dp,
        modifier = Modifier.testTag("copy-setup"),
        onPressed = {
            tools.copySetup()
            copied = true
        },
    )
    Spacer(Modifier.height(10.dp))
    SecondaryButton(
        label = "New access key",
        modifier = Modifier.testTag("new-key"),
        onPressed = {
            tools.newKey()
            copied = false
        },
    )
    Spacer(Modifier.height(8.dp))
    Text("A new key stops the old one working. Copy the setup again afterwards.", style = AppText.caption)
}

/** The alarms and reminders waiting on the phone, each with a Cancel button. */
@Composable
private fun ScheduledContent(items: List<ScheduledEntry>, onCancel: (String) -> Unit) {
    SectionLabel("Scheduled")
    Spacer(Modifier.height(10.dp))
    if (items.isEmpty()) {
        Text(
            "Nothing yet. Ask Hermes to set an alarm or to remind you of something.",
            style = AppText.bodyMuted.copy(fontSize = 13.sp, lineHeight = 18.sp),
        )
        Spacer(Modifier.height(12.dp))
    }
    for (item in items) {
        val title = itemTitle(item)
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = AppText.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium))
                Spacer(Modifier.height(2.dp))
                Text(itemWhen(item), style = AppText.caption)
            }
            Spacer(Modifier.width(12.dp))
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 64.dp, minHeight = 44.dp)
                    .testTag("cancel-${item.id}")
                    .clearAndSetSemantics { contentDescription = "Cancel $title" }
                    .clickable(
                        role = Role.Button,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onCancel(item.id) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Cancel",
                    style = AppText.body.copy(color = AppColors.onDangerSoft, fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}

private fun itemTitle(item: ScheduledEntry): String = when {
    item.text.isNotEmpty() -> item.text
    item.isAlarm -> "Alarm"
    else -> "Reminder"
}

private val weekdays = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

/** "Alarm · Sun 22 Nov, 07:30 · every Mon, Tue". */
internal fun itemWhen(item: ScheduledEntry): String {
    val kind = if (item.isAlarm) "Alarm" else "Reminder"
    if (item.repeatDays.isEmpty()) return "$kind · ${item.whenText}"
    val days = if (item.repeatDays.size == 7) "day" else item.repeatDays.joinToString { weekdays[it - 1] }
    return "$kind · ${item.whenText} · every $days"
}
