package dev.hermesvoice.ui.servers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import dev.hermesvoice.hermes.isValidProfileRoute
import dev.hermesvoice.servers.HermesProfile
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hermesvoice.connection.hostLabelOf
import io.ktor.http.URLBuilder
import dev.hermesvoice.servers.DiscoveredServer
import dev.hermesvoice.servers.ServerCapabilities
import dev.hermesvoice.servers.ServerHealth
import dev.hermesvoice.servers.ServerList
import dev.hermesvoice.servers.ServerProfile
import dev.hermesvoice.servers.ServerStatus
import dev.hermesvoice.servers.ServersController
import dev.hermesvoice.servers.ProfileRefreshResult
import dev.hermesvoice.ui.components.AppCard
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.CircleIconButton
import dev.hermesvoice.ui.components.Pill
import dev.hermesvoice.ui.components.PrimaryButton
import dev.hermesvoice.ui.components.cardShadow
import dev.hermesvoice.ui.settings.Group
import dev.hermesvoice.ui.settings.SwitchRow
import dev.hermesvoice.ui.theme.AppAlpha
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppIconStroke
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppSpacing
import dev.hermesvoice.ui.theme.AppText
import kotlinx.coroutines.launch

private val rowShape = RoundedCornerShape(AppRadius.cardSmall)
private val radioMark = 22.dp
private val radioMarkSelectedBorder = 7.dp
private val statusDot = 6.dp
private val rowMinHeight = 64.dp
private val dash = 5.dp
private val dashGap = 4.dp

/** What the Servers screen can ask for. */
class ServersActions(
    val onBack: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    /** Make this server the one in use. */
    val onSelect: (id: String) -> Unit = {},
    val onTest: (id: String) -> Unit = {},
    /** Open Connect filled in with this server. */
    val onEdit: (id: String) -> Unit = {},
    val onRename: (id: String, name: String) -> Unit = { _, _ -> },
    val onRemove: (id: String) -> Unit = {},
    /** Open Connect filled in with a server found on the network, or empty when null. */
    val onAdd: (found: DiscoveredServer?) -> Unit = {},
    val onAutoSwitch: (Boolean) -> Unit = {},
    val onSelectProfile: (String, String) -> Unit = { _, _ -> },
    val onEditProfile: (String, HermesProfile?) -> Unit = { _, _ -> },
    val onDiscoverProfiles: (String) -> Unit = {},
)

/**
 * The Servers screen wired to [controller]: every server is checked when it opens, and the
 * network is searched while it is shown.
 */
