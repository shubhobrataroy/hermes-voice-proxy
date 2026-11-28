package dev.hermesvoice.platform

import com.russhwolf.settings.NSUserDefaultsSettings
import com.russhwolf.settings.Settings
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
import io.ktor.client.engine.darwin.Darwin
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import platform.AVFAudio.AVAudioSession
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIApplication
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/**
 * The iPhone and iPad implementation. Chat works; the device's own voice and recogniser are
 * used for talking. Downloaded models do not run here.
 */
@OptIn(ExperimentalForeignApi::class)
class IosPlatformServices : PlatformServices {
    override val settings: Settings = NSUserDefaultsSettings(NSUserDefaults.standardUserDefaults)

    override val apiKeyStore: ApiKeyStore = KeychainApiKeyStore()
    override val serverKeyStore: ServerKeyStore = KeychainServerKeyStore()

    override val fileSystem: FileSystem = FileSystem.SYSTEM

    override val modelsRoot: Path = run {
        @Suppress("UNCHECKED_CAST")
        val dirs = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true) as List<String>
        val base = dirs.firstOrNull() ?: (NSHomeDirectoryOrTmp() + "/Library/Application Support")
        val root = "$base/models".toPath()
        NSFileManager.defaultManager.createDirectoryAtPath(
            root.toString(),
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
        root
    }

    override fun freeSpaceBytes(): Long? = try {
        val attributes = NSFileManager.defaultManager.attributesOfFileSystemForPath(modelsRoot.toString(), error = null)
        (attributes?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue
    } catch (_: Throwable) {
        null
    }

    override val archiveExtractor: ArchiveExtractor = UnsupportedArchiveExtractor

    override fun httpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient =
        HttpClient(Darwin) { configure() }

    override val systemSpeechToText: SpeechToText = IosSpeechToText()
    override val systemTextToSpeech: TextToSpeech = IosTextToSpeech()
    override val micSource: MicSource = UnavailableMicSource
    override val pcmPlayer: PcmPlayer = UnavailablePcmPlayer
    override val sherpa: SherpaBackend = UnsupportedSherpaBackend
    override val gemma: GemmaBackend = UnsupportedGemmaBackend
    override val lfm3: Lfm3Backend = UnsupportedLfm3Backend
    override val runsModels: Boolean = false

    override val platformName: String = "iOS"

    @Suppress("DEPRECATION")
    override suspend fun requestMicPermission(): Boolean = suspendCoroutine { continuation ->
        AVAudioSession.sharedInstance().requestRecordPermission { granted -> continuation.resume(granted) }
    }

    override val permissions: AppPermissions by lazy { MicOnlyPermissions(::requestMicPermission) }

    // TODO(ios): apply the choice through the AppleLanguages user default; for now it is only
    // remembered.
    override val appLocale: AppLocale by lazy { StoredAppLocale(settings) }

    override fun setKeepAwake(on: Boolean) {
        dispatch_async(dispatch_get_main_queue()) {
            UIApplication.sharedApplication.idleTimerDisabled = on
        }
    }
}

private fun NSHomeDirectoryOrTmp(): String = platform.Foundation.NSHomeDirectory()
