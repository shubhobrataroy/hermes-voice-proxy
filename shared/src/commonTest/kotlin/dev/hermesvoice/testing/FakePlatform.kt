package dev.hermesvoice.testing

import com.russhwolf.settings.MapSettings
import com.russhwolf.settings.Settings
import dev.hermesvoice.platform.AppLocale
import dev.hermesvoice.platform.AppPermissions
import dev.hermesvoice.platform.ArchiveExtractor
import dev.hermesvoice.platform.NoAppPermissions
import dev.hermesvoice.platform.StoredAppLocale
import dev.hermesvoice.platform.PlatformServices
import dev.hermesvoice.servers.InMemoryServerKeyStore
import dev.hermesvoice.servers.ServerKeyStore
import dev.hermesvoice.settings.ApiKeyStore
import dev.hermesvoice.voice.SpeechToText
import dev.hermesvoice.voice.TextToSpeech
import dev.hermesvoice.voice.audio.MicSource
import dev.hermesvoice.voice.engines.GemmaBackend
import dev.hermesvoice.voice.engines.Lfm3Backend
import dev.hermesvoice.voice.engines.PcmPlayer
import dev.hermesvoice.voice.engines.SherpaBackend
import dev.hermesvoice.voice.engines.UnsupportedGemmaBackend
import dev.hermesvoice.voice.engines.UnsupportedLfm3Backend
import dev.hermesvoice.voice.engines.UnsupportedSherpaBackend
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

/**
 * [PlatformServices] for tests: in-memory settings and files, the fake
 * engines from `FakesVoice.kt`, backends that refuse to run unless a test
 * supplies one, and counters for the keep-awake and microphone-permission
 * calls.
 */
class FakePlatformServices(
    override val systemSpeechToText: SpeechToText = FakeStt(),
    override val systemTextToSpeech: TextToSpeech = FakeTts(),
    override val micSource: MicSource = FakeMic(),
    override val pcmPlayer: PcmPlayer = FakePlayer(),
    override val sherpa: SherpaBackend = UnsupportedSherpaBackend,
    override val gemma: GemmaBackend = UnsupportedGemmaBackend,
    override val lfm3: Lfm3Backend = UnsupportedLfm3Backend,
    override val runsModels: Boolean = true,
    /** What [requestMicPermission] answers; change it between calls. */
    var micPermission: Boolean = true,
    /** Runs inside [prepare], so a test can hold the app's start-up there. */
    private val onPrepare: suspend () -> Unit = {},
    override val permissions: AppPermissions = NoAppPermissions,
) : PlatformServices {
    override suspend fun prepare() = onPrepare()

    override val settings: Settings = MapSettings()
    override val apiKeyStore: ApiKeyStore = MemoryApiKeyStore()
    override val serverKeyStore: ServerKeyStore = InMemoryServerKeyStore()
    override val fileSystem: FileSystem = FakeFileSystem()
    override val modelsRoot: Path = "/models".toPath()
    override val archiveExtractor: ArchiveExtractor = FakeArchiveExtractor(fileSystem)
    override val appLocale: AppLocale by lazy { StoredAppLocale(settings) }

    /** What [wifiNetworkName] answers. */
    var wifiName: String? = null

    override fun wifiNetworkName(): String? = wifiName

    /** Each [requestMicPermission] call, counted. */
    var micPermissionRequests: Int = 0
        private set

    /** Every value passed to [setKeepAwake], in order. */
    val keepAwakeCalls: MutableList<Boolean> = mutableListOf()

    /** The last value passed to [setKeepAwake], false before any call. */
    val keepAwake: Boolean get() = keepAwakeCalls.lastOrNull() ?: false

    override fun freeSpaceBytes(): Long? = null

    override fun httpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient =
        HttpClient(MockEngine { respondError(HttpStatusCode.NotFound) }, configure)

    override suspend fun requestMicPermission(): Boolean {
        micPermissionRequests++
        return micPermission
    }

    override fun setKeepAwake(on: Boolean) {
        keepAwakeCalls.add(on)
    }
}