@Composable
fun ServersRoute(
    controller: ServersController,
    onBack: () -> Unit,
    onEdit: (id: String) -> Unit,
    onAdd: (found: DiscoveredServer?) -> Unit,
    modifier: Modifier = Modifier,
    onSwitchingChange: (Boolean) -> Unit = {},
) {
    val list by controller.list.collectAsStateWithLifecycle()
    val health by controller.health.collectAsStateWithLifecycle()
    val found by controller.found.collectAsStateWithLifecycle()
    val blocked by controller.switchBlocked.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<Pair<String, HermesProfile?>?>(null) }
    var dashboardServer by remember { mutableStateOf<String?>(null) }
    var findingProfiles by remember { mutableStateOf(false) }
    var selectionError by remember { mutableStateOf<String?>(null) }
    var selecting by remember { mutableStateOf(false) }

    LaunchedEffect(controller) {
        controller.checkAll()
        controller.list.value.servers.forEach { controller.refreshProfiles(it.id) }
    }
    DisposableEffect(controller) {
        controller.startDiscovery()
        onDispose { controller.stopDiscovery() }
    }

    fun select(work: suspend () -> Boolean, failureMessage: String) {
        if (selecting || blocked) return
        selecting = true
        onSwitchingChange(true)
        selectionError = null
        scope.launch {
            try {
                if (work()) onBack() else selectionError = failureMessage
            } finally {
                selecting = false
                onSwitchingChange(false)
            }
        }
    }

    ServersScreen(
        list = list,
        health = health,
        found = found,
        switchBlocked = blocked || selecting || findingProfiles,
        actions = ServersActions(
            onBack = { if (!selecting) onBack() },
            onRefresh = {
                if (!selecting) scope.launch {
                    controller.checkAll()
                    controller.list.value.servers.filter { it.dashboardUrl.isNotEmpty() }.forEach {
                        if (!controller.refreshProfiles(it.id)) selectionError = "Could not refresh profiles from the dashboard. Check the dashboard login."
                    }
                }
            },
            onSelect = { id ->
                select(
                    work = { controller.select(id) },
                    failureMessage = "Could not connect to this server. Check its address and API key, then try again.",
                )
            },
            onTest = { id -> if (!selecting) scope.launch { controller.check(id) } },
            onEdit = { id -> if (!selecting) onEdit(id) },
            onRename = { id, name -> if (!selecting) scope.launch { controller.rename(id, name) } },
            onRemove = { id -> if (!selecting) scope.launch { controller.remove(id) } },
            onAdd = { server -> if (!selecting) onAdd(server) },
            onAutoSwitch = { on -> if (!selecting) scope.launch { controller.setAutoSwitch(on) } },
            onSelectProfile = { id, route ->
                val profile = list.byId(id)?.profile(route)
                if (profile != null && route.isNotEmpty() && !profile.hasApiKey) {
                    editing = id to profile
                } else {
                    select(
                        work = { controller.selectProfile(id, route) },
                        failureMessage = "Could not connect to this profile. Check its route and API key, then try again.",
                    )
                }
            },
            onEditProfile = { id, profile -> if (!selecting) editing = id to profile },
            onDiscoverProfiles = { id ->
                if (!selecting && !findingProfiles) {
                    findingProfiles = true
                    selectionError = null
                    scope.launch {
                        try {
                            when (controller.findProfiles(id)) {
                                ProfileRefreshResult.refreshed -> Unit
                                ProfileRefreshResult.signInRequired -> dashboardServer = id
                                ProfileRefreshResult.unavailable -> selectionError = "Could not reach the dashboard. Check the address and try again."
                            }
                        } finally {
                            findingProfiles = false
                        }
                    }
                }
            },
        ),
        modifier = modifier,
        selectionError = selectionError,
        connecting = selecting,
        findingProfiles = findingProfiles,
    )
    editing?.let { (serverId, profile) ->
        ProfileEditorDialog(
            profile = profile,
            existingRoutes = list.byId(serverId)?.profiles.orEmpty().map { it.route }.toSet(),
            loadKey = { profile?.let { controller.storedProfileKey(serverId, it.route) } },
            onSave = { route, label, key -> controller.saveProfile(serverId, route, label, key) },
            onDismiss = { editing = null },
        )
    }
    dashboardServer?.let { id ->
        val server = list.byId(id)
        if (server != null) DashboardLoginDialog(server, { url, username, password ->
            controller.discoverProfiles(id, url, username, password)
        }, { dashboardServer = null })
    }
}

/**
 * Pick which Hermes this phone talks to. The saved servers form one radio group: the one in
 * use is an expanded card, the others are rows with a status and an options menu. Below them
 * come servers found on this Wi-Fi (only when there are some), the auto-switch setting, and a
 * button to add a server by address.
 *
 * While [switchBlocked] (a turn is running) the radios are disabled and a note says why.
 */
