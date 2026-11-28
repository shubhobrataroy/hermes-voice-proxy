package dev.hermesvoice.models.finder

import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.models.defaultModelCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun choices(
    answers: FinderAnswers = FinderAnswers(),
    statuses: Map<String, ModelStatus> = emptyMap(),
    runsModels: Boolean = true,
) = voiceChoices(answers, defaultModelCatalog, statuses, runsModels) { "${it / 1_000_000} MB" }

class VoiceChoicesTest {
    @Test
    fun quickPicksPiperAndNaturalPicksKokoro() {
        assertEquals(ModelIds.piperLessac, choices().single().chosen.id)
        val natural = choices(FinderAnswers(voicePriority = VoicePriority.natural)).single()
        assertEquals(ModelIds.kokoro, natural.chosen.id)
        assertTrue(natural.bestForPriority)
    }

    @Test
    fun smallPicksTheSmallestDownload() {
        val small = choices(FinderAnswers(voicePriority = VoicePriority.small)).single()
        assertEquals(ModelIds.piperLessac, small.chosen.id)
    }

    @Test
    fun lfm3VoiceCountsItsModelAndIsOverATightBudget() {
        val en = choices(FinderAnswers(space = SpaceLimit.upTo3gb)).single()
        val lfm3 = en.others.single { it.id == ModelIds.lfm3OmniVoice }
        assertTrue(lfm3.overBudget)
        assertTrue("model" in lfm3.caption, lfm3.caption)
        val roomy = choices(FinderAnswers(space = SpaceLimit.noLimit)).single()
        assertFalse(roomy.others.single { it.id == ModelIds.lfm3OmniVoice }.overBudget)
    }

    @Test
    fun aHandPickWinsUnlessItIsOverBudget() {
        val picked = choices(FinderAnswers(voicePicks = mapOf("en" to ModelIds.kokoro))).single()
        assertEquals(ModelIds.kokoro, picked.chosen.id)
        assertFalse(picked.bestForPriority)
        val tooBig = choices(
            FinderAnswers(space = SpaceLimit.under500mb, voicePicks = mapOf("en" to ModelIds.lfm3OmniVoice)),
        ).single()
        assertEquals(ModelIds.piperLessac, tooBig.chosen.id)
    }

    @Test
    fun banglaHasOnlyThePhoneVoice() {
        val bn = choices(FinderAnswers(languages = listOf("en", "bn"))).single { it.code == "bn" }
        assertNull(bn.chosen.id)
        assertTrue(bn.others.isEmpty())
        assertFalse(bn.bestForPriority)
    }

    @Test
    fun withoutOnDeviceModelsEveryLanguageGetsThePhoneVoice() {
        val en = choices(runsModels = false).single()
        assertNull(en.chosen.id)
    }

    @Test
    fun theResultsSpeakWithTheChosenVoice() {
        val result = findModels(
            FinderAnswers(voicePriority = VoicePriority.natural),
            DeviceProfile("Phone", memoryBytes = 15_300_000_000L),
            defaultModelCatalog,
            mapOf(ModelIds.kokoro to ModelStatus(phase = ModelPhase.installed)),
            100_000_000_000L,
            true,
        ) { "${it / 1_000_000} MB" }
        // The best match may bring its own voice (LFM3); otherwise Kokoro speaks English.
        val plan = result.voices.single()
        if (result.best?.candidate?.voice == null) {
            assertEquals(ModelIds.kokoro, plan.voiceId)
            assertEquals("Installed", plan.state)
        } else {
            assertEquals(result.best?.candidate?.voice?.id, plan.voiceId)
        }
    }

    @Test
    fun anInstalledVoiceStillCountsTheModelItNeeds() {
        val en = choices(statuses = mapOf(ModelIds.lfm3OmniVoice to ModelStatus(phase = ModelPhase.installed))).single()
        val lfm3 = (en.others + en.chosen).single { it.id == ModelIds.lfm3OmniVoice }
        assertFalse(lfm3.installed)
        assertTrue(lfm3.toDownload > 0)
    }

    @Test
    fun aHandPickReplacesTheVoiceAMatchBrings() {
        val lfm3 = candidates(defaultModelCatalog).single { it.voice?.id == ModelIds.lfm3OmniVoice }
        val own = FinderAnswers()
        assertEquals(ModelIds.lfm3OmniVoice, voiceIdToUse(own, voicePlans(own, lfm3, choices(own))))
        val piper = FinderAnswers(voicePicks = mapOf("en" to ModelIds.piperLessac))
        assertEquals(ModelIds.piperLessac, voiceIdToUse(piper, voicePlans(piper, lfm3, choices(piper))))
    }

    @Test
    fun pickingThePhoneVoiceByHandMeansNoDownloadedVoice() {
        val answers = FinderAnswers(
            languages = listOf("en", "bn"),
            voicePicks = mapOf("en" to voicePickKey(choices().single().others.last())),
        )
        assertNull(voiceIdToUse(answers, voicePlans(answers, null, choices(answers))))
    }

    @Test
    fun aLanguageWithOnlyThePhoneVoiceDoesNotDecide() {
        val answers = FinderAnswers(languages = listOf("bn", "en"))
        assertEquals(ModelIds.piperLessac, voiceIdToUse(answers, voicePlans(answers, null, choices(answers))))
    }
}
