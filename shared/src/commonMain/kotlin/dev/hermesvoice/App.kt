package dev.hermesvoice

import dev.hermesvoice.ui.voice.ServerVoiceInfo
import dev.hermesvoice.ui.voice.VoicePickerScreen
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hermesvoice.app.AppGraph
import dev.hermesvoice.app.AppGraphLoader
import dev.hermesvoice.nav.AppNav
import dev.hermesvoice.nav.LocalAppNavigator
import dev.hermesvoice.nav.ServerEditKey
import dev.hermesvoice.resources.Res
import dev.hermesvoice.ui.chat.ChatScreen
import dev.hermesvoice.ui.connect.ConnectScreen
import dev.hermesvoice.ui.connect.ServerEditorScreen
import dev.hermesvoice.ui.servers.ProfilesRoute
import dev.hermesvoice.ui.servers.ServersRoute
import dev.hermesvoice.hermes.normalizeServerUrl
import dev.hermesvoice.onboarding.OnboardingStep
import dev.hermesvoice.ui.onboarding.OnboardingDeps
import dev.hermesvoice.ui.onboarding.OnboardingRoute
import dev.hermesvoice.ui.onboarding.OnboardingSession
import dev.hermesvoice.ui.finder.FinderDeps
import dev.hermesvoice.ui.finder.FinderRoute
import dev.hermesvoice.ui.finder.FinderSession
import dev.hermesvoice.ui.models.ModelsScreen
import dev.hermesvoice.ui.settings.SettingsScreen
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppRadius
import dev.hermesvoice.ui.theme.AppSpacing
import dev.hermesvoice.ui.theme.AppText
import dev.hermesvoice.ui.theme.AppTheme
import dev.hermesvoice.ui.theme.appBackdrop
import dev.hermesvoice.ui.voice.VoiceScreen
import dev.hermesvoice.ui.voice.VoiceScreenActions
import dev.hermesvoice.voice.VoicePhase
import dev.hermesvoice.voice.effectiveVoiceName
import kotlinx.coroutines.launch

/** The whole app. Each platform's entry point calls this with its process-wide loader. */
@Composable
fun App(loader: AppGraphLoader) {
    AppTheme {
        // Loading settings, history and the model folder takes a moment; until then only the
        // page wash shows, so there is no flash of the wrong first screen.
        val graph by produceState<AppGraph?>(null, loader) { value = loader.get() }
        Box(Modifier.fillMaxSize().appBackdrop()) {
            graph?.let { AppContent(it) }
        }
    }
}

@Composable
private fun AppContent(graph: AppGraph) {
    // Kept above the journey's steps, so going back and forth keeps the answers.
    val finderSession = remember(graph) { FinderSession() }
    val onboardingSession = remember(graph) { OnboardingSession() }
    val onboardingDeps = remember(graph) {
        OnboardingDeps(
            controller = graph.onboarding,
            settings = graph.settings,
            connection = graph.connection,
            servers = graph.servers,
            tester = graph.serverTester,
            models = graph.models,
            downloads = graph.downloads,
            permissions = graph.platform.permissions,
            appLocale = graph.platform.appLocale,
            device = graph.platform.deviceProfile,
            freeSpace = graph.platform::freeSpaceBytes,
            runsModels = graph.platform.runsModels,
            wifiName = graph.platform::wifiNetworkName,
            canAnswerOnDevice = { graph.engines.companionSpec() != null },
            startTextTurn = { text -> graph.scope.launch { graph.voice.startTextTurn(text) } },
            launch = { work -> graph.scope.launch { work() } },
            seedFinder = { languages -> finderSession.answers = finderSession.answers.withLanguages(languages) },
        )
    }
    val finderDeps = remember(graph) {
        FinderDeps(
            manager = graph.models,
            settings = graph.settings,
            device = graph.platform.deviceProfile,
            freeSpace = graph.platform::freeSpaceBytes,
            runsModels = graph.platform.runsModels,
            recogniserTest = { spec, dir ->
                graph.engines.recogniserTest(spec, dir, Res.readBytes("files/sample_en.wav"))
            },
            launch = { work -> graph.scope.launch { work() } },
            // In the background (WorkManager on Android); from onboarding, its Wi-Fi switch applies.
            download = { ids, fromOnboarding ->
                graph.downloads.enqueue(ids, wifiOnly = fromOnboarding && onboardingSession.wifiOnly)
            },
        )
    }
    val onboarding = graph.onboarding.state.value
    var switchingProfile by remember { mutableStateOf(false) }
    AppNav(
        canLeaveServers = { !switchingProfile },
        startConnected = graph.startConnected,
        startOnboarding = if (onboarding.completed) null else onboarding.furthest,
        onboarding = { key -> OnboardingRoute(key, onboardingDeps, onboardingSession) },
        connect = { onConnected, onChooseModels ->
            ConnectScreen(graph.connection, onConnected, onChooseModels = onChooseModels, connect = graph.servers::connect)
        },
        voice = { VoiceTab(graph) },
        chat = { ChatTab(graph) },
        models = { ModelsTab(graph) },
        settings = { onChangeServer, onOpenModels -> SettingsTab(graph, onChangeServer, onOpenModels) },
        finder = { key, navigator -> FinderRoute(key, navigator, finderSession, finderDeps) },
        servers = { navigator ->
            ServersRoute(
                controller = graph.servers,
                onBack = navigator.back,
                onSwitchingChange = { switchingProfile = it },
                onEdit = { id -> navigator.edit(ServerEditKey(serverId = id)) },
                onAdd = { found -> navigator.edit(ServerEditKey(url = found?.baseUrl, name = found?.name)) },
                onOpenProfiles = navigator.openProfiles,
            )
        },
        serverEditor = { key, done -> ServerEditor(graph, key, done) },
        profiles = { key, back, detail ->
            ProfilesRoute(graph, key.serverId, back, onDetails = detail, onWorking = { switchingProfile = it })
        },
        profileDetail = { key, back ->
            val navigator = LocalAppNavigator.current
            ProfilesRoute(
                graph, key.serverId, back,
                detailRoute = key.route,
                onTalk = navigator.openVoice,
                onWorking = { switchingProfile = it },
            )
        },
        voicePicker = { back, openSettings -> VoicePickerRoute(graph, back, openSettings) },
    )
    ServerNotice(graph)
    // Phone-only mode has no server to keep reaching.
    val phoneOnly by graph.settings.state.collectAsStateWithLifecycle()
    if (!phoneOnly.phoneOnly) ServerRecovery(graph)
    VoiceVisibility(graph)
}