@Composable
fun ServersScreen(
    list: ServerList,
    health: Map<String, ServerHealth>,
    found: List<DiscoveredServer>,
    switchBlocked: Boolean,
    actions: ServersActions,
    modifier: Modifier = Modifier,
    selectionError: String? = null,
    connecting: Boolean = false,
    findingProfiles: Boolean = false,
) {
    var removing by remember { mutableStateOf<ServerProfile?>(null) }
    var renaming by remember { mutableStateOf<ServerProfile?>(null) }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = AppSpacing.screen, top = 16.dp, end = AppSpacing.screen),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(
                icon = AppIcons.chevronLeft(AppIconStroke.bold),
                semanticLabel = "Back",
                onPressed = if (connecting) null else actions.onBack,
                raised = true,
                modifier = Modifier.testTag("servers-back"),
            )
            Spacer(Modifier.weight(1f))
            CircleIconButton(
                icon = AppIcons.refresh(AppIconStroke.bold),
                semanticLabel = "Check all servers again",
                onPressed = actions.onRefresh,
                raised = true,
                modifier = Modifier.testTag("servers-refresh"),
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = AppSpacing.screen, top = 14.dp, end = AppSpacing.screen, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Servers", style = AppText.screenTitle, modifier = Modifier.semantics { heading() })
                Text("Pick which Hermes this phone talks to.", style = AppText.bodyMuted)
            }
            if (connecting) {
                Text(
                    "Connecting to profile\u2026",
                    style = AppText.caption,
                    modifier = Modifier.testTag("profile-connecting").semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            else if (findingProfiles) Text("Finding profiles…", style = AppText.caption)
            else if (switchBlocked) BlockedNote()
            selectionError?.let { Text(it, style = AppText.caption.copy(color = AppColors.danger), modifier = Modifier.testTag("profile-selection-error")) }
            if (list.servers.isEmpty()) {
                Text(
                    "No servers saved yet. Add one by its address.",
                    style = AppText.bodyMuted,
                    modifier = Modifier.testTag("servers-empty"),
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("servers-list")
                        .selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (server in list.servers) {
                        val h = health[server.id] ?: ServerHealth()
                        if (server.id == list.activeId) {
                            ActiveServerCard(server, h, switchBlocked, actions, onRemove = { removing = server })
                        } else {
                            ServerRow(
                                server = server,
                                health = h,
                                switchBlocked = switchBlocked,
                                actions = actions,
                                onRename = { renaming = server },
                                onRemove = { removing = server },
                            )
                        }
                        ProfileRows(server, list.activeId == server.id, list.activeRoute, switchBlocked, actions)
                    }
                }
            }
            if (found.isNotEmpty()) FoundSection(found, actions.onAdd)
            Group {
                SwitchRow(
                    title = "Switch automatically",
                    caption = "Use the next online server if this one drops",
                    value = list.autoSwitch,
                    tag = "servers-auto-switch",
                    onChanged = actions.onAutoSwitch,
                )
            }
        }
        Box(Modifier.padding(start = AppSpacing.screen, top = 12.dp, end = AppSpacing.screen, bottom = 24.dp)) {
            PrimaryButton(
                label = "Add a server by address",
                trailingIcon = AppIcons.plus(AppIconStroke.bold),
                onPressed = { actions.onAdd(null) },
                modifier = Modifier.testTag("servers-add"),
            )
        }
    }

    removing?.let { server ->
        val inUse = server.id == list.activeId
        AlertDialog(
            onDismissRequest = { removing = null },
            containerColor = AppColors.surface,
            title = { Text("Remove ${server.name}?", style = AppText.title) },
            text = {
                Text(
                    "The app forgets its address and API key." +
                        if (inUse) " The next server in the list will be used." else "",
                    style = AppText.bodyMuted,
                )
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
            confirmButton = {
                TextButton(
                    modifier = Modifier.testTag("confirm-remove"),
                    onClick = {
                        removing = null
                        actions.onRemove(server.id)
                    },
                ) { Text("Remove", color = AppColors.onDangerSoft) }
            },
        )
    }

    renaming?.let { server -> RenameDialog(server, onDone = { renaming = null }, onRename = actions.onRename) }
}

@Composable
private fun BlockedNote() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("servers-blocked")
            .background(AppColors.warningSoft, RoundedCornerShape(AppRadius.field))
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconView(AppIcons.info(AppIconStroke.bold), size = 18.dp, color = AppColors.onWarningSoft)
        Spacer(Modifier.width(10.dp))
        Text(
            "Hermes is busy with a turn. Stop or finish the turn before switching profiles.",
            style = AppText.caption.copy(color = AppColors.onWarningSoft),
        )
    }
}

// ------------------------------------------------------------------ active card

