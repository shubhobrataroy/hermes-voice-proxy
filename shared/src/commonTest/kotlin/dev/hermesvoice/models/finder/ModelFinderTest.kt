package dev.hermesvoice.models.finder

import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.models.defaultModelCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val GB = 1_000_000_000L

/** A OnePlus 11-class phone: 16 GB of memory, as the system reports it. */
private val bigPhone = DeviceProfile("OnePlus CPH2447", memoryBytes = 15_300_000_000L, chip = "SM8550", accelerator = "GPU + NPU")
private val midPhone = DeviceProfile("Mid", memoryBytes = 7_600_000_000L)
private val smallPhone = DeviceProfile("Small", memoryBytes = 3_700_000_000L)

private fun find(
    answers: FinderAnswers = FinderAnswers(),
    device: DeviceProfile = bigPhone,
    statuses: Map<String, ModelStatus> = emptyMap(),
    free: Long? = 100 * GB,
    runsModels: Boolean = true,
) = findModels(answers, device, defaultModelCatalog, statuses, free, runsModels) { "${it / 1_000_000} MB" }

class ModelFinderTest {
    @Test
    fun languagesPickedElsewhereReplaceTheDefaultEnglish() {
        val seeded = FinderAnswers(voicePicks = mapOf("en" to "kokoro", "hi" to "phone")).withLanguages(listOf("bn", "en", "bn"))
        assertEquals(listOf("en", "bn"), seeded.languages)
        assertEquals(mapOf("en" to "kokoro"), seeded.voicePicks)
        assertEquals(FinderAnswers(), FinderAnswers().withLanguages(emptyList()))
    }

    @Test
    fun memoryShowsAsTheSizeThePhoneIsSoldAs() {
        assertEquals(16, nominalMemoryGb(15_300_000_000L))
        assertEquals(12, nominalMemoryGb(11_400_000_000L))
        assertEquals(8, nominalMemoryGb(7_600_000_000L))
        assertEquals(4, nominalMemoryGb(3_700_000_000L))
    }

    @Test
    fun memoryDecidesWhichSizesThePhoneRuns() {
        assertEquals(DeviceTier.large, tierFor(bigPhone.memoryBytes))
        assertEquals(DeviceTier.medium, tierFor(midPhone.memoryBytes))
        assertEquals(DeviceTier.small, tierFor(smallPhone.memoryBytes))
        assertNull(tierFor(null))
    }

    @Test
    fun lfm3IsOfferedWithItsVoicePart() {
        val lfm3 = candidates(defaultModelCatalog).single { it.id == ModelIds.lfm3Omni }
        assertEquals(listOf(ModelIds.lfm3Omni, ModelIds.lfm3OmniVoice), lfm3.parts.map { it.id })
        assertEquals(ModelIds.lfm3OmniVoice, lfm3.voice?.id)
        assertEquals(DeviceTier.large, lfm3.tier)
    }

    @Test
    fun banglaPicksGemmaAndRulesOutTheEnglishOnlyModels() {
        val r = find(FinderAnswers(languages = listOf("en", "bn")))
        assertEquals(ModelIds.gemmaE2b, r.best?.candidate?.id)
        assertTrue("Understands English and Bangla" in r.best!!.reasons)
        assertTrue("Fits in the 3 GB you set aside" in r.best!!.reasons)
        val misfits = r.others.associate { it.candidate.id to it.misfit }
        assertEquals("Not a fit · English only", misfits[ModelIds.moonshineTiny])
        assertEquals("Not a fit · English only", misfits[ModelIds.lfm3Omni])
    }

    @Test
    fun englishAndFastRepliesPickTheSmallRecogniser() {
        val r = find(FinderAnswers(priority = Priority.fast, uses = setOf(UseCase.talk)))
        assertEquals(ModelIds.moonshineTiny, r.best?.candidate?.id)
    }

    @Test
    fun aSpaceLimitKeepsBigModelsOut() {
        val r = find(FinderAnswers(space = SpaceLimit.under500mb, languages = listOf("en")))
        assertEquals(ModelIds.moonshineTiny, r.best?.candidate?.id)
        val gemma = r.others.single { it.candidate.id == ModelIds.gemmaE2b }
        assertTrue(gemma.misfit!!.contains("more than the 500 MB you set"))
    }

