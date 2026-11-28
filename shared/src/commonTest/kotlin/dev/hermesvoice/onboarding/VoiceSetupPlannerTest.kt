package dev.hermesvoice.onboarding

import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.models.defaultModelCatalog
import dev.hermesvoice.models.finder.DeviceProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val GB = 1_000_000_000L
private val bigPhone = DeviceProfile("OnePlus CPH2447", memoryBytes = 15_300_000_000L, chip = "SM8550")
private val smallPhone = DeviceProfile("Small", memoryBytes = 3_700_000_000L)

private fun plan(
    languages: List<String>,
    device: DeviceProfile = bigPhone,
    statuses: Map<String, ModelStatus> = emptyMap(),
    runsModels: Boolean = true,
    phoneOnly: Boolean = false,
    free: Long? = 100 * GB,
) = planVoiceSetup(languages, device, defaultModelCatalog, statuses, free, runsModels, phoneOnly) { "${it / 1_000_000} MB" }

class VoiceSetupPlannerTest {
    @Test
    fun englishAndBanglaGetGemmaPiperAndThePhoneVoiceForBangla() {
        val p = plan(listOf("en", "bn"))
        assertEquals(ModelIds.gemmaE2b, p.recogniser?.id)
        assertTrue(p.recogniserThinks)
        assertEquals(listOf("en", "bn"), p.voices.map { it.code })
        assertEquals(ModelIds.piperLessac, p.voices[0].voice?.id)
        // No downloaded voice reads Bangla: the phone speaks it.
        assertNull(p.voices[1].voice)
        assertEquals(ModelIds.piperLessac, p.ttsModelId)
        assertEquals(setOf(ModelIds.gemmaE2b, ModelIds.piperLessac), p.toDownload.map { it.id }.toSet())
        // Sizes come from the catalogue, not from the design.
        val catalogBytes = defaultModelCatalog.filter { it.id in setOf(ModelIds.gemmaE2b, ModelIds.piperLessac) }.sumOf { it.downloadBytes }
        assertEquals(catalogBytes, p.downloadBytes)
    }

    @Test
    fun englishIsPutFirstWhateverOrderTheChipsWereTapped() {
        assertEquals(listOf("en", "bn"), plan(listOf("bn", "en")).answers.languages)
    }

    @Test
    fun banglaAloneStillListensWithGemmaAndSpeaksWithThePhone() {
        val p = plan(listOf("bn"))
        assertEquals(ModelIds.gemmaE2b, p.recogniser?.id)
        assertNull(p.voices.single().voice)
        assertNull(p.ttsModelId)
        assertEquals(listOf(ModelIds.gemmaE2b), p.toDownload.map { it.id })
    }

    @Test
    fun installedModelsAreNotDownloadedAgain() {
        val installed = mapOf(
            ModelIds.gemmaE2b to ModelStatus(ModelPhase.installed),
            ModelIds.piperLessac to ModelStatus(ModelPhase.installed),
        )
        val p = plan(listOf("en", "bn"), statuses = installed)
        assertEquals(0L, p.downloadBytes)
        assertTrue(p.voices[0].installed)
    }

    @Test
    fun withoutModelSupportThePhoneDoesEverything() {
        val p = plan(listOf("en", "bn"), runsModels = false)
        assertFalse(p.runsModels)
        assertNull(p.recogniser)
        assertTrue(p.voices.all { it.voice == null })
        assertEquals(0L, p.downloadBytes)
    }

    @Test
    fun phoneOnlyAsksForAnOfflinePlan() {
        val p = plan(listOf("en"), phoneOnly = true)
        assertTrue(p.answers.offlineOnly)
        assertTrue(p.recogniser != null)
    }

    @Test
    fun aSmallPhoneGetsWhatTheFinderSaysFitsIt() {
        val p = plan(listOf("en"), device = smallPhone)
        // Whatever the finder ranks first for this phone; never a model it marks as a misfit.
        assertTrue(p.match == null || p.match!!.fits)
    }

    @Test
    fun tooLittleStorageFallsBackToThePhone() {
        val p = plan(listOf("en", "bn"), free = 50_000_000L)
        assertTrue(p.match == null || p.match!!.fits)
        assertTrue(p.recogniser?.id != ModelIds.gemmaE2b)
    }
}
