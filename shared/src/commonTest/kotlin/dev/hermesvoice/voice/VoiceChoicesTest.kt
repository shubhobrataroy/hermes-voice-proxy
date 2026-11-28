package dev.hermesvoice.voice

import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.models.defaultModelCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class VoiceChoicesTest {
    private val catalog = defaultModelCatalog
    private val done = ModelStatus(phase = ModelPhase.installed)

    @Test
    fun thePhoneVoiceSpeaksWhenNothingIsChosenOrTheChoiceIsNotInstalled() {
        assertNull(effectiveVoiceId(catalog, emptyMap(), null))
        assertNull(effectiveVoiceId(catalog, emptyMap(), ModelIds.kokoro))
        assertNull(effectiveVoiceId(catalog, emptyMap(), "gone-from-the-catalogue"))
        assertEquals(PHONE_VOICE_NAME, effectiveVoiceName(catalog, emptyMap(), ModelIds.kokoro))
    }

    @Test
    fun anInstalledChoiceSpeaks() {
        val statuses = mapOf(ModelIds.piperLessac to done)
        assertEquals(ModelIds.piperLessac, effectiveVoiceId(catalog, statuses, ModelIds.piperLessac))
        assertEquals("Piper · Lessac", effectiveVoiceName(catalog, statuses, ModelIds.piperLessac))
    }

    @Test
    fun lfm3VoiceNeedsTheBaseModel() {
        val voiceOnly = mapOf(ModelIds.lfm3OmniVoice to done)
        assertNull(effectiveVoiceId(catalog, voiceOnly, ModelIds.lfm3OmniVoice))
        val both = voiceOnly + (ModelIds.lfm3Omni to done)
        assertEquals(ModelIds.lfm3OmniVoice, effectiveVoiceId(catalog, both, ModelIds.lfm3OmniVoice))
    }
}