    @Test
    fun noLimitOnABigPhoneLetsLfm3Fit() {
        val r = find(FinderAnswers(space = SpaceLimit.noLimit, languages = listOf("en")))
        val lfm3 = (listOfNotNull(r.best) + r.others).single { it.candidate.id == ModelIds.lfm3Omni }
        assertTrue(lfm3.fits)
    }

    @Test
    fun aMidPhoneCannotRunTheLargeModel() {
        val r = find(FinderAnswers(space = SpaceLimit.noLimit, languages = listOf("en")), device = midPhone)
        val lfm3 = (listOfNotNull(r.best) + r.others).single { it.candidate.id == ModelIds.lfm3Omni }
        assertEquals("Not a fit · needs a phone with more memory", lfm3.misfit)
    }

    @Test
    fun memorySetByHandWinsOverWhatWasRead() {
        val r = find(
            FinderAnswers(space = SpaceLimit.noLimit, languages = listOf("en"), memoryOverride = 16 * GB),
            device = midPhone,
        )
        val lfm3 = (listOfNotNull(r.best) + r.others).single { it.candidate.id == ModelIds.lfm3Omni }
        assertTrue(lfm3.fits)
    }

    @Test
    fun tooLittleFreeSpaceIsAReason() {
        val r = find(FinderAnswers(languages = listOf("en", "bn")), free = 1 * GB)
        assertNull(r.best)
        val gemma = r.others.single { it.candidate.id == ModelIds.gemmaE2b }
        assertTrue(gemma.misfit!!.contains("free"))
    }

    @Test
    fun anInstalledModelNeedsNoDownloadAndIgnoresTheSpaceLimit() {
        val installed = mapOf(ModelIds.gemmaE2b to ModelStatus(phase = ModelPhase.installed))
        val r = find(FinderAnswers(space = SpaceLimit.under500mb, languages = listOf("bn")), statuses = installed)
        val best = assertNotNull(r.best)
        assertEquals(ModelIds.gemmaE2b, best.candidate.id)
        assertTrue(best.installed)
        assertEquals(0L, best.toDownload)
        assertTrue("Already on this phone" in best.reasons)
    }

    @Test
    fun nothingFitsWhereModelsCannotRun() {
        val r = find(runsModels = false)
        assertNull(r.best)
        assertTrue(r.others.all { !it.fits })
    }

    @Test
    fun eachLanguageGetsAVoice() {
        val r = find(FinderAnswers(languages = listOf("en", "bn")))
        val en = r.voices.single { it.language == "English" }
        assertEquals("Kokoro", en.voiceName)
        assertTrue(en.neural)
        val bn = r.voices.single { it.language == "Bangla" }
        assertEquals("Phone voice", bn.voiceName)
        assertEquals("Built in", bn.state)
        assertFalse(bn.neural)
    }

    @Test
    fun anInstalledVoiceIsMarkedSo() {
        val r = find(statuses = mapOf(ModelIds.kokoro to ModelStatus(phase = ModelPhase.installed)))
        assertEquals("Installed", r.voices.single().state)
    }

    @Test
    fun translatingWithoutAWritingModelIsACaveat() {
        val r = find(FinderAnswers(priority = Priority.fast, uses = setOf(UseCase.translate)))
        val moonshine = (listOfNotNull(r.best) + r.others).single { it.candidate.id == ModelIds.moonshineTiny }
        assertTrue("Can't translate on the phone" in moonshine.caveats)
    }

    @Test
    fun basedOnSaysWhatWasAsked() {
        val r = find(FinderAnswers(languages = listOf("en", "bn")))
        assertEquals(listOf("Balanced", "Up to 3 GB", "Voice + chat", "English, Bangla"), r.basedOn)
    }

    @Test
    fun theLanguageNoteNamesWhatIsRuledOut() {
        assertNull(languageNote(listOf("en"), defaultModelCatalog))
        assertEquals(
            "Bangla rules out English-only models like Moonshine Tiny and LFM3 Omni 2B.",
            languageNote(listOf("en", "bn"), defaultModelCatalog),
        )
    }
}
