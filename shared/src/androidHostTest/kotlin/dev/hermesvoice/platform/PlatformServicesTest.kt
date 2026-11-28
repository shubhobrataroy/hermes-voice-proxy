package dev.hermesvoice.platform

import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toOkioPath
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlatformServicesTest {
    @Test
    fun levelMapsDbToUnitRange() {
        assertEquals(0.0, sttLevelFromDb(-10f))
        assertEquals(0.0, sttLevelFromDb(-2f))
        assertEquals(0.5, sttLevelFromDb(4f))
        assertEquals(1.0, sttLevelFromDb(10f))
        assertEquals(1.0, sttLevelFromDb(30f))
    }

    @Test
    fun silenceErrorsAreEmptyFinal() {
        assertEquals(SttErrorOutcome.EmptyFinal, sttErrorOutcome("error_no_match"))
        assertEquals(SttErrorOutcome.EmptyFinal, sttErrorOutcome("error_speech_timeout"))
    }

    @Test
    fun permissionErrorIsFlagged() {
        val failure = sttErrorOutcome("error_permission") as SttErrorOutcome.Failure
        assertTrue(failure.exception.permissionDenied)
        assertEquals("Microphone permission is needed to listen.", failure.exception.message)
    }

    @Test
    fun otherErrorsKeepTheirMessages() {
        val net = sttErrorOutcome("error_network") as SttErrorOutcome.Failure
        assertEquals(
            "Speech recognition needs its offline language pack or a network connection.",
            net.exception.message,
        )
        val lang = sttErrorOutcome("error_language_unavailable") as SttErrorOutcome.Failure
        assertEquals(
            "This language is not available for speech recognition on this phone.",
            lang.exception.message,
        )
        val other = sttErrorOutcome("error_busy") as SttErrorOutcome.Failure
        assertEquals("Speech recognition error (error_busy).", other.exception.message)
        assertFalse(other.exception.permissionDenied)
    }

    @Test
    fun entryTargetStaysInsideOutDir() {
        val out = File(System.getProperty("java.io.tmpdir"), "model-out").absoluteFile
        assertEquals(File(out, "a/b.txt"), safeEntryTarget(out, "a/b.txt"))
        assertEquals(File(out, "b.txt"), safeEntryTarget(out, "a/../b.txt"))
        assertNull(safeEntryTarget(out, "../evil.txt"))
        assertNull(safeEntryTarget(out, "a/../../evil.txt"))
        assertNull(safeEntryTarget(out, "/etc/passwd"))
        assertNull(safeEntryTarget(out, "."))
    }

    private fun tarBz2(file: File, build: TarArchiveOutputStream.() -> Unit) {
        file.outputStream().use { raw ->
            BZip2CompressorOutputStream(raw).use { bz ->
                TarArchiveOutputStream(bz).use { tar ->
                    tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                    tar.build()
                    tar.finish()
                }
            }
        }
    }

    private fun TarArchiveOutputStream.addFile(name: String, text: String) {
        val bytes = text.toByteArray()
        putArchiveEntry(TarArchiveEntry(name).also { it.size = bytes.size.toLong() })
        write(bytes)
        closeArchiveEntry()
    }

    private fun tempDir(): File =
        File.createTempFile("archive-test", "").also { it.delete(); it.mkdirs() }

    @Test
    fun extractsFilesAndSkipsEscapingEntries() = runBlocking {
        val work = tempDir()
        try {
            val archive = File(work, "m.tar.bz2")
            val out = File(work, "out")
            tarBz2(archive) {
                putArchiveEntry(TarArchiveEntry("model/"))
                closeArchiveEntry()
                addFile("model/tokens.txt", "hello")
                addFile("../evil.txt", "bad")
                addFile("/tmp/hermes-abs-evil.txt", "bad")
                val link = TarArchiveEntry("model/outside", TarArchiveEntry.LF_SYMLINK)
                link.linkName = "../../../etc/passwd"
                putArchiveEntry(link)
                closeArchiveEntry()
            }
            AndroidArchiveExtractor().extractTarBz2(archive.toOkioPath(), out.toOkioPath())
            assertEquals("hello", File(out, "model/tokens.txt").readText())
            assertFalse(File(work, "evil.txt").exists())
            assertFalse(File("/tmp/hermes-abs-evil.txt").exists())
            assertFalse(File(out, "model/outside").exists())
            assertFalse(java.nio.file.Files.isSymbolicLink(File(out, "model/outside").toPath()))
        } finally {
            work.deleteRecursively()
        }
    }

    @Test
    fun damagedArchiveThrows() {
        val work = tempDir()
        try {
            val archive = File(work, "bad.tar.bz2")
            archive.writeText("this is not a bzip2 stream")
            assertFailsWith<Exception> {
                runBlocking {
                    AndroidArchiveExtractor()
                        .extractTarBz2(archive.toOkioPath(), File(work, "out").toOkioPath())
                }
            }
        } finally {
            work.deleteRecursively()
        }
    }
}
