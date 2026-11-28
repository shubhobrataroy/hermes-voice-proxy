package dev.hermesvoice.platform

import dev.hermesvoice.models.finder.DeviceProfile

import com.russhwolf.settings.PreferencesSettings
import com.russhwolf.settings.Settings
import dev.hermesvoice.chat.PrefsConversationStore
import dev.hermesvoice.servers.InMemoryServerKeyStore
import dev.hermesvoice.servers.ServerKeyStore
import dev.hermesvoice.settings.ApiKeyStore
import dev.hermesvoice.settings.InMemoryApiKeyStore
import dev.hermesvoice.voice.SpeechEngineException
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
import io.ktor.client.engine.okhttp.OkHttp
import java.io.File
import java.security.MessageDigest
import java.util.HexFormat
import java.util.prefs.Preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * Desktop is a development aid: chat works, voice is limited to macOS's `say`, and downloaded
 * models do not run.
 */
class DesktopPlatformServices : PlatformServices {
    override val settings: Settings =
        PreferencesSettings(Preferences.userRoot().node("dev/hermesvoice"))

    override fun conversationStore(key: String) = desktopConversationStore(
        settings, File(System.getProperty("user.home"), ".hermesvoice/${conversationFileName(key)}").toPath(), key,
    )

    private fun conversationFileName(key: String): String {
        if (key == PrefsConversationStore.KEY) return "conversation_v1.json"
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return "conversation_${HexFormat.of().formatHex(hash)}.json"
    }

    // Deliberately not written to disk: a development aid should not leave the key lying
    // around in plain text, so it is asked for again on each launch.
    override val apiKeyStore: ApiKeyStore = InMemoryApiKeyStore()
    override val serverKeyStore: ServerKeyStore = InMemoryServerKeyStore()

    override val fileSystem: FileSystem = FileSystem.SYSTEM

    override val modelsRoot: Path =
        (System.getProperty("user.home") + "/.hermesvoice/models").toPath()

    override fun freeSpaceBytes(): Long? {
        var dir: File? = File(modelsRoot.toString())
        while (dir != null && !dir.exists()) dir = dir.parentFile
        return dir?.usableSpace
    }

    override val archiveExtractor: ArchiveExtractor = UnsupportedArchiveExtractor

    override fun httpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient =
        HttpClient(OkHttp) { configure() }

    override val systemSpeechToText: SpeechToText =
        UnavailableSpeechToText("Speech recognition is not available on desktop. Use the Chat tab.")

    override val systemTextToSpeech: TextToSpeech =
        if (System.getProperty("os.name").orEmpty().startsWith("Mac", ignoreCase = true)) {
            MacSayTextToSpeech()
        } else {
            UnavailableTextToSpeech("Text-to-speech is not available on this computer.")
        }

    override val micSource: MicSource = UnavailableMicSource
    override val pcmPlayer: PcmPlayer = UnavailablePcmPlayer
    override val sherpa: SherpaBackend = UnsupportedSherpaBackend
    override val gemma: GemmaBackend = UnsupportedGemmaBackend
    override val lfm3: Lfm3Backend = UnsupportedLfm3Backend
    override val runsModels: Boolean = false

    override val deviceProfile: DeviceProfile by lazy {
        val os = java.lang.management.ManagementFactory.getOperatingSystemMXBean()
        val memory = (os as? com.sun.management.OperatingSystemMXBean)?.totalMemorySize
        DeviceProfile(
            name = "This computer",
            memoryBytes = memory,
            chip = System.getProperty("os.arch"),
            accelerator = null,
        )
    }
    override val platformName: String = "desktop"

    override suspend fun requestMicPermission(): Boolean = false

    // The JVM default locale is what Compose resources read; a change shows on the next launch.
    override val appLocale: AppLocale by lazy {
        val system = java.util.Locale.getDefault()
        StoredAppLocale(settings) { tag ->
            java.util.Locale.setDefault(tag?.let(java.util.Locale::forLanguageTag) ?: system)
        }
    }

    override fun setKeepAwake(on: Boolean) {}
}

/** The macOS voice, through `/usr/bin/say`. */
class MacSayTextToSpeech : TextToSpeech {
    override val id: String = "system"
    override val label: String = "macOS text-to-speech"

    @Volatile
    private var current: Process? = null

    override suspend fun prepare(): Boolean = File(SAY).canExecute()

    override suspend fun speak(text: String, locale: String?) {
        if (text.isBlank()) return
        withContext(Dispatchers.IO) {
            stopNow()
            try {
                // The text is one argument, never parsed by a shell. "--" keeps text that
                // starts with a dash from being read as an option.
                val process = ProcessBuilder(SAY, "--", text)
                    .redirectErrorStream(true)
                    .start()
                current = process
                process.inputStream.use { it.readBytes() }
                process.waitFor()
                if (current === process) current = null
            } catch (e: java.io.IOException) {
                throw SpeechEngineException("Speech output failed: ${e.message}")
            }
        }
    }

    private fun stopNow() {
        val p = current ?: return
        current = null
        p.destroy()
    }

    override suspend fun stop() = stopNow()

    override suspend fun dispose() = stopNow()

    private companion object {
        const val SAY = "/usr/bin/say"
    }
}