@Composable
private fun ActiveServerCard(
    server: ServerProfile,
    health: ServerHealth,
    switchBlocked: Boolean,
    actions: ServersActions,
    onRemove: () -> Unit,
) {
    AppCard(
        modifier = Modifier.fillMaxWidth().testTag("server-active"),
        padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        radius = AppRadius.cardSmall,
        borderColor = AppColors.accent,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Radio(
                    selected = true,
                    enabled = !switchBlocked,
                    dashed = false,
                    description = "${server.name}, in use",
                    tag = "server-radio-${server.id}",
                    onClick = {},
                    modifier = Modifier.padding(start = 0.dp),
                )
                Spacer(Modifier.width(6.dp))
                NameAndAddress(server, nameSize = 16, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Pill(
                    text = "In use",
                    color = AppColors.onDeviceSoft,
                    background = AppColors.deviceSoft,
                    modifier = Modifier.testTag("server-in-use"),
                )
            }
            val caps = health.capabilities ?: server.capabilities.takeIf { health.status == ServerStatus.unknown }
            if (health.status == ServerStatus.online || (health.status == ServerStatus.unknown && caps != null)) {
                Capabilities(caps ?: ServerCapabilities(), health.pingMs)
            } else {
                Status(health, server.name)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                CardButton(
                    label = "Test",
                    description = "Test ${server.name}",
                    busy = health.status == ServerStatus.checking,
                    tag = "server-test-${server.id}",
                    onClick = { actions.onTest(server.id) },
                )
                Spacer(Modifier.width(8.dp))
                CardButton(
                    label = "Edit",
                    description = "Edit ${server.name}",
                    tag = "server-edit-${server.id}",
                    onClick = { actions.onEdit(server.id) },
                )
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .heightIn(min = AppSizes.minTouchTarget)
                        .testTag("server-remove-${server.id}")
                        .semantics(mergeDescendants = true) { contentDescription = "Remove ${server.name}" }
                        .clickable(
                            role = Role.Button,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onRemove,
                        )
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Remove",
                        style = AppText.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppColors.onDangerSoft),
                    )
                }
            }
        }
    }
}

@Composable
private fun Capabilities(caps: ServerCapabilities, pingMs: Long?) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("server-capabilities")
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (caps.agentChat) Chip("Agent chat")
        if (caps.streaming) Chip("Streaming")
        Chip(if (caps.serverVoice) "Voice on server" else "Voice on phone")
        if (pingMs != null) Chip("$pingMs ms", mono = true)
    }
}

@Composable
private fun Chip(text: String, mono: Boolean = false) {
    Box(
        modifier = Modifier
            .background(AppColors.surface2, CircleShape)
            .padding(horizontal = AppSpacing.tagHorizontal, vertical = AppSpacing.tagVertical),
    ) {
        Text(
            text,
            maxLines = 1,
            style = if (mono) {
                AppText.mono(12.sp, color = AppColors.text).copy(fontWeight = FontWeight.Medium)
            } else {
                AppText.tag.copy(color = AppColors.text)
            },
        )
    }
}

