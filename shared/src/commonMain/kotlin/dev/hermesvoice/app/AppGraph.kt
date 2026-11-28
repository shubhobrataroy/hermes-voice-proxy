package dev.hermesvoice.app

import dev.hermesvoice.chat.ConversationController
import dev.hermesvoice.chat.OnDeviceHermesApi
import dev.hermesvoice.chat.ConversationState
import dev.hermesvoice.chat.PrefsConversationStore
import dev.hermesvoice.connection.ConnectionController
import dev.hermesvoice.connection.ServerProbe
import dev.hermesvoice.connection.ServerTester
import dev.hermesvoice.hermes.HermesApi
import dev.hermesvoice.hermes.HermesApiFactory
import dev.hermesvoice.hermes.HermesEndpoint
import dev.hermesvoice.hermes.hermesApiFactory
import dev.hermesvoice.models.FileModelManager
import dev.hermesvoice.models.ModelDownloadScheduler
import dev.hermesvoice.models.ModelManager
import dev.hermesvoice.onboarding.OnboardingController
import dev.hermesvoice.onboarding.OnboardingStore
import dev.hermesvoice.platform.PlatformServices
import dev.hermesvoice.servers.PrefsServerStore
import dev.hermesvoice.servers.ServerRepository
import dev.hermesvoice.servers.ServersController
import dev.hermesvoice.settings.PrefsSettingsStore
import dev.hermesvoice.settings.ServerMode
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.voice.VoiceEngines
import dev.hermesvoice.voice.VoiceSessionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Everything that lives as long as the app: stores, controllers, the model manager and the
 * voice session. Built once per process by [AppGraphLoader]; screens read it and never build
 * these themselves.
 *
 * All controllers run on [scope], which is confined to the main thread: their bookkeeping
 * assumes callbacks never interleave.
 */
class AppGraph internal constructor(
    val platform: PlatformServices,
    val scope: CoroutineScope,
    val settings: SettingsController,
    val connection: ConnectionController,
    val conversation: ConversationController,
    val models: ModelManager,
    val engines: VoiceEngines,
    val voice: VoiceSessionController,
    /** Saved servers, their health and switching between them. */
    val servers: ServersController,
    /** Tests an address for the Connect form opened from Servers, without connecting. */
    val serverTester: ServerTester,
    /**
     * True when the app should open on Voice rather than Connect once onboarding is done: a
     * server was saved by an earlier run, or phone-only mode is on.
     */
    val startConnected: Boolean,
    /** The first-run flow: whether it is done and where it resumes. */
    val onboarding: OnboardingController,
    /** Downloads that keep going in the background (WorkManager on Android). */
    val downloads: ModelDownloadScheduler,
)

/** Builds the [AppGraph] on first use and hands the same one to every later caller. */
class AppGraphLoader(private val platform: PlatformServices) {
    private val mutex = Mutex()
    private var graph: AppGraph? = null

    suspend fun get(): AppGraph = mutex.withLock {
        graph ?: build().also { graph = it }
    }

    private suspend fun build(): AppGraph {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        platform.prepare()
        val settingsStore = PrefsSettingsStore(platform.settings)
        val conversationStore = platform.conversationStore
        val initialSettings = settingsStore.load()
        val initialConversation = conversationStore.load() ?: ConversationState()

        val settings = SettingsController(initialSettings, settingsStore)
        val apiFactory = hermesApiFactory(platform::httpClient)
        val probe = ServerProbe(apiFactory)
        val connection = ConnectionController(settings, platform.apiKeyStore, probe)
        // Lazily set below: the on-device answerer needs the engines, built after the
        // conversation.
        lateinit var engines: VoiceEngines
        val onDevice = OnDeviceHermesApi(model = { engines.companionModel(rewriteReplies = true) })
        val activeApi = ActiveApi(connection, apiFactory, onDevice) { settings.state.value.phoneOnly }

        // The voice controller is built below; the conversation asks it what
        // the app does with each turn so Hermes can be told (GatewayContext).
        lateinit var voice: VoiceSessionController
        val conversation = ConversationController(
            initial = initialConversation,
            api = activeApi::current,
            store = conversationStore,
            scope = scope,
            gatewayContext = { origin -> voice.gatewayContext(origin) },
        )

        val models = FileModelManager(
            root = platform.modelsRoot,
            fileSystem = platform.fileSystem,
            http = platform.httpClient(),
            extractor = platform.archiveExtractor,
            freeSpace = platform::freeSpaceBytes,
            scope = scope,
        )
        models.init()

        engines = VoiceEngines(platform, models, scope)
        voice = VoiceSessionController(
            settings = settings,
            connection = connection,
            api = activeApi::current,
            conversation = conversation,
            engines = engines,
            manager = models,
            setKeepAwake = platform::setKeepAwake,
            requestMicPermission = platform::requestMicPermission,
            scope = scope,
            log = { println("HermesVoice: $it") },
            platformName = platform.platformName,
        )

        val serverRepository = ServerRepository(PrefsServerStore(platform.settings), platform.serverKeyStore)
        // The first run after the update moves the one saved server into the list.
        serverRepository.load(initialSettings.serverUrl) { platform.apiKeyStore.read() }
        val servers = ServersController(
            repository = serverRepository,
            connection = connection,
            probe = probe,
            discovery = platform.serverDiscovery,
            busy = combine(voice.state, conversation.state) { v, c -> v.active || c.busy },
            turnFailures = conversation.failures,
            scope = scope,
        )
        servers.start()

        // Reconnect to the server in use in the background; the UI shows "Connecting…" until
        // this settles. Phone-only mode has no server to reach.
        val hasServer = serverRepository.state.value.active != null || !initialSettings.serverUrl.isNullOrEmpty()
        if (hasServer && !initialSettings.phoneOnly) scope.launch { servers.restore() }

        // Connecting to a server (Connect, Servers, onboarding) ends phone-only mode.
        scope.launch {
            connection.activeEndpoint.filterNotNull().collect {
                if (settings.state.value.phoneOnly) settings.update { s -> s.copy(serverMode = ServerMode.server) }
            }
        }

        // Someone who set up a server before onboarding existed skips it.
        val onboarding = OnboardingController.open(OnboardingStore(platform.settings), hasServer)

        return AppGraph(
            platform = platform,
            scope = scope,
            settings = settings,
            connection = connection,
            conversation = conversation,
            models = models,
            engines = engines,
            voice = voice,
            servers = servers,
            serverTester = ServerTester(probe),
            // Once onboarding is done the app opens on Voice; Connect is for a set-up without it.
            startConnected = hasServer || initialSettings.phoneOnly || onboarding.state.value.completed,
            onboarding = onboarding,
            downloads = platform.downloadScheduler(models, scope),
        )
    }
}

/**
 * The API client for the endpoint the app is connected to. It is rebuilt (and the old one
 * closed) when the endpoint changes. While not connected it is [onDevice] in phone-only mode,
 * and null otherwise.
 */
private class ActiveApi(
    private val connection: ConnectionController,
    private val factory: HermesApiFactory,
    private val onDevice: HermesApi,
    private val phoneOnly: () -> Boolean,
) {
    private var endpoint: HermesEndpoint? = null
    private var api: HermesApi? = null

    fun current(): HermesApi? {
        val now = connection.activeEndpoint.value
        if (now == null && phoneOnly()) return onDevice
        if (now != endpoint) {
            api?.close()
            api = now?.let(factory)
            endpoint = now
        }
        return api
    }
}
