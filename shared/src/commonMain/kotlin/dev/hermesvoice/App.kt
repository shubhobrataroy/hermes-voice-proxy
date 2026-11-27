package dev.hermesvoice

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hermesvoice.app.AppGraph
import dev.hermesvoice.app.AppGraphLoader
import dev.hermesvoice.nav.AppNav
import dev.hermesvoice.nav.LocalAppNavigator
import dev.hermesvoice.nav.VoicePickerNavigator
import dev.hermesvoice.ui.models.VoicePickerScreen
import dev.hermesvoice.voice.effectiveVoiceName
import dev.hermesvoice.resources.Res
import dev.hermesvoice.ui.chat.ChatScreen
import dev.hermesvoice.ui.connect.ConnectScreen
import dev.hermesvoice.ui.finder.FinderDeps
import dev.hermesvoice.ui.finder.FinderRoute
import dev.hermesvoice.ui.finder.FinderSession
import dev.hermesvoice.ui.models.ModelsScreen
import dev.hermesvoice.ui.settings.SettingsScreen
import dev.hermesvoice.ui.theme.AppTheme
import dev.hermesvoice.ui.theme.appBackdrop
import dev.hermesvoice.ui.voice.VoiceScreen
import dev.hermesvoice.ui.voice.VoiceScreenActions
import dev.hermesvoice.voice.VoicePhase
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
        )
    }
    AppNav(
        startConnected = graph.startConnected,
        connect = { onConnected, onChooseModels ->
            ConnectScreen(graph.connection, onConnected, onChooseModels = onChooseModels)
        },
        voice = { VoiceTab(graph) },
        chat = { ChatTab(graph) },
        models = { ModelsTab(graph) },
        settings = { onChangeServer, onOpenModels -> SettingsTab(graph, onChangeServer, onOpenModels) },
        finder = { key, navigator -> FinderRoute(key, navigator, finderSession, finderDeps) },
        voicePicker = { navigator -> VoicePickerTab(graph, navigator) },
    )
}

@Composable
private fun VoiceTab(graph: AppGraph) {
    val session by graph.voice.state.collectAsStateWithLifecycle()
    val route by graph.voice.activeRoute.collectAsStateWithLifecycle()
    val connection by graph.connection.state.collectAsStateWithLifecycle()
    val navigator = LocalAppNavigator.current
    val actions = remember(graph, navigator) {
        VoiceScreenActions(
            onTalk = { graph.scope.launch { graph.voice.talkPressed() } },
            onToggleMute = { graph.scope.launch { graph.voice.toggleMute() } },
            onEnd = { graph.scope.launch { graph.voice.end() } },
            onOpenConnection = navigator.openConnect,
            onOpenTranscript = navigator.openChat,
        )
    }
    VoiceScreen(session, route, connection, actions)
}

@Composable
private fun ChatTab(graph: AppGraph) {
    val session by graph.voice.state.collectAsStateWithLifecycle()
    val navigator = LocalAppNavigator.current
    ChatScreen(
        conversation = graph.conversation,
        onPlayAgain = { text -> graph.scope.launch { graph.voice.speakOnce(text) } },
        speaking = session.phase == VoicePhase.speaking,
        onStopSpeaking = { graph.scope.launch { graph.voice.end() } },
        onOpenVoice = navigator.openVoice,
    )
}

@Composable
private fun ModelsTab(graph: AppGraph) {
    val navigator = LocalAppNavigator.current
    ModelsScreen(
        onFindModel = navigator.openFinder,
        onOpenVoicePicker = navigator.openVoicePicker,
        manager = graph.models,
        settings = graph.settings,
        freeSpace = graph.platform::freeSpaceBytes,
        recogniserTest = { spec, dir ->
            graph.engines.recogniserTest(spec, dir, Res.readBytes("files/sample_en.wav"))
        },
    )
}

@Composable
private fun VoicePickerTab(graph: AppGraph, navigator: VoicePickerNavigator) {
    val session by graph.voice.state.collectAsStateWithLifecycle()
    val caps by graph.connection.activeCapabilities.collectAsStateWithLifecycle()
    val connection by graph.connection.state.collectAsStateWithLifecycle()
    VoicePickerScreen(
        manager = graph.models,
        settings = graph.settings,
        preview = graph.voice.preview,
        capabilities = caps,
        serverHost = connection.hostLabel,
        onBack = navigator.back,
        onGet = navigator.openModels,
        onChangeRoute = navigator.openSettings,
        previewBlocked = session.active,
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
    val current by graph.settings.state.collectAsStateWithLifecycle()
    val navigator = LocalAppNavigator.current
    SettingsScreen(
        voiceName = effectiveVoiceName(graph.models.catalog, statuses, current.ttsModelId),
        onOpenVoice = navigator.openVoicePicker,
        settings = graph.settings,
        connection = graph.connection,
        companionSpec = companionSpec,
        onChangeServer = onChangeServer,
        modelName = { id -> graph.models.spec(id)?.name },
        onOpenModels = onOpenModels,
        phoneTools = graph.platform.phoneTools,
    )
}
