package dev.hermesvoice.ui.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hermesvoice.connection.ConnectionController
import dev.hermesvoice.connection.ConnectionStatus
import dev.hermesvoice.connection.ServerTester
import dev.hermesvoice.hermes.normalizeServerUrl
import dev.hermesvoice.models.ModelDownloadScheduler
import dev.hermesvoice.models.ModelManager
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.finder.DeviceProfile
import dev.hermesvoice.nav.LocalAppNavigator
import dev.hermesvoice.nav.OnboardingKey
import dev.hermesvoice.onboarding.OnboardingController
import dev.hermesvoice.onboarding.OnboardingStep
import dev.hermesvoice.onboarding.planVoiceSetup
import dev.hermesvoice.onboarding.visiblePermissionCards
import dev.hermesvoice.platform.AppLocale
import dev.hermesvoice.platform.AppPermissions
import dev.hermesvoice.platform.PermissionKind
import dev.hermesvoice.resources.Res
import dev.hermesvoice.resources.onboarding_needs_model
import dev.hermesvoice.resources.onboarding_needs_setup
import dev.hermesvoice.resources.onboarding_suggestion_offline
import dev.hermesvoice.resources.onboarding_suggestion_server
import dev.hermesvoice.resources.onboarding_suggestion_what
import dev.hermesvoice.servers.DiscoveredServer
import dev.hermesvoice.servers.ServersController
import dev.hermesvoice.settings.ServerMode
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.settings.VoiceRoutePreference
import dev.hermesvoice.ui.models.formatBytes
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** The Bangla suggestion on Ready, from the design ("What's the weather like today?"). */
const val BANGLA_SUGGESTION = "আজকের আবহাওয়া কেমন?"

/** How long the server step searches before it says nothing was found. */
const val DISCOVERY_TIMEOUT_MS = 12_000L

/** A free-space figure at or above 1 PiB is a sentinel for "unknown" (as in the finder). */
private const val UNKNOWN_FREE_SPACE = 1L shl 50

/**
 * What onboarding chose so far that is not saved anywhere else. It lives above the steps, so
 * going back and forth keeps it.
 */
class OnboardingSession {
    var languages by mutableStateOf(listOf("en"))
    var showMoreLanguages by mutableStateOf(false)
    var wifiOnly by mutableStateOf(true)
    var notificationsDeclined by mutableStateOf(false)

    /** Models queued on the voice step, in order, for the Ready card. */
    var queued by mutableStateOf<List<String>>(emptyList())
}

/** What the onboarding steps need from the app. */
class OnboardingDeps(
    val controller: OnboardingController,
    val settings: SettingsController,
    val connection: ConnectionController,
    val servers: ServersController,
    val tester: ServerTester,
    val models: ModelManager,
    val downloads: ModelDownloadScheduler,
    val permissions: AppPermissions,
    val appLocale: AppLocale,
    val device: DeviceProfile,
    val freeSpace: () -> Long?,
    val runsModels: Boolean,
    val wifiName: () -> String?,
    /** True when an installed on-device model can answer without a server. */
    val canAnswerOnDevice: () -> Boolean,
    /** Opens Voice's turn with [text] (the suggestion chips). */
    val startTextTurn: (String) -> Unit,
    /** Runs work that must outlive the screen. */
    val launch: (suspend () -> Unit) -> Unit,
    /**
     * Called with the languages picked on the voice step when "Help me choose instead" opens
     * the model finder, so it starts from them rather than from English alone.
     */
    val seedFinder: (languages: List<String>) -> Unit = {},
)

/** Draws onboarding step [key] and carries out what it asks. */
@Composable
fun OnboardingRoute(key: OnboardingKey, deps: OnboardingDeps, session: OnboardingSession) {
    val nav = LocalAppNavigator.current
    val step = key.step
    // Remembered as reached, so a killed app comes back here.
    LaunchedEffect(step) { deps.controller.goTo(step) }

    fun go(to: OnboardingStep) = nav.onboardingStep(to)
    fun next() = step.nextOrNull?.let(::go) ?: Unit
    fun back() = step.previousOrNull?.let(::go) ?: Unit
    fun skip() {
        deps.controller.skip()
        go(OnboardingStep.ready)
    }

    when (step) {
        OnboardingStep.welcome -> {
            val language by deps.appLocale.current.collectAsStateWithLifecycle()
            WelcomeStep(
                appLanguage = language,
                onToggleLanguage = { deps.appLocale.set(if (language?.startsWith("bn") == true) "en" else "bn") },
                onGetStarted = ::next,
                onHaveAddress = { nav.onboardingConnect(OnboardingStep.voice) },
            )
        }
        OnboardingStep.how -> HowStep(onBack = ::back, onSkip = ::skip, onContinue = ::next)
        OnboardingStep.permissions -> PermissionsRoute(deps, session, ::back, ::skip, ::next)
        OnboardingStep.server -> ServerRoute(deps, ::back, ::skip, ::next)
        OnboardingStep.voice -> VoiceRoute(deps, session, ::back, ::skip, ::next)
        OnboardingStep.ready -> ReadyRoute(deps, session, ::back)
    }
}