/** Tells the voice session when the app leaves the screen, so it stops listening. */
@Composable
private fun VoiceVisibility(graph: AppGraph) {
    LifecycleStartEffect(graph) {
        graph.voice.screenShown()
        onStopOrDispose { graph.scope.launch { graph.voice.screenHidden() } }
    }
}

/** Reconnects to a server that went away and came back, while the app is in the foreground. */
@Composable
private fun ServerRecovery(graph: AppGraph) {
    LifecycleResumeEffect(graph) {
        val retries = graph.scope.launch { graph.servers.keepReconnecting() }
        onPauseOrDispose { retries.cancel() }
    }
}

@Composable
private fun ServerEditor(graph: AppGraph, key: ServerEditKey, done: () -> Unit) {
    val saved = key.serverId?.let { graph.servers.list.value.byId(it) }
    val navigator = LocalAppNavigator.current
    ServerEditorScreen(
        tester = graph.serverTester,
        title = if (saved != null) "Edit server" else "Add a server",
        initialName = saved?.name ?: key.name.orEmpty(),
        initialUrl = saved?.baseUrl ?: key.url.orEmpty(),
        loadKey = { saved?.let { graph.servers.storedKey(it.id) } },
        onSave = { name, url, apiKey ->
            val error = graph.servers.save(saved?.id, name, url, apiKey)
            // From onboarding the new server is also the one in use.
            if (error == null && key.onboarding) {
                normalizeServerUrl(url)?.let { graph.servers.list.value.byUrl(it) }?.let { graph.servers.select(it.id) }
            }
            error
        },
        onSaved = if (key.onboarding) ({ navigator.onboardingStep(OnboardingStep.voice) }) else done,
        onBack = done,
    )
}