@Composable
private fun CardButton(label: String, description: String, tag: String, onClick: () -> Unit, busy: Boolean = false) {
    Box(
        modifier = Modifier
            .height(AppSizes.cardButtonHeight)
            .testTag(tag)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .background(AppColors.surface, CircleShape)
            .border(AppSizes.borderWidth, AppColors.line, CircleShape)
            .clip(CircleShape)
            .clickable(
                enabled = !busy,
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) {
            Spinner()
        } else {
            Text(label, style = AppText.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
        }
    }
}

// ------------------------------------------------------------------ other rows

@Composable
private fun ServerRow(
    server: ServerProfile,
    health: ServerHealth,
    switchBlocked: Boolean,
    actions: ServersActions,
    onRename: () -> Unit,
    onRemove: () -> Unit,
) {
    val offline = health.status == ServerStatus.offline
    val needsKey = health.status == ServerStatus.needsKey
    // A server that needs a key cannot be used until one is entered: picking it opens Edit.
    val pick = { if (needsKey) actions.onEdit(server.id) else actions.onSelect(server.id) }
    var menu by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = rowMinHeight)
            .testTag("server-row-${server.id}")
            .then(
                if (offline) {
                    Modifier
                        .background(AppColors.surface.copy(alpha = AppAlpha.offlineRow), rowShape)
                        .dashedOutline(AppColors.lineDashed, AppRadius.cardSmall)
                } else {
                    Modifier.cardShadow(rowShape).background(AppColors.surface, rowShape)
                },
            )
            .padding(start = 6.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Radio(
            selected = false,
            enabled = !switchBlocked && !offline,
            dashed = offline,
            description = if (offline) "${server.name}, offline" else "Use ${server.name}",
            tag = "server-radio-${server.id}",
            onClick = pick,
        )
        Spacer(Modifier.width(6.dp))
        NameAndAddress(server, nameSize = 15, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Status(health, server.name)
        Box {
            CircleIconButton(
                icon = AppIcons.moreVertical(),
                semanticLabel = "Options for ${server.name}",
                onPressed = { menu = true },
                size = AppSizes.circleIconButton,
                iconColor = AppColors.muted,
                background = AppColors.transparent,
                modifier = Modifier.testTag("server-options-${server.id}"),
            )
            DropdownMenu(
                expanded = menu,
                onDismissRequest = { menu = false },
                containerColor = AppColors.surface,
            ) {
                MenuItem("Use", "menu-use", enabled = !switchBlocked && !offline) { menu = false; pick() }
                MenuItem("Edit", "menu-edit") { menu = false; actions.onEdit(server.id) }
                MenuItem("Test", "menu-test") { menu = false; actions.onTest(server.id) }
                MenuItem("Rename", "menu-rename") { menu = false; onRename() }
                MenuItem("Remove", "menu-remove", color = AppColors.onDangerSoft) { menu = false; onRemove() }
            }
        }
    }
}

@Composable
private fun MenuItem(
    label: String,
    tag: String,
    enabled: Boolean = true,
    color: Color = AppColors.text,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label, style = AppText.body.copy(fontWeight = FontWeight.Medium, color = color)) },
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = AppSizes.minTouchTarget).testTag(tag),
    )
}

@Composable
private fun NameAndAddress(server: ServerProfile, nameSize: Int, modifier: Modifier = Modifier) {
    Column(modifier = modifier.clearAndSetSemantics { contentDescription = "${server.name}, ${hostLabelOf(server.baseUrl)}" }) {
        Text(
            server.name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = AppText.body.copy(fontSize = nameSize.sp, fontWeight = FontWeight.SemiBold),
        )
        Spacer(Modifier.height(1.dp))
        Text(
            hostLabelOf(server.baseUrl),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = AppText.mono(12.sp, color = AppColors.muted),
        )
    }
}

/** A server's state in words, with a dot, lock or spinner in front. */
@Composable
private fun Status(health: ServerHealth, name: String) {
    val (text, color) = when (health.status) {
        ServerStatus.online ->
            (if (health.capabilities?.serverVoice == true) "Online · has voice" else "Online") to AppColors.onDeviceSoft
        ServerStatus.needsKey -> "Needs key" to AppColors.warning
        ServerStatus.checking -> "Checking" to AppColors.muted
        ServerStatus.offline -> "Offline" to AppColors.muted
        ServerStatus.unknown -> return
    }
    Row(
        modifier = Modifier
            .testTag("server-status")
            .semantics(mergeDescendants = true) { contentDescription = "$name: $text" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (health.status) {
            ServerStatus.online -> Box(Modifier.size(statusDot).background(AppColors.device, CircleShape))
            ServerStatus.needsKey -> AppIconView(AppIcons.lock(2.6f), size = AppSizes.pillIcon, color = AppColors.warning)
            ServerStatus.checking -> Spinner(size = AppSizes.pillIcon)
            else -> Box(Modifier.size(statusDot).border(1.5.dp, AppColors.muted, CircleShape))
        }
        Spacer(Modifier.width(AppSpacing.pillIconGap))
        Text(text, maxLines = 1, style = AppText.tag.copy(color = color))
    }
}

@Composable
private fun Spinner(size: Dp = AppSizes.spinner) {
    CircularProgressIndicator(
        modifier = Modifier.size(size),
        color = AppColors.accent,
        strokeWidth = AppSizes.spinnerStroke,
        trackColor = AppColors.transparent,
    )
}

/** A real radio button: 44 dp to tap, a 22 dp mark to see. */
@Composable
private fun Radio(
    selected: Boolean,
    enabled: Boolean,
    dashed: Boolean,
    description: String,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(AppSizes.circleIconButton)
            .testTag(tag)
            .semantics { contentDescription = description }
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val mark = Modifier.size(radioMark).alpha(if (enabled || dashed) 1f else AppAlpha.disabled)
        when {
            selected -> Box(mark.background(AppColors.surface, CircleShape).border(radioMarkSelectedBorder, AppColors.accent, CircleShape))
            dashed -> Box(mark.dashedOutline(AppColors.lineDashed, radioMark / 2, width = 2.dp))
            else -> Box(mark.border(2.dp, AppColors.muted, CircleShape))
        }
    }
}

