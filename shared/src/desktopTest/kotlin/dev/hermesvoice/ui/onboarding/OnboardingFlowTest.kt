package dev.hermesvoice.ui.onboarding

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.russhwolf.settings.MapSettings
import dev.hermesvoice.connection.ConnectionController
import dev.hermesvoice.connection.ServerProbe
import dev.hermesvoice.connection.ServerTester
import dev.hermesvoice.models.ModelDownloadScheduler
import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.models.defaultModelCatalog
import dev.hermesvoice.models.finder.DeviceProfile
import dev.hermesvoice.nav.AppNav
import dev.hermesvoice.onboarding.OnboardingController
import dev.hermesvoice.onboarding.OnboardingStep
import dev.hermesvoice.onboarding.OnboardingStore
import dev.hermesvoice.platform.AppPermissions
import dev.hermesvoice.platform.PermissionKind
import dev.hermesvoice.platform.PermissionStatus
import dev.hermesvoice.platform.StoredAppLocale
import dev.hermesvoice.servers.DiscoveredServer
import dev.hermesvoice.servers.InMemoryServerKeyStore
import dev.hermesvoice.servers.PrefsServerStore
import dev.hermesvoice.servers.ServerDiscovery
import dev.hermesvoice.servers.ServerRepository
import dev.hermesvoice.servers.ServersController
import dev.hermesvoice.settings.AppSettings
import dev.hermesvoice.settings.ServerMode
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.testing.FakeHermesApi
import dev.hermesvoice.testing.FakeModelManager
import dev.hermesvoice.testing.MemoryApiKeyStore
import dev.hermesvoice.testing.MemorySettingsStore
import dev.hermesvoice.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

private class FakeDiscovery : ServerDiscovery {
    val announced = MutableStateFlow<List<DiscoveredServer>>(emptyList())
    override val found: StateFlow<List<DiscoveredServer>> = announced
    var running = false
    override fun start() { running = true }
    override fun stop() { running = false }
}

private class FakePermissions : AppPermissions {
    val asked = mutableListOf<PermissionKind>()
    override val statuses = MutableStateFlow(
        mapOf(
            PermissionKind.microphone to PermissionStatus.notAsked,
            PermissionKind.nearbyDevices to PermissionStatus.notApplicable,
            PermissionKind.notifications to PermissionStatus.notAsked,
        ),
    )

    override suspend fun request(kind: PermissionKind): PermissionStatus {
        asked += kind
        statuses.value = statuses.value + (kind to PermissionStatus.granted)
        return PermissionStatus.granted
    }
}

private class RecordingScheduler : ModelDownloadScheduler {
    val queued = mutableListOf<Pair<List<String>, Boolean>>()
    override fun enqueue(ids: List<String>, wifiOnly: Boolean) {
        queued += ids to wifiOnly
    }
    override fun cancel(id: String) {}
}

