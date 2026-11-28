package dev.hermesvoice.ui.servers

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hermesvoice.app.AppGraph
import dev.hermesvoice.models.ModelKind
import dev.hermesvoice.models.ModelRuntime
import dev.hermesvoice.servers.HermesProfile
import dev.hermesvoice.servers.ProfileRefreshResult
import dev.hermesvoice.ui.theme.AppColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private data class ProfileEditor(val profile: HermesProfile?, val selectAfterSave: Boolean = false)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfilesRoute(
    graph: AppGraph,
    serverId: String,
    onBack: () -> Unit,
    onDetails: (String) -> Unit = {},
    onManage: () -> Unit = {},
    onServers: () -> Unit = {},
    onTalk: () -> Unit = {},
    onWorking: (Boolean) -> Unit = {},
    switcher: Boolean = false,
    detailRoute: String? = null,
) {
    val controller = graph.servers
    val list by controller.list.collectAsStateWithLifecycle()
    val blocked by controller.switchBlocked.collectAsStateWithLifecycle()
    val voice by graph.voice.state.collectAsStateWithLifecycle()
    val settings by graph.settings.state.collectAsStateWithLifecycle()
    val server = list.byId(serverId)
    val settingsDefault = settings.ttsModelId
    val activeRoute = list.activeRoute.takeIf { list.activeId == serverId }
    val scope = rememberCoroutineScope()
    var selecting by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<ProfileEditor?>(null) }
    var dashboardPrompt by remember(serverId) { mutableStateOf<ProfileRefreshResult?>(null) }
    var confirmSwitch by remember { mutableStateOf<HermesProfile?>(null) }
    val profile = detailRoute?.let { server?.profile(it) }

    LaunchedEffect(serverId, detailRoute) {
        if (detailRoute == null) {
            refreshing = true
            try {
                controller.refreshProfiles(serverId)
            } finally {
                refreshing = false
            }
        }
    }

    fun runAction(
        failure: String,
        onSuccess: () -> Unit = {},
        work: suspend () -> Boolean,
    ) {
        if (selecting) return
        selecting = true
        error = null
        onWorking(true)
        scope.launch {
            val succeeded = try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            } finally {
                selecting = false
                onWorking(false)
            }
            if (succeeded) onSuccess() else error = failure
        }
    }

    fun select(target: HermesProfile, endVoice: Boolean = false) {
        if (selecting) return
        val done = when {
            switcher -> onBack
            detailRoute != null -> onTalk
            else -> ({})
        }
        if (target.route == activeRoute) {
            done()
            return
        }
        if (target.route.isNotEmpty() && !target.hasApiKey) {
            editor = ProfileEditor(target, selectAfterSave = true)
            return
        }
        val voiceActive = graph.voice.state.value.active
        if (voiceActive && list.confirmVoiceProfileSwitch && !endVoice) {
            confirmSwitch = target
            return
        }
        if (blocked && !voiceActive && !endVoice) {
            error = "Finish or stop the current chat turn before switching profiles."
            return
        }
        runAction("Could not switch to ${target.label}. Check the route and API key.", done) {
            controller.selectProfile(serverId, target.route, endVoice = voiceActive || endVoice)
        }
    }

    fun refresh() {
        if (refreshing || selecting) return
        refreshing = true
        error = null
        scope.launch {
            try {
                when (val result = controller.findProfiles(serverId)) {
                    ProfileRefreshResult.refreshed -> Unit
                    ProfileRefreshResult.signInRequired,
                    ProfileRefreshResult.dashboardAddressRequired -> dashboardPrompt = result
                    ProfileRefreshResult.unavailable -> error = "Could not reach the dashboard. Check the address and try again."
                }
            } finally {
                refreshing = false
            }
        }
    }

    if (server == null || (detailRoute != null && profile == null)) {
        MissingProfile(onBack)
        return
    }

    val status = when {
        selecting -> "Working…"
        error != null -> error
        refreshing -> "Finding profiles…"
        blocked && !voice.active -> "Finish or stop the current chat turn before switching profiles."
        else -> null
    }

    if (switcher) {
        val sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { it != SheetValue.Hidden || !selecting },
        )
        ModalBottomSheet(
            onDismissRequest = { if (!selecting) onBack() },
            sheetState = sheetState,
            containerColor = AppColors.surface,
            scrimColor = AppColors.primary.copy(alpha = 0.32f),
        ) {
            ProfilePickerContent(
                server, activeRoute, !selecting && (!blocked || voice.active), status,
                { select(it) }, onServers, onManage, working = selecting,
            )
        }
    } else {
        val statuses by graph.models.statuses.collectAsStateWithLifecycle()
        val voices = remember(graph, statuses) {
            graph.models.catalog.filter {
                graph.platform.runsModels && it.kind == ModelKind.tts && graph.models.installedPath(it.id) != null &&
                    (it.runtime != ModelRuntime.litertLfm3Voice || graph.voice.lfm3VoiceReady())
            }.associate { it.id to it.name }
        }
        val voiceName: (HermesProfile) -> String = { voices[it.resolvedVoiceModelId(settingsDefault)] ?: "Phone voice" }
        if (profile == null) {
            ProfileListContent(
                server = server,
                activeRoute = activeRoute,
                confirmSwitch = list.confirmVoiceProfileSwitch,
                working = selecting,
                canSwitch = !selecting && (!blocked || voice.active),
                status = status,
                voiceName = voiceName,
                onBack = { if (!selecting) onBack() },
                onRefresh = if (selecting || refreshing) null else ::refresh,
                onSelect = { select(it) },
                onDetails = onDetails,
                onAdd = { editor = ProfileEditor(null) },
                onConfirmSwitch = { scope.launch { controller.setConfirmVoiceProfileSwitch(it) } },
            )
        } else {
            val details by produceState<HermesProfile?>(null, server.id, profile.route, server.dashboardUrl) {
                value = controller.profileDetails(server.id, profile.route)
            }
            ProfileDetailContent(
                server = server,
                profile = profile,
                details = details,
                active = activeRoute == profile.route,
                status = status,
                working = selecting,
                canSwitch = !selecting && (!blocked || voice.active || activeRoute == profile.route),
                canChangeLocal = !selecting && !blocked,
                voiceName = voiceName(profile),
                voiceChoices = listOf(null to "Use app default", "" to "Phone voice") + voices.toList(),
                onVoiceChange = { model ->
                    runAction("Could not change the voice while a turn is running.") {
                        controller.setProfileVoice(server.id, profile.route, model)
                    }
                },
                onClear = {
                    runAction("Could not clear this profile’s history.") {
                        controller.clearProfileHistory(server.id, profile.route)
                    }
                },
                onBack = { if (!selecting) onBack() },
                onEdit = { editor = ProfileEditor(profile) },
                onTalk = { select(profile) },
            )
        }
    }
    editor?.let { editing ->
        ProfileEditorDialog(
            profile = editing.profile,
            existingRoutes = server.profiles.map { it.route }.toSet(),
            loadKey = { editing.profile?.let { controller.storedProfileKey(server.id, it.route) } },
            onSave = { route, name, key -> controller.saveProfile(server.id, route, name, key) },
            onDismiss = { editor = null },
            onSaved = {
                editor = null
                if (editing.selectAfterSave) {
                    controller.list.value.byId(server.id)?.profile(editing.profile?.route.orEmpty())?.let { select(it) }
                }
            },
        )
    }
    dashboardPrompt?.let { prompt ->
        DashboardLoginDialog(
            server = server,
            discover = { url, username, password -> controller.discoverProfiles(server.id, url, username, password) },
            onDismiss = { dashboardPrompt = null },
            useSavedLogin = if (prompt == ProfileRefreshResult.dashboardAddressRequired) {
                { url -> controller.discoverWithSavedLogin(server.id, url) }
            } else null,
        )
    }
    confirmSwitch?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmSwitch = null },
            containerColor = AppColors.surface,
            title = { Text("Switch to ${target.label}?") },
            text = { Text("This ends the current voice turn. You can return to its chat later.") },
            dismissButton = { TextButton(onClick = { confirmSwitch = null }) { Text("Keep talking") } },
            confirmButton = {
                TextButton(onClick = { confirmSwitch = null; select(target, endVoice = true) }) { Text("End and switch") }
            },
        )
    }
}
