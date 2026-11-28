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
import dev.hermesvoice.servers.DashboardProfileDiscovery
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.plugins.HttpTimeout
import dev.hermesvoice.settings.PrefsSettingsStore
import dev.hermesvoice.settings.ServerMode
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.voice.VoiceEngines
import dev.hermesvoice.voice.VoiceSessionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
    /** The first-run flow: whether it is done and where it resumes. */
    val onboarding: OnboardingController,
    /** Downloads that keep going in the background (WorkManager on Android). */
    val downloads: ModelDownloadScheduler,
    /** Older history whose server could not be established; it is never sent to Hermes. */
    val legacyConversation: ConversationState?,
) {
    /**
     * True when the app should open on Voice rather than Connect once onboarding is done: a
     * server is saved, phone-only mode is on, or onboarding was finished. Read each time the
     * screen is built: the graph outlives the screen, and any of these may have changed since
     * the graph was made.
     */
    val startConnected: Boolean
        get() = servers.list.value.active != null ||
            !settings.state.value.serverUrl.isNullOrEmpty() ||
            settings.state.value.phoneOnly ||
            onboarding.state.value.completed
}

/** Builds the [AppGraph] on first use and hands the same one to every later caller. */
class AppGraphLoader(private val platform: PlatformServices) {
    private val mutex = Mutex()
    private var graph: AppGraph? = null

    /**
     * The graph, building it on the first call. A build that has started always finishes, even
     * when the caller goes away (the screen is closed while loading): a half-built graph has
     * controllers already running, and building again would make a second set of them.
     */
    suspend fun get(): AppGraph = mutex.withLock {
        graph ?: withContext(NonCancellable) { build().also { graph = it } }
    }

    private suspend fun build(): AppGraph {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        platform.prepare()
        val settingsStore = PrefsSettingsStore(platform.settings)
        val initialSettings = settingsStore.load()
        val serverStore = PrefsServerStore(platform.settings)
        val hadSavedServers = serverStore.load() != null
        val serverRepository = ServerRepository(serverStore, platform.serverKeyStore)
        serverRepository.load(initialSettings.serverUrl) { platform.apiKeyStore.read() }
        val initialServer = serverRepository.state.value.active
        fun storeFor(id: String, baseUrl: String, route: String) =
            platform.conversationStore(PrefsConversationStore.scopedKey(id, baseUrl, route))
        val conversationStore = initialServer?.let { storeFor(it.id, it.baseUrl, it.lastProfileRoute) }
            ?: platform.conversationStore("conversation_unbound_v2")
        // Only a single identifiable legacy server can own the old unscoped thread.
        // The legacy record is retained even after import and never sent to other profiles.
        if (!platform.settings.getBoolean("conversation_v2_legacy_decided", false)) {
            val identifiable = !hadSavedServers && initialServer != null && initialServer.lastProfileRoute.isEmpty() &&
                serverRepository.state.value.servers.size == 1 && initialSettings.serverUrl == initialServer.baseUrl
            if (identifiable) {
                if (conversationStore.load() == null) {
                    platform.conversationStore.load()?.let { conversationStore.save(it) }
                }
                platform.settings.putBoolean("conversation_v2_legacy_imported", true)
            }
            platform.settings.putBoolean("conversation_v2_legacy_decided", true)
        }
        val initialConversation = conversationStore.load() ?: ConversationState()
        val legacyConversation = if (!platform.settings.getBoolean("conversation_v2_legacy_imported", false)) {
            platform.conversationStore.load()
        } else null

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
        fun activeProfileVoice() = serverRepository.state.value.let { list ->
            list.active?.profile(list.activeRoute)?.voiceModelId
        }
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
            canStartTurn = { !conversation.switching },
            profileVoice = ::activeProfileVoice,
            profileVoiceChanges = serverRepository.state.map { activeProfileVoice() }.distinctUntilChanged(),
        )

        val servers = ServersController(
            repository = serverRepository,
            connection = connection,
            probe = probe,
            discovery = platform.serverDiscovery,
            busy = combine(voice.state, conversation.state) { v, c -> v.active || c.busy },
            turnFailures = conversation.failures,
            scope = scope,
            beginSwitch = { !voice.isBusy && conversation.beginSwitch() },
            endSwitch = conversation::endSwitch,
            initiallyBound = initialServer?.let { it.id to it.lastProfileRoute },
            stopVoice = voice::end,
            clearHistory = { server, route, isBound ->
                if (isBound) {
                    conversation.clearProfileHistory(null)
                    voice.onProfileSwitch()
                } else {
                    conversation.clearProfileHistory(storeFor(server.id, server.baseUrl, route))
                }
            },
            dashboard = DashboardProfileDiscovery {
                platform.httpClient {
                    followRedirects = false
                    install(HttpCookies)
                    install(HttpTimeout) { requestTimeoutMillis = 15_000 }
                }
            },
            prepareSwitch = { server, route ->
                val store = storeFor(server.id, server.baseUrl, route)
                val loaded = conversation.loadForSwitch(store)
                val activate: () -> Boolean = {
                    if (voice.isBusy || conversation.state.value.busy) false else {
                        voice.onProfileSwitch()
                        conversation.activate(store, loaded)
                        true
                    }
                }
                activate
            },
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
            onboarding = onboarding,
            downloads = platform.downloadScheduler(models, scope),
            legacyConversation = legacyConversation,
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