private fun Modifier.dashedOutline(color: Color, radius: Dp, width: Dp = AppSizes.borderWidth): Modifier = drawBehind {
    val stroke = Stroke(
        width = width.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash.toPx(), dashGap.toPx())),
    )
    val inset = stroke.width / 2
    drawRoundRect(
        color = color,
        topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
        size = androidx.compose.ui.geometry.Size(size.width - stroke.width, size.height - stroke.width),
        cornerRadius = CornerRadius(radius.toPx()),
        style = stroke,
    )
}

// ------------------------------------------------------------------ found on wi-fi

@Composable
private fun FoundSection(found: List<DiscoveredServer>, onAdd: (DiscoveredServer?) -> Unit) {
    Column(
        modifier = Modifier.testTag("servers-found"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.padding(top = 4.dp).semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIconView(AppIcons.wifi(AppIconStroke.bold), size = 14.dp, color = AppColors.muted)
            Spacer(Modifier.width(8.dp))
            Text("Found on this Wi‑Fi", style = AppText.sectionLabel)
        }
        for (server in found) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .background(AppColors.accentSoft, rowShape)
                    .padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        server.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = AppText.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        hostLabelOf(server.baseUrl),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = AppText.mono(12.sp, color = AppColors.muted),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Row(
                    modifier = Modifier
                        .height(AppSizes.cardButtonHeight)
                        .testTag("found-add-${server.name}")
                        .semantics(mergeDescendants = true) { contentDescription = "Add ${server.name}" }
                        .background(AppColors.accent, CircleShape)
                        .clip(CircleShape)
                        .clickable(
                            role = Role.Button,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onAdd(server) },
                        )
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIconView(AppIcons.plus(2.6f), size = 14.dp, color = AppColors.onPrimary)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Add",
                        style = AppText.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppColors.onPrimary),
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ rename

@Composable
private fun RenameDialog(server: ServerProfile, onDone: () -> Unit, onRename: (String, String) -> Unit) {
    var name by rememberSaveable(server.id) { mutableStateOf(server.name) }
    val fieldShape = RoundedCornerShape(AppRadius.field)
    AlertDialog(
        onDismissRequest = onDone,
        containerColor = AppColors.surface,
        title = { Text("Rename server", style = AppText.title) },
        text = {
            BasicTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                textStyle = AppText.body,
                cursorBrush = SolidColor(AppColors.accent),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("rename-field")
                    .semantics { contentDescription = "Server name" }
                    .background(AppColors.background, fieldShape)
                    .border(AppSizes.borderWidth, AppColors.line, fieldShape),
                decorationBox = { inner ->
                    Box(Modifier.fillMaxSize().padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                        inner()
                    }
                },
            )
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("confirm-rename"),
                onClick = {
                    onRename(server.id, name)
                    onDone()
                },
            ) { Text("Save") }
        },
    )
}


@Composable
private fun ProfileRows(
    server: ServerProfile,
    activeServer: Boolean,
    activeRoute: String,
    blocked: Boolean,
    actions: ServersActions,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        server.profiles.forEach { profile ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val selected = activeServer && profile.route == activeRoute
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("profile-${server.id}-${profile.route}")
                        .selectable(selected = selected, enabled = !blocked, role = Role.RadioButton) {
                            actions.onSelectProfile(server.id, profile.route)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(profile.label, style = AppText.bodyMuted, modifier = Modifier.weight(1f))
                    if (selected) Text("Selected", style = AppText.caption)
                }
                TextButton(
                    enabled = !blocked,
                    modifier = Modifier.semantics {
                        contentDescription = "Edit ${profile.label} on ${server.name}"
                    },
                    onClick = { actions.onEditProfile(server.id, profile) },
                ) { Text("Edit") }
            }
        }
        TextButton(
            enabled = !blocked,
            onClick = { actions.onEditProfile(server.id, null) },
            modifier = Modifier.testTag("add-profile-${server.id}"),
        ) { Text("Add profile") }
        TextButton(enabled = !blocked, onClick = { actions.onDiscoverProfiles(server.id) }) { Text("Find profiles") }
    }
}