@Composable
private fun PermissionsRoute(
    deps: OnboardingDeps,
    session: OnboardingSession,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onNext: () -> Unit,
) {
    val statuses by deps.permissions.statuses.collectAsStateWithLifecycle()
    // Back from the system settings: show what is really allowed now.
    LifecycleResumeEffect(deps.permissions) {
        deps.permissions.refresh()
        onPauseOrDispose { }
    }
    PermissionsStep(
        cards = visiblePermissionCards(statuses),
        statuses = statuses,
        notificationsDeclined = session.notificationsDeclined,
        onRequest = { kind ->
            if (kind == PermissionKind.notifications) session.notificationsDeclined = false
            deps.launch { deps.permissions.request(kind) }
        },
        onOpenSettings = deps.permissions::openAppSettings,
        onDeclineNotifications = { session.notificationsDeclined = true },
        onBack = onBack,
        onSkip = onSkip,
        onContinue = onNext,
    )
}

@Composable
private fun ServerRoute(deps: OnboardingDeps, onBack: () -> Unit, onSkip: () -> Unit, onNext: () -> Unit) {
    val nav = LocalAppNavigator.current
    val found by deps.servers.found.collectAsStateWithLifecycle()
    var attempt by remember { mutableStateOf(0) }
    var searching by remember { mutableStateOf(true) }
    val rows = remember { mutableStateMapOf<String, ServerRowState>() }
    val wifi = remember(attempt) { deps.wifiName() }

    DisposableEffect(deps.servers, attempt) {
        deps.servers.startDiscovery()
        onDispose { deps.servers.stopDiscovery() }
    }
    LaunchedEffect(attempt, found.isEmpty()) {
        searching = true
        if (found.isEmpty()) {
            delay(DISCOVERY_TIMEOUT_MS)
            searching = false
        }
    }

    fun connect(server: DiscoveredServer) {
        if (rows[server.baseUrl]?.busy == true) return
        rows[server.baseUrl] = ServerRowState(busy = true)
        deps.launch {
            deps.tester.test(server.baseUrl, "")
            val result = deps.tester.state.value
            when {
                result.status == ConnectionStatus.connected -> {
                    val error = connectSaved(deps, server.name, server.baseUrl, "")
                    rows[server.baseUrl] = ServerRowState(error = error)
                    if (error == null) onNext()
                }
                result.authorized == false -> {
                    // Needs an API key: the add-a-server form, prefilled.
                    rows[server.baseUrl] = ServerRowState()
                    nav.onboardingServerEditor(server.baseUrl, server.name)
                }
                else -> rows[server.baseUrl] = ServerRowState(error = result.error ?: "Could not reach this server.")
            }
        }
    }

    ServerStep(
        wifiName = wifi,
        found = found,
        searching = searching,
        rows = rows,
        onConnect = ::connect,
        onSearchAgain = { attempt++ },
        onEnterAddress = { nav.onboardingConnect(OnboardingStep.voice) },
        onPhoneOnly = {
            deps.launch {
                deps.settings.update { it.copy(serverMode = ServerMode.phoneOnly, voiceRoute = VoiceRoutePreference.onDevice) }
            }
            onNext()
        },
        onBack = onBack,
        onSkip = onSkip,
    )
}

/**
 * Saves a server found on the network, makes it the one in use, and connects (the same path as
 * Servers → Add). Returns an error to show, or null when connected.
 */
suspend fun connectSaved(deps: OnboardingDeps, name: String, url: String, apiKey: String): String? {
    deps.servers.save(null, name, url, apiKey)?.let { return it }
    val base = normalizeServerUrl(url) ?: return null
    val id = deps.servers.list.value.byUrl(base)?.id ?: return null
    if (deps.servers.list.value.activeId != id || deps.connection.activeEndpoint.value?.baseUrl != base) {
        if (!deps.servers.select(id)) return "Could not switch to this server."
    }
    return null
}

