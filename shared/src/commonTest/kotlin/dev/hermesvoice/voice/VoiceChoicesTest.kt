package dev.hermesvoice.voice

import dev.hermesvoice.hermes.HermesCapabilities
import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.models.defaultModelCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceChoicesTest {
    private val catalog = defaultModelCatalog
    private val done = ModelStatus(phase = ModelPhase.installed)

    private fun option(statuses: Map<String, ModelStatus>, tts: String?, id: String?) =
        voiceOptions(catalog, statuses, tts).single { it.spec?.id == id }

    @Test
    fun listsEveryVoiceThenThePhoneVoice() {
        val ids = voiceOptions(catalog, emptyMap(), null).map { it.spec?.id }
        assertEquals(listOf(ModelIds.piperLessac, ModelIds.kokoro, ModelIds.lfm3OmniVoice, null), ids)
    }

    @Test
    fun phoneVoiceIsInUseWhenNothingIsChosenOrTheChoiceIsNotInstalled() {
        assertEquals(VoiceOptionState.inUse, option(emptyMap(), null, null).state)
        assertEquals(VoiceOptionState.inUse, option(emptyMap(), ModelIds.kokoro, null).state)
        assertEquals(VoiceOptionState.get, option(emptyMap(), ModelIds.kokoro, ModelIds.kokoro).state)
        assertEquals(PHONE_VOICE_NAME, effectiveVoiceName(catalog, emptyMap(), ModelIds.kokoro))
    }

    @Test
    fun installedVoicesAreInUseOrUse() {
        val statuses = mapOf(ModelIds.piperLessac to done, ModelIds.kokoro to done)
        assertEquals(VoiceOptionState.inUse, option(statuses, ModelIds.piperLessac, ModelIds.piperLessac).state)
        assertEquals(VoiceOptionState.use, option(statuses, ModelIds.piperLessac, ModelIds.kokoro).state)
        assertEquals(VoiceOptionState.use, option(statuses, ModelIds.piperLessac, null).state)
        assertEquals("Piper · Lessac", effectiveVoiceName(catalog, statuses, ModelIds.piperLessac))
    }

    @Test
    fun onlyPiperIsRecommended() {
        val recommended = voiceOptions(catalog, emptyMap(), null).filter { it.recommended }
        assertEquals(listOf(ModelIds.piperLessac), recommended.map { it.spec?.id })
    }

    @Test
    fun lfm3VoiceNeedsTheBaseModel() {
        val voiceOnly = mapOf(ModelIds.lfm3OmniVoice to done)
        val o = option(voiceOnly, ModelIds.lfm3OmniVoice, ModelIds.lfm3OmniVoice)
        assertEquals(VoiceOptionState.get, o.state)
        assertTrue(o.installed)
        assertEquals(listOf(ModelIds.lfm3Omni), o.missing.map { it.id })
        // Chosen but unusable: the phone voice speaks.
        assertNull(effectiveVoiceId(catalog, voiceOnly, ModelIds.lfm3OmniVoice))
        val both = voiceOnly + (ModelIds.lfm3Omni to done)
        assertEquals(VoiceOptionState.inUse, option(both, ModelIds.lfm3OmniVoice, ModelIds.lfm3OmniVoice).state)
    }

    @Test
    fun aDownloadInFlightIsBusyIncludingTheModelItNeeds() {
        val downloading = ModelStatus(phase = ModelPhase.downloading, receivedBytes = 1, totalBytes = 2)
        val own = option(mapOf(ModelIds.kokoro to downloading), null, ModelIds.kokoro)
        assertEquals(VoiceOptionState.busy, own.state)
        assertEquals(downloading, own.busyStatus)
        val base = option(
            mapOf(ModelIds.lfm3OmniVoice to done, ModelIds.lfm3Omni to downloading),
            null,
            ModelIds.lfm3OmniVoice,
        )
        assertEquals(VoiceOptionState.busy, base.state)
        val paused = option(mapOf(ModelIds.kokoro to ModelStatus(phase = ModelPhase.paused)), null, ModelIds.kokoro)
        assertEquals(VoiceOptionState.get, paused.state)
    }

    @Test
    fun serverVoiceStatusFollowsTheProbe() {
        fun caps(voice: Boolean) = HermesCapabilities(
            audioApi = voice,
            realtimeVoice = false,
            chatStreaming = true,
            runStop = true,
            runSteer = true,
        )
        assertEquals(ServerVoiceStatus.notConnected, serverVoiceStatus(null))
        assertEquals(ServerVoiceStatus.notOffered, serverVoiceStatus(caps(false)))
        assertEquals(ServerVoiceStatus.notSupported, serverVoiceStatus(caps(true)))
    }
}
