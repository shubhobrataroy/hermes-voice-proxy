package dev.hermesvoice.platform

import com.russhwolf.settings.Settings
import dev.hermesvoice.chat.ConversationStore
import dev.hermesvoice.chat.PrefsConversationStore
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reads legacy preferences until the first file-backed conversation snapshot is saved. */
internal fun desktopConversationStore(legacy: Settings, path: Path, key: String = PrefsConversationStore.KEY): ConversationStore =
    PrefsConversationStore(
        read = {
            withContext(Dispatchers.IO) {
                // A present but unreadable file must not revive stale choices from preferences.
                if (Files.notExists(path)) {
                    legacy.getStringOrNull(key)
                } else {
                    try {
                        Files.readString(path, StandardCharsets.UTF_8)
                    } catch (_: IOException) {
                        null
                    }
                }
            }
        },
        write = { value ->
            withContext(Dispatchers.IO) {
                val posix = "posix" in FileSystems.getDefault().supportedFileAttributeViews()
                if (posix) {
                    Files.createDirectories(path.parent, PosixFilePermissions.asFileAttribute(
                        PosixFilePermissions.fromString("rwx------"),
                    ))
                } else {
                    Files.createDirectories(path.parent)
                }
                val temporary = if (posix) {
                    Files.createTempFile(path.parent, ".conversation-", ".tmp", PosixFilePermissions.asFileAttribute(
                        PosixFilePermissions.fromString("rw-------"),
                    ))
                } else {
                    Files.createTempFile(path.parent, ".conversation-", ".tmp")
                }
                try {
                    Files.writeString(temporary, value, StandardCharsets.UTF_8)
                    Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } finally {
                    Files.deleteIfExists(temporary)
                }
            }
        },
    )
