package dev.hermesvoice.models

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val LFM3_PREFIX =
    "https://huggingface.co/litert-community/LFM3-Omni-2B-LiteRT/resolve/" +
        "6d95b0222f6724130b7cfdff9e63ed65982bcb77/"

private fun byId(id: String): ModelSpec = defaultModelCatalog.single { it.id == id }

class Lfm3CatalogTest {
    // group: LFM3 Omni catalogue entries

    @Test
    fun bothEntriesExistAreAvailableAndUseTheLfm3Runtimes() {
        val base = byId(ModelIds.lfm3Omni)
        val voice = byId(ModelIds.lfm3OmniVoice)

        assertTrue(base.available)
        assertNull(base.unavailableReason)
        assertEquals(ModelRuntime.litertLfm3, base.runtime)
        assertEquals(ModelKind.stt, base.kind)

        assertTrue(voice.available)
        assertNull(voice.unavailableReason)
        assertEquals(ModelRuntime.litertLfm3Voice, voice.runtime)
        assertEquals(ModelKind.tts, voice.kind)
    }

    @Test
    fun theRecognitionEntryIsOnePinnedFileWithItsChecksum() {
        val base = byId(ModelIds.lfm3Omni)

        assertEquals(1, base.files.size)
        val file = base.files.single()
        assertEquals(3226750192L, file.size)
        assertEquals(
            "959617973a7ddcb3d887fa0d9891d79556a266490d5c432b02a18ffcac3124ed",
            file.sha256,
        )
    }

    @Test
    fun theVoiceEntryHasFourFilesSizedInTotalAndRequiresTheRecognitionEntry() {
        val voice = byId(ModelIds.lfm3OmniVoice)

        assertEquals(4, voice.files.size)
        assertEquals(435046636L + 198281972L + 152370912L + 5248L, voice.downloadBytes)
        assertEquals(listOf(ModelIds.lfm3Omni), voice.requires)
    }

    @Test
    fun everyFileOfBothEntriesIsPinnedToTheRevisionAndWellFormed() {
        val files = byId(ModelIds.lfm3Omni).files + byId(ModelIds.lfm3OmniVoice).files
        val shaPattern = Regex("^[0-9a-f]{64}$")

        for (file in files) {
            assertTrue(file.url.startsWith(LFM3_PREFIX), file.url)
            assertFalse(file.url.contains("/main/"), file.url)
            assertTrue(shaPattern.matches(file.sha256), file.path)
            assertTrue(file.size > 0, file.path)
            assertFalse(file.path.contains("/"), file.path)
            assertFalse(file.path.contains(".."), file.path)
        }
    }

    @Test
    fun theTwoEntriesTogetherDownloadBetween39And42Gb() {
        val total = byId(ModelIds.lfm3Omni).downloadBytes +
            byId(ModelIds.lfm3OmniVoice).downloadBytes

        assertTrue(total > 3.9e9)
        assertTrue(total < 4.2e9)
    }

    // group: whole catalogue

    @Test
    fun idsAreUnique() {
        val ids = defaultModelCatalog.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun everyIdNamedInRequiresExistsInTheCatalogue() {
        val ids = defaultModelCatalog.map { it.id }.toSet()
        for (spec in defaultModelCatalog) {
            for (required in spec.requires) {
                assertTrue(required in ids, "${spec.id} requires it")
            }
        }
    }
}
