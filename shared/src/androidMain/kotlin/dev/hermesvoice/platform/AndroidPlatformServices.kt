package dev.hermesvoice.platform

import android.content.Context
import androidx.activity.ComponentActivity
import com.russhwolf.settings.Settings
import com.russhwolf.settings.SharedPreferencesSettings
import dev.hermesvoice.chat.PrefsConversationStore
import dev.hermesvoice.audio.AudioTrackPcmPlayer
import dev.hermesvoice.gemma.GemmaEngine
import dev.hermesvoice.lfm3.Lfm3Bridge
import dev.hermesvoice.mcp.AndroidPhoneTools
import dev.hermesvoice.models.ModelDownloadScheduler
import dev.hermesvoice.models.ModelManager
import dev.hermesvoice.models.finder.DeviceProfile
import dev.hermesvoice.phonetools.PhoneTools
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
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath

/**
 * Android's [PlatformServices]. One per process: it owns the native engines, which must not
 * be loaded twice. The Activity attaches itself for the two things that need a window
 * ([requestMicPermission], [setKeepAwake]) and detaches when it is destroyed.
 */
class AndroidPlatformServices(context: Context) : PlatformServices {
    private val app: Context = context.applicationContext

    private val prefs = app.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    override val settings: Settings = SharedPreferencesSettings(prefs)

    // Someone updating from the Flutter build keeps their settings and chat history.
    override suspend fun prepare() = withContext(Dispatchers.IO) {
        migrateFlutterPreferences(app, prefs)
    }

    override fun conversationStore(key: String) = PrefsConversationStore(
        read = { withContext(Dispatchers.IO) { prefs.getString(key, null) } },
        write = { value ->
            withContext(Dispatchers.IO) {
                check(prefs.edit().putString(key, value).commit()) {
                    "Could not save conversation"
                }
            }
        },
    )

    override val apiKeyStore: ApiKeyStore = KeystoreApiKeyStore(app)
    override val serverKeyStore: ServerKeyStore = KeystoreServerKeyStore(app)
    override val serverDiscovery: ServerDiscovery = NsdServerDiscovery(app)

    override val fileSystem: FileSystem = FileSystem.SYSTEM

    // The same folder the Flutter build used, so models downloaded there are found again.
    private val modelsDir = File(app.filesDir, "models").apply { mkdirs() }
    override val modelsRoot: Path = modelsDir.toOkioPath()

    override fun freeSpaceBytes(): Long? = freeSpaceBytes(modelsDir)

    override val archiveExtractor: ArchiveExtractor = AndroidArchiveExtractor()

    override fun httpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient =
        HttpClient(OkHttp) { configure() }

    override val systemSpeechToText: SpeechToText = AndroidSpeechToText(app)
    override val systemTextToSpeech: TextToSpeech = AndroidTextToSpeech(app)
    override val micSource: MicSource = AudioRecordMicSource(app)

    private val audioTrack = AudioTrackPcmPlayer()
    override val pcmPlayer: PcmPlayer = AndroidPcmPlayer(audioTrack)

    override val sherpa: SherpaBackend = AndroidSherpaBackend()
    override val gemma: GemmaBackend = AndroidGemmaBackend(GemmaEngine(app))
    override val lfm3: Lfm3Backend = AndroidLfm3Backend(Lfm3Bridge(app))
    override val runsModels: Boolean = true

    override val deviceProfile: DeviceProfile by lazy { androidDeviceProfile(app) }

    private val androidPhoneTools = AndroidPhoneTools(app)
    override val phoneTools: PhoneTools = androidPhoneTools
    override val platformName: String = "Android"

    private var activity: ComponentActivity? = null
    private val androidPermissions = AndroidAppPermissions(app, prefs)
    override val permissions: AppPermissions = androidPermissions

    override val appLocale: AppLocale by lazy { AndroidAppLocale() }

    override fun wifiNetworkName(): String? = wifiNetworkName(app)

    // Downloads go on in the background and after a restart (WorkManager).
    override fun downloadScheduler(manager: ModelManager, scope: CoroutineScope): ModelDownloadScheduler =
        WorkManagerDownloadScheduler(app)

    private var micPermission: MicPermissionRequester? = null
    private var keepAwake: KeepAwake? = null
    private var wantAwake = false

    /** Call from `Activity.onCreate`, before the activity is started. */
    fun attach(activity: ComponentActivity) {
        micPermission?.cancel()
        this.activity = activity
        micPermission = MicPermissionRequester(activity)
        androidPermissions.attach(activity)
        keepAwake = KeepAwake(activity).also { it.set(wantAwake) }
        androidPhoneTools.attach(activity)
    }

    /**
     * Call from `Activity.onDestroy`. Android may create the next Activity before it destroys
     * the old one, so this does nothing unless [activity] is still the one attached.
     */
    fun detach(activity: ComponentActivity) {
        if (this.activity !== activity) return
        micPermission?.cancel()
        this.activity = null
        micPermission = null
        androidPermissions.detach()
        keepAwake = null
        androidPhoneTools.detach(activity)
    }

    override suspend fun requestMicPermission(): Boolean = micPermission?.request() ?: false

    override fun setKeepAwake(on: Boolean) {
        wantAwake = on
        keepAwake?.set(on)
    }

    private companion object {
        const val PREFS_FILE = "hermes_voice"
    }
}