@Composable
internal fun DashboardLoginDialog(server: ServerProfile, discover: suspend (String, String, String) -> Boolean, onDismiss: () -> Unit) {
    var url by remember(server.id) { mutableStateOf(server.dashboardUrl.ifBlank { URLBuilder(server.baseUrl).apply { port = 9119 }.buildString().trimEnd('/') }) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Find Hermes profiles") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Dashboard address", style = AppText.caption)
                ProfileField(url, { url = it }, "dashboard-url", "Dashboard address")
                Text("Username", style = AppText.caption)
                ProfileField(username, { username = it }, "dashboard-user", "Username")
                Text("Password", style = AppText.caption)
                ProfileField(password, { password = it }, "dashboard-password", "Password", secret = true)
                if (error) Text("Could not sign in or read profiles. Check the dashboard address and login.", color = AppColors.danger)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && url.isNotBlank() && username.isNotBlank() && password.isNotEmpty(), onClick = {
                busy = true
                scope.launch {
                    try { if (discover(url, username, password)) onDismiss() else error = true }
                    finally { busy = false }
                }
            }) { Text(if (busy) "Finding…" else "Sign in and find") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ProfileEditorDialog(
    profile: HermesProfile?,
    existingRoutes: Set<String>,
    loadKey: suspend () -> String?,
    onSave: suspend (String, String, String) -> Boolean,
    onDismiss: () -> Unit,
) {
    var route by remember(profile) { mutableStateOf(profile?.route.orEmpty()) }
    var label by remember(profile) { mutableStateOf(profile?.label.orEmpty()) }
    var key by remember(profile) { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(profile) { key = loadKey().orEmpty() }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppColors.surface,
        title = { Text(if (profile == null) "Add profile" else "Edit profile", style = AppText.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Profile name", style = AppText.caption)
                ProfileField(label, { label = it }, "profile-label", "Profile name")
                Text("Route name", style = AppText.caption)
                if (profile == null) {
                    ProfileField(route, { route = it }, "profile-route", "Profile route name")
                    Text(
                        "Start with a lowercase letter or number; use lowercase letters, numbers, hyphens or underscores. The name default is reserved.",
                        style = AppText.caption,
                    )
                } else {
                    Text(profile.route.ifEmpty { "Default (root)" }, style = AppText.bodyMuted)
                }
                Text("API key", style = AppText.caption)
                ProfileField(key, { key = it }, "profile-key", "Profile API key", secret = true)
                error?.let {
                    Text(
                        it,
                        style = AppText.caption.copy(color = AppColors.danger),
                        modifier = Modifier.testTag("profile-editor-error"),
                    )
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = {
            TextButton(
                enabled = !saving,
                modifier = Modifier.testTag("profile-save"),
                onClick = {
                    val canonicalRoute = route.trim()
                    when {
                        (profile == null && canonicalRoute.isEmpty()) ||
                            (canonicalRoute.isNotEmpty() && !isValidProfileRoute(canonicalRoute)) ||
                            label.isBlank() -> error = "Enter a name and a valid route."
                        profile == null && canonicalRoute in existingRoutes ->
                            error = "That route is already saved. Edit the existing profile instead."
                        else -> {
                            saving = true
                            scope.launch {
                                val ok = onSave(canonicalRoute, label.trim(), key.trim())
                                saving = false
                                if (ok) onDismiss() else error = "Could not connect. Check the route and API key."
                            }
                        }
                    }
                },
            ) { Text(if (saving) "Checking..." else "Save profile") }
        },
    )
}

@Composable
private fun ProfileField(
    value: String,
    onValueChange: (String) -> Unit,
    tag: String,
    description: String,
    secret: Boolean = false,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .semantics { contentDescription = description }
            .border(1.dp, AppColors.muted, rowShape)
            .padding(10.dp),
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
    )
}