/** Everything the flow talks to, built from the same fakes as the other screen tests. */
private class Rig {
    val scope = CoroutineScope(Dispatchers.Main)
    val prefs = MapSettings()
    val controller = OnboardingController.open(OnboardingStore(prefs), hasServer = false)
    val settings = SettingsController(AppSettings(), MemorySettingsStore())
    val connection = ConnectionController(settings, MemoryApiKeyStore()) { FakeHermesApi(it) }
    val probe = ServerProbe({ FakeHermesApi(it) }, log = {})
    val discovery = FakeDiscovery()
    val servers = ServersController(
        repository = ServerRepository(PrefsServerStore(MapSettings()), InMemoryServerKeyStore()),
        connection = connection,
        probe = probe,
        discovery = discovery,
        busy = flowOf(false),
        turnFailures = emptyFlow(),
        scope = scope,
        log = {},
    )
    val models = FakeModelManager(defaultModelCatalog)
    val downloads = RecordingScheduler()
    val permissions = FakePermissions()
    val textTurns = mutableListOf<String>()
    val seededLanguages = mutableListOf<List<String>>()
    val deps = OnboardingDeps(
        controller = controller,
        settings = settings,
        connection = connection,
        servers = servers,
        tester = ServerTester(probe),
        models = models,
        downloads = downloads,
        permissions = permissions,
        appLocale = StoredAppLocale(prefs),
        device = DeviceProfile("OnePlus CPH2447", 15_300_000_000L, "SM8550", "GPU + NPU"),
        freeSpace = { 90_000_000_000L },
        runsModels = true,
        wifiName = { "HomeNet" },
        canAnswerOnDevice = { models.statuses.value[ModelIds.gemmaE2b]?.phase == ModelPhase.installed },
        startTextTurn = { textTurns += it },
        launch = { work -> scope.launch { work() } },
        seedFinder = { seededLanguages += it },
    )
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.show(rig: Rig, fontScale: Float = 1f, start: OnboardingStep = OnboardingStep.welcome) {
    val session = OnboardingSession()
    setContent {
        val base = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
            AppTheme {
                Box(Modifier.size(390.dp, 844.dp)) {
                    AppNav(
                        startConnected = true,
                        startOnboarding = start,
                        connect = { _, _ -> Text("connect page") },
                        voice = { Text("voice page") },
                        chat = {},
                        models = {},
                        settings = { _, _ -> },
                        onboarding = { key -> OnboardingRoute(key, rig.deps, session) },
                    )
                }
            }
        }
    }
    waitForIdle()
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.tap(tag: String) {
    runCatching { onNodeWithTag(tag).performScrollTo() }
    onNodeWithTag(tag).performClick()
    waitForIdle()
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.waitFor(tag: String) {
    waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
}

@OptIn(ExperimentalTestApi::class)
class OnboardingFlowTest {
    @Test
    fun helpMeChooseHandsThePickedLanguagesToTheFinder() = runComposeUiTest {
        val rig = Rig()
        show(rig, start = OnboardingStep.voice)
        tap("lang-bn")
        tap("onboarding-help-choose")
        assertEquals(listOf(listOf("en", "bn")), rig.seededLanguages)
    }

    @Test
    fun theHappyPathGoesFromWelcomeToReadyAndIntoTheApp() = runComposeUiTest {
        val rig = Rig()
        show(rig)
        onNodeWithText("Keep your voice.", substring = true).assertExists()
        tap("onboarding-get-started")

        onNodeWithTag("onboarding-how").assertExists()
        onNodeWithContentDescription("Step 2 of 6").assertExists()
        tap("onboarding-continue")

        // Permissions: only the cards that apply here; each is asked only when tapped.
        onNodeWithContentDescription("Step 3 of 6").assertExists()
        onAllNodesWithTag("permission-nearbyDevices").assertCountEqualsZero()
        assertTrue(rig.permissions.asked.isEmpty())
        tap("permission-microphone-allow")
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Allowed").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf(PermissionKind.microphone), rig.permissions.asked)
        tap("onboarding-continue")

        // Server: the found server connects through the real health check and is saved.
        onNodeWithTag("onboarding-server").assertExists()
        assertTrue(rig.discovery.running)
        rig.discovery.announced.value = listOf(DiscoveredServer("hermes-pi", "http://10.0.0.5:8642"))
        waitFor("found-http://10.0.0.5:8642")
        onNodeWithText("On HomeNet. Found 1 so far.").assertExists()
        tap("found-connect-http://10.0.0.5:8642")
        waitFor("onboarding-voice")
        assertEquals("http://10.0.0.5:8642", rig.servers.list.value.active?.baseUrl)
        assertEquals("http://10.0.0.5:8642", rig.connection.activeEndpoint.value?.baseUrl)

        // Voice: English and Bangla; the plan comes from the finder and the catalogue.
        tap("lang-bn")
        onNodeWithTag("job-voice-bn").assertExists()
        onNodeWithText("Gemma 4 E2B").assertExists()
        tap("onboarding-download")
        waitFor("onboarding-ready")
        val (ids, wifiOnly) = rig.downloads.queued.single()
        assertEquals(setOf(ModelIds.gemmaE2b, ModelIds.kokoro), ids.toSet())
        assertTrue(wifiOnly)
        waitUntil(timeoutMillis = 5_000) { rig.settings.state.value.sttModelId == ModelIds.gemmaE2b }

        // Ready: the server answers while Gemma downloads, so talking works now.
        onNodeWithText("You can talk now. hermes-pi answers until it's done.").assertExists()
        onNodeWithTag("onboarding-start-talking").assertIsEnabled()
        tap("suggestion-2")
        onNodeWithText("voice page").assertExists()
        assertEquals(listOf(BANGLA_SUGGESTION), rig.textTurns)
        assertTrue(rig.controller.state.value.completed)
        assertFalse(rig.discovery.running)
    }

    @Test
    fun usingThisPhoneOnlyWaitsForTheOnDeviceModel() = runComposeUiTest {
        val rig = Rig()
        show(rig, start = OnboardingStep.server)
        tap("onboarding-phone-only")
        waitFor("onboarding-voice")
        waitUntil(timeoutMillis = 5_000) { rig.settings.state.value.serverMode == ServerMode.phoneOnly }
        onNodeWithText("Later").assertExists()
        tap("onboarding-download")
        waitFor("onboarding-ready")
        assertTrue(ModelIds.gemmaE2b in rig.downloads.queued.single().first)

        onNodeWithTag("onboarding-start-talking").assertIsNotEnabled()
        onNodeWithTag("onboarding-blocked").assertExists()
        onNodeWithTag("suggestion-0").assertIsNotEnabled()

        rig.models.setStatus(ModelIds.gemmaE2b, ModelStatus(ModelPhase.installed))
        waitUntil(timeoutMillis = 5_000) {
            runCatching { onNodeWithTag("onboarding-start-talking").assertIsEnabled() }.isSuccess
        }
        tap("onboarding-start-talking")
        onNodeWithText("voice page").assertExists()
        assertTrue(rig.controller.state.value.completed)
    }

    @Test
    fun skipGoesStraightToReadyWithNothingSetUp() = runComposeUiTest {
        val rig = Rig()
        show(rig, start = OnboardingStep.how)
        tap("onboarding-skip")
        onNodeWithTag("onboarding-ready").assertExists()
        assertTrue(rig.controller.state.value.completed)
        assertTrue(rig.downloads.queued.isEmpty())
        assertEquals(null, rig.servers.list.value.active)
        // No server and no model: the screen says why, and the app is still reachable.
        onNodeWithTag("onboarding-start-talking").assertIsNotEnabled()
        tap("onboarding-go-to-app")
        onNodeWithText("voice page").assertExists()
    }

    @Test
    fun nothingFoundShowsTheEmptyStateAfterTheTimeout() = runComposeUiTest {
        val rig = Rig()
        mainClock.autoAdvance = false
        show(rig, start = OnboardingStep.server)
        onNodeWithText("Searching…").assertExists()
        mainClock.advanceTimeBy(DISCOVERY_TIMEOUT_MS + 500)
        onNodeWithText("Search finished").assertExists()
        onNodeWithTag("onboarding-scan-again").assertExists()
    }

    @Test
    fun theProgressDotsSayWhichStepThisIs() = runComposeUiTest {
        show(Rig(), start = OnboardingStep.permissions)
        onNodeWithContentDescription("Step 3 of 6").assertExists()
    }

    @Test
    fun everyStepStillShowsItsActionAtLargeFontScale() = runComposeUiTest {
        val rig = Rig()
        show(rig, fontScale = 1.3f)
        onNodeWithTag("onboarding-get-started").assertIsDisplayed()
        tap("onboarding-get-started")
        onNodeWithTag("onboarding-continue").assertIsDisplayed()
        tap("onboarding-continue")
        onNodeWithTag("onboarding-continue").assertIsDisplayed()
        tap("onboarding-continue")
        onNodeWithTag("onboarding-phone-only").assertIsDisplayed()
        tap("onboarding-phone-only")
        waitFor("onboarding-voice")
        onNodeWithTag("onboarding-download").assertIsDisplayed()
        tap("onboarding-later")
        onNodeWithTag("onboarding-start-talking").assertIsDisplayed()
    }
}

@OptIn(ExperimentalTestApi::class)
private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.assertCountEqualsZero() {
    assertEquals(0, fetchSemanticsNodes().size)
}
