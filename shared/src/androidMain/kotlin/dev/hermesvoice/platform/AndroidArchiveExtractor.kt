package dev.hermesvoice.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okio.Path
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths

/**
 * Where [name] (as written in an archive, relative to the archive root, or to [base] when given)
 * lands under [outDir], or null when it would leave [outDir] (`..`, absolute paths) or is
 * [outDir] itself.
 */
internal fun safeEntryTarget(outDir: File, name: String, base: File = outDir): File? {
    val root = outDir.toPath().toAbsolutePath().normalize()
    val relative = name.replace('\\', '/')
    if (relative.isEmpty() || relative.startsWith("/")) return null
    val target = base.toPath().toAbsolutePath().normalize().resolve(relative).normalize()
    if (target == root || !target.startsWith(root)) return null
    return target.toFile()
}

/** Unpacks `.tar.bz2` archives with commons-compress, streaming disk to disk. */
class AndroidArchiveExtractor : ArchiveExtractor {
    override suspend fun extractTarBz2(archive: Path, outDir: Path) {
        withContext(Dispatchers.IO) {
            val root = outDir.toFile()
            root.mkdirs()
            archive.toFile().inputStream().buffered().use { raw ->
                BZip2CompressorInputStream(raw).use { bz ->
                    TarArchiveInputStream(bz).use { tar ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val entry = tar.nextEntry ?: break
                            extractEntry(tar, entry, root, buffer)
                        }
                    }
                }
            }
        }
    }

    private suspend fun extractEntry(
        tar: TarArchiveInputStream,
        entry: TarArchiveEntry,
        root: File,
        buffer: ByteArray,
    ) {
        val target = safeEntryTarget(root, entry.name) ?: return
        when {
            entry.isDirectory -> target.mkdirs()
            entry.isSymbolicLink -> {
                // A symlink target is relative to the folder holding the link.
                val parent = target.parentFile ?: return
                if (safeEntryTarget(root, entry.linkName, base = parent) == null) return
                parent.mkdirs()
                try {
                    Files.deleteIfExists(target.toPath())
                    Files.createSymbolicLink(target.toPath(), Paths.get(entry.linkName))
                } catch (_: IOException) {
                    // Some volumes cannot hold links; model files do not need them.
                } catch (_: UnsupportedOperationException) {
                }
            }
            entry.isLink -> {
                // Hard link names are relative to the archive root.
                val source = safeEntryTarget(root, entry.linkName) ?: return
                if (!source.isFile) return
                target.parentFile?.mkdirs()
                source.copyTo(target, overwrite = true)
            }
            entry.isFile -> {
                target.parentFile?.mkdirs()
                target.outputStream().buffered().use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = tar.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                }
            }
            else -> Unit // devices, fifos
        }
    }
}
