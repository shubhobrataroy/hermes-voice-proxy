package dev.hermesvoice.platform

import com.russhwolf.settings.Settings
import dev.hermesvoice.chat.ConversationStore
import dev.hermesvoice.chat.PrefsConversationStore
import dev.hermesvoice.models.InProcessDownloadScheduler
import dev.hermesvoice.models.ModelDownloadScheduler
import dev.hermesvoice.models.ModelManager
import dev.hermesvoice.phonetools.PhoneTools
import dev.hermesvoice.models.finder.DeviceProfile
import dev.hermesvoice.servers.NoServerDiscovery
import dev.hermesvoice.servers.ServerDiscovery
import dev.hermesvoice.servers.ServerKeyStore
import dev.hermesvoice.settings.ApiKeyStore
import dev.hermesvoice.voice.SpeechToText
import dev.hermesvoice.voice.TextToSpeech
import dev.hermesvoice.voice.audio.MicSource
import dev.hermesvoice.voice.engines.GemmaBackend
import dev.hermesvoice.voice.engines.Lfm3Backend
import dev.hermesvoice.voice.engines.PcmPlayer
import dev.hermesvoice.voice.engines.SherpaBackend
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import kotlinx.coroutines.CoroutineScope
import okio.FileSystem
import okio.Path

/**
 * Everything the shared app needs from the device it runs on. Each platform's entry point
 * builds one of these and hands it to the app; shared code never reaches for a platform API
 * any other way.
 */
interface PlatformServices {
    suspend fun prepare() {}
    /** Plain preferences for app settings. */
    val settings: Settings

    /** Storage for conversation history; defaults to the platform preferences. */
    val conversationStore: ConversationStore get() = conversationStore(PrefsConversationStore.KEY)

    /** Storage for the conversation matching this server and profile. */
    fun conversationStore(key: String): ConversationStore = PrefsConversationStore(settings, key)

    /** Where the Hermes API key is kept (the platform keystore where there is one). */
    val apiKeyStore: ApiKeyStore

    /** Where each saved server's API key is kept: the same secure storage as [apiKeyStore]. */
    val serverKeyStore: ServerKeyStore

    /** Finds Hermes servers on the local network, where the platform can. */
    val serverDiscovery: ServerDiscovery get() = NoServerDiscovery

    val fileSystem: FileSystem

    /** Folder that holds downloaded models, one sub-folder per model id. */
    val modelsRoot: Path

    /** Free bytes on the volume holding [modelsRoot], or null when unknown. */
    fun freeSpaceBytes(): Long?

    val archiveExtractor: ArchiveExtractor

    /** A new HTTP client on this platform's engine. The caller closes it. */
    fun httpClient(configure: HttpClientConfig<*>.() -> Unit = {}): HttpClient

    /** The device's built-in recogniser. */
    val systemSpeechToText: SpeechToText

    /** The device's built-in voice. */
    val systemTextToSpeech: TextToSpeech

    /** Microphone for model-based recognisers. */
    val micSource: MicSource

    /** Audio output for neural voices. */
    val pcmPlayer: PcmPlayer

    /** Native runtimes for downloaded models. A platform without one passes the `Unsupported…` object. */
    val sherpa: SherpaBackend
    val gemma: GemmaBackend
    val lfm3: Lfm3Backend

    /**
     * Whether downloaded models can run here at all. When false the Models screen still lists
     * them, but nothing can be loaded.
     */
    val runsModels: Boolean

    /** Short device family told to Hermes in the gateway context: `Android`, `iOS`, `desktop`. */
    val platformName: String get() = "unknown"

    /** Asks for microphone access if needed. True when it is (now) granted. */
    suspend fun requestMicPermission(): Boolean

    /** Keeps the screen on while a voice session is active. */
    fun setKeepAwake(on: Boolean)

    /** The MCP server through which Hermes sets alarms and reminders here, where there is one. */
    val phoneTools: PhoneTools? get() = null

    /** What the app can read about this device, for "Find the right model". */
    val deviceProfile: DeviceProfile get() = DeviceProfile()

    /** Runtime permissions the first-run flow asks for. [NoAppPermissions] hides every card. */
    val permissions: AppPermissions get() = NoAppPermissions

    /** The app's own language (the language pill on Welcome). */
    val appLocale: AppLocale

    /**
     * The name of the Wi‑Fi network the device is on, or null when the platform does not say
     * (Android only tells apps with location access, which this app does not ask for).
     */
    fun wifiNetworkName(): String? = null

    /** Runs model downloads for [manager]; by default in the app process on [scope]. */
    fun downloadScheduler(manager: ModelManager, scope: CoroutineScope): ModelDownloadScheduler =
        InProcessDownloadScheduler(manager, scope)
}