/** The short message after switching servers automatically, over whatever screen is shown. */
@Composable
private fun ServerNotice(graph: AppGraph) {
    val notice by graph.servers.notice.collectAsStateWithLifecycle()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = AppSpacing.screen, vertical = 72.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        notice?.let { text ->
            Text(
                text = text,
                style = AppText.caption.copy(color = AppColors.onPrimary),
                modifier = Modifier
                    .testTag("server-notice")
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .background(AppColors.primary, RoundedCornerShape(AppRadius.field))
                    .clickable(onClickLabel = "Dismiss") { graph.servers.dismissNotice() }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun VoiceTab(graph: AppGraph) {
    val session by graph.voice.state.collectAsStateWithLifecycle()
    val route by graph.voice.activeRoute.collectAsStateWithLifecycle()
    val connection by graph.connection.state.collectAsStateWithLifecycle()
    val servers by graph.servers.list.collectAsStateWithLifecycle()
    val navigator = LocalAppNavigator.current
    var showProfiles by remember { mutableStateOf(false) }
    val actions = remember(graph, navigator) {
        VoiceScreenActions(
            onTalk = { graph.scope.launch { graph.voice.talkPressed() } },
            onToggleMute = { graph.scope.launch { graph.voice.toggleMute() } },
            onEnd = { graph.scope.launch { graph.voice.end() } },
            onOpenConnection = navigator.openServers,
            onOpenTranscript = navigator.openChat,
            onOpenProfiles = { showProfiles = true },
        )
    }
    VoiceScreen(
        session, route, connection, actions,
        profileLabel = servers.selectionLabel(),
        profileName = servers.active?.profile(servers.activeRoute)?.label,
        serverName = servers.active?.name,
    )
    if (showProfiles) TabProfiles(graph, onDismiss = { showProfiles = false })
}

@Composable
private fun ChatTab(graph: AppGraph) {
    val session by graph.voice.state.collectAsStateWithLifecycle()
    val servers by graph.servers.list.collectAsStateWithLifecycle()
    val navigator = LocalAppNavigator.current
    var showProfiles by remember { mutableStateOf(false) }
    val endpoint by graph.connection.activeEndpoint.collectAsStateWithLifecycle()
    ChatScreen(
        conversation = graph.conversation,
        onPlayAgain = { message -> graph.scope.launch { graph.voice.speakOnce(message.text, message.id) } },
        replayingMessageId = session.replayingMessageId,
        onStopSpeaking = { graph.scope.launch { graph.voice.end() } },
        onOpenVoice = navigator.openVoice,
        profileLabel = servers.selectionLabel() ?: "Choose profile",
        onOpenProfiles = { if (servers.active == null) navigator.openServers() else showProfiles = true },
        legacyConversation = graph.legacyConversation,
        profileServerId = servers.activeId,
        profileRoute = servers.activeRoute,
        profileName = servers.active?.profile(servers.activeRoute)?.label,
        choicesAvailable = session.phase == VoicePhase.idle,
        activeEndpoint = endpoint?.baseUrl,
        onChoice = { messageId, componentId ->
            if (graph.voice.state.value.phase == VoicePhase.idle) {
                graph.conversation.selectReplyChoice(messageId, componentId)
            }
        },
    )
    if (showProfiles) TabProfiles(graph, onDismiss = { showProfiles = false })
}

@Composable
private fun TabProfiles(graph: AppGraph, onDismiss: () -> Unit) {
    val serverId = remember { graph.servers.list.value.activeId } ?: return
    val navigator = LocalAppNavigator.current
    ProfilesRoute(
        graph,
        serverId,
        onBack = onDismiss,
        onManage = { onDismiss(); navigator.openProfiles(serverId) },
        onServers = { onDismiss(); navigator.openServers() },
        switcher = true,
    )
}

@Composable
private fun VoicePickerRoute(graph: AppGraph, back: () -> Unit, openSettings: () -> Unit) {
    val session by graph.voice.state.collectAsStateWithLifecycle()
    val connection by graph.connection.state.collectAsStateWithLifecycle()
    val endpoint by graph.connection.activeEndpoint.collectAsStateWithLifecycle()
    val capabilities by graph.connection.activeCapabilities.collectAsStateWithLifecycle()
    val navigator = LocalAppNavigator.current
    VoicePickerScreen(
        manager = graph.models,
        settings = graph.settings,
        server = ServerVoiceInfo(
            // The saved address shows even when the server never answered.
            host = connection.hostLabel.takeIf { endpoint != null && it.isNotEmpty() },
            hasVoice = capabilities?.hasNativeVoice == true,
        ),
        onBack = back,
        onOpenModels = {
            back()
            navigator.openModels()
        },
        onChangeRoute = openSettings,
        preview = graph.voice.preview,
        previewBlocked = session.active,
    )
}

@Composable
private fun ModelsTab(graph: AppGraph) {
    val navigator = LocalAppNavigator.current
    ModelsScreen(
        onFindModel = navigator.openFinder,
        onOpenVoice = navigator.openVoicePicker,
        manager = graph.models,
        settings = graph.settings,
        freeSpace = graph.platform::freeSpaceBytes,
        recogniserTest = { spec, dir ->
            graph.engines.recogniserTest(spec, dir, Res.readBytes("files/sample_en.wav"))
        },
        speakPreview = graph.voice::speakOnce,
        lfm3FirstSoundMs = graph.voice::lfm3FirstSoundMs,
        lfm3VoiceReady = graph.voice::lfm3VoiceReady,
        lfm3SpeedRtf = graph.voice::lfm3SpeedRtf,
        lfm3Benchmark = graph.voice::lfm3Benchmark,
    )
}

@Composable
private fun SettingsTab(graph: AppGraph, onChangeServer: () -> Unit, onOpenModels: () -> Unit) {
    // Which model can rewrite replies depends on what is installed, so follow the statuses.
    val statuses by graph.models.statuses.collectAsStateWithLifecycle()
    val companionSpec = remember(statuses) { graph.engines.companionSpec() }
    val servers by graph.servers.list.collectAsStateWithLifecycle()
    val current by graph.settings.state.collectAsStateWithLifecycle()
    val navigator = LocalAppNavigator.current
    SettingsScreen(
        settings = graph.settings,
        connection = graph.connection,
        companionSpec = companionSpec,
        onChangeServer = onChangeServer,
        modelName = { id -> graph.models.spec(id)?.name },
        onOpenModels = onOpenModels,
        onOpenVoice = navigator.openVoicePicker,
        phoneTools = graph.platform.phoneTools,
        activeServerName = servers.active?.name,
        voiceName = effectiveVoiceName(graph.models.catalog, statuses, current.ttsModelId),
        onReplayOnboarding = {
            graph.onboarding.replay()
            navigator.replayOnboarding()
        },
    )
}

private fun dev.hermesvoice.servers.ServerList.selectionLabel(): String? {
    val server = active ?: return null
    val profile = server.profiles.firstOrNull { it.route == activeRoute } ?: return server.name
    return "${server.name} · ${profile.label}"
}