@Composable
private fun VoiceRoute(
    deps: OnboardingDeps,
    session: OnboardingSession,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onNext: () -> Unit,
) {
    val nav = LocalAppNavigator.current
    val statuses by deps.models.statuses.collectAsStateWithLifecycle()
    val settings by deps.settings.state.collectAsStateWithLifecycle()
    val phoneOnly = settings.phoneOnly
    val free = deps.freeSpace()?.takeIf { it < UNKNOWN_FREE_SPACE }
    val plan = remember(session.languages, statuses, phoneOnly, free) {
        planVoiceSetup(
            languages = session.languages,
            device = deps.device,
            catalog = deps.models.catalog,
            statuses = statuses,
            freeBytes = free,
            runsModels = deps.runsModels,
            phoneOnly = phoneOnly,
            formatBytes = ::formatBytes,
        )
    }

    fun apply() {
        val languages = plan.answers.languages
        deps.launch {
            deps.settings.update {
                it.copy(
                    sttModelId = plan.recogniser?.id,
                    ttsModelId = plan.ttsModelId,
                    // One language: listen for it. Several: leave it to detection.
                    spokenLanguage = languages.singleOrNull()?.takeIf { code -> code != "en" } ?: it.spokenLanguage,
                    voiceRoute = if (it.phoneOnly) VoiceRoutePreference.onDevice else it.voiceRoute,
                )
            }
        }
        val ids = plan.toDownload.map { it.id }
        if (ids.isNotEmpty()) deps.downloads.enqueue(ids, session.wifiOnly)
        session.queued = ids
        onNext()
    }

    VoiceStep(
        languages = session.languages,
        showMore = session.showMoreLanguages,
        plan = plan,
        phoneOnly = phoneOnly,
        wifiOnly = session.wifiOnly,
        formatBytes = ::formatBytes,
        onToggleLanguage = { code ->
            val now = session.languages
            session.languages = if (code in now) (now - code).ifEmpty { now } else now + code
        },
        onToggleMore = { session.showMoreLanguages = !session.showMoreLanguages },
        onWifiOnly = { session.wifiOnly = it },
        onHelpChoose = {
            deps.seedFinder(session.languages)
            nav.onboardingFinder()
        },
        onDownload = ::apply,
        onLater = {
            session.queued = emptyList()
            onNext()
        },
        onBack = onBack,
        onSkip = onSkip,
    )
}

@Composable
private fun ReadyRoute(deps: OnboardingDeps, session: OnboardingSession, onBack: () -> Unit) {
    val nav = LocalAppNavigator.current
    val statuses by deps.models.statuses.collectAsStateWithLifecycle()
    val servers by deps.servers.list.collectAsStateWithLifecycle()
    val endpoint by deps.connection.activeEndpoint.collectAsStateWithLifecycle()
    val settings by deps.settings.state.collectAsStateWithLifecycle()

    // After a restart the session is new: show whatever is still downloading.
    val ids = session.queued.ifEmpty {
        statuses.filterValues { it.phase == ModelPhase.downloading || it.phase == ModelPhase.paused }.keys.toList()
    }
    val downloads = ids.map { id -> ReadyDownload(deps.models.spec(id)?.name ?: id, statuses[id]) }
    val serverName = servers.active?.name?.takeIf { endpoint != null && !settings.phoneOnly }
    val onDevice = remember(statuses) { deps.canAnswerOnDevice() }
    val canTalk = serverName != null || onDevice
    val pendingThinker = ids.mapNotNull { deps.models.spec(it) }.firstOrNull { it.writesText }
    val blocked = when {
        canTalk -> null
        pendingThinker != null -> stringResource(Res.string.onboarding_needs_model, pendingThinker.name)
        else -> stringResource(Res.string.onboarding_needs_setup)
    }
    val suggestions = listOf(
        stringResource(Res.string.onboarding_suggestion_what),
        stringResource(if (serverName != null) Res.string.onboarding_suggestion_server else Res.string.onboarding_suggestion_offline),
        BANGLA_SUGGESTION,
    )

    fun finish() {
        deps.controller.complete()
        nav.finishOnboarding()
    }

    ReadyStep(
        downloads = downloads,
        serverName = serverName,
        canTalk = canTalk,
        blockedReason = blocked,
        suggestions = suggestions,
        formatBytes = ::formatBytes,
        onSuggestion = { text ->
            finish()
            deps.startTextTurn(text)
        },
        onStartTalking = ::finish,
        onGoToApp = ::finish,
        onBack = onBack,
    )
}
