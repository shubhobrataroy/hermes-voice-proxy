package dev.hermesvoice.voice

import dev.hermesvoice.chat.MessageOrigin
import dev.hermesvoice.connection.ConnectionController
import dev.hermesvoice.gateway.GatewayContext
import dev.hermesvoice.hermes.HermesHttpError
import dev.hermesvoice.hermes.HermesTimeout
import dev.hermesvoice.hermes.HermesUnauthorized
import dev.hermesvoice.hermes.HermesUnreachable
import dev.hermesvoice.models.ModelIds
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelRuntime
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.models.defaultModelCatalog
import dev.hermesvoice.settings.AppSettings
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.settings.VoiceRoutePreference
import dev.hermesvoice.testing.FakeConversation
import dev.hermesvoice.testing.FakeHermesApi
import dev.hermesvoice.testing.FakeModelManager
import dev.hermesvoice.models.ModelSpec
import dev.hermesvoice.testing.catalogWithTestVoice
import dev.hermesvoice.testing.TEST_VOICE_ID
import dev.hermesvoice.testing.FakePlatformServices
import dev.hermesvoice.testing.FakePlayer
import dev.hermesvoice.testing.FakeTts
import dev.hermesvoice.testing.MemoryApiKeyStore
import dev.hermesvoice.testing.MemorySettingsStore
import dev.hermesvoice.testing.ReplyFeed
import dev.hermesvoice.testing.ScriptedStt
import dev.hermesvoice.testing.nativeVoiceCaps
import dev.hermesvoice.voice.engines.SherpaBackend
import dev.hermesvoice.voice.engines.SynthesizedAudio
import dev.hermesvoice.voice.engines.UnsupportedSherpaBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private class ControllerRig(
    test: TestScope,
    initial: AppSettings = AppSettings(),
    installed: List<String> = emptyList(),
    micPermission: Boolean = true,
    canStartTurn: () -> Boolean = { true },
    sherpa: SherpaBackend = UnsupportedSherpaBackend,
    catalog: List<ModelSpec> = defaultModelCatalog,
) {
    val stt = ScriptedStt()
    val platform = FakePlatformServices(systemSpeechToText = stt, micPermission = micPermission, sherpa = sherpa)
    val manager = FakeModelManager(
        catalog,
        initial = installed.associateWith { ModelStatus(phase = ModelPhase.installed) },
    )
    val settings = SettingsController(initial, MemorySettingsStore(initial))
    val connection = ConnectionController(settings, MemoryApiKeyStore()) { FakeHermesApi(it, caps = nativeVoiceCaps) }
    val conversation = FakeConversation()
    val engines = VoiceEngines(platform, manager, test.backgroundScope, test.testScheduler.timeSource)
    val controller = VoiceSessionController(
        settings = settings,
        connection = connection,
        api = { null },
        conversation = conversation,
        engines = engines,
        manager = manager,
        setKeepAwake = platform::setKeepAwake,
        requestMicPermission = platform::requestMicPermission,
        scope = test.backgroundScope,
        timeSource = test.testScheduler.timeSource,
        platformName = "Android",
        canStartTurn = canStartTurn,
    )
    val state: VoiceSessionState get() = controller.state.value
}

class VoiceSessionControllerTest {
    @Test
    fun listeningStopsWhenTheAppLeavesTheScreen() = runTest {
        val r = ControllerRig(this, initial = AppSettings(handsFree = true))
        r.controller.screenShown()
        r.controller.talkPressed()
        runCurrent()
        assertEquals(VoicePhase.listening, r.state.phase)

        r.controller.screenHidden()
        runCurrent()
        assertEquals(VoicePhase.idle, r.state.phase)
        assertEquals(1, r.stt.listenCount)
        assertFalse(r.platform.keepAwake)
    }

    @Test
    fun listeningGoesOnWhileAReplacementScreenIsShown() = runTest {
        val r = ControllerRig(this)
        r.controller.screenShown()
        r.controller.talkPressed()
        runCurrent()

        // The new screen starts before the old one stops.
        r.controller.screenShown()
        r.controller.screenHidden()
        runCurrent()
        assertEquals(VoicePhase.listening, r.state.phase)
    }

    @Test
    fun handsFreeDoesNotListenAgainWhileTheAppIsHidden() = runTest {
        val r = ControllerRig(this, initial = AppSettings(handsFree = true))
        r.controller.screenShown()
        val reply = ReplyFeed()
        r.conversation.reply = reply.flow
        r.controller.talkPressed()
        runCurrent()
        r.stt.hear("hello")
        runCurrent()
        assertEquals(VoicePhase.thinking, r.state.phase)

        r.controller.screenHidden()
        runCurrent()
        assertEquals(VoicePhase.thinking, r.state.phase, "the reply on its way is kept")
        reply.add("Hi.")
        reply.close()
        runCurrent()
        assertEquals(VoicePhase.speaking, r.state.phase)
        (r.platform.systemTextToSpeech as FakeTts).finishSentence()
        runCurrent()
        assertEquals(VoicePhase.idle, r.state.phase)
        assertEquals(1, r.stt.listenCount)
    }

    @Test
    fun switchingDisablesMicrophoneAndReplayUntilTheBindingIsReady() = runTest {
        var ready = false
        val r = ControllerRig(this, canStartTurn = { ready })
        r.controller.talkPressed()
        r.controller.speakOnce("Previous profile")
        assertEquals(0, r.platform.micPermissionRequests)
        assertFalse(r.controller.isBusy)
        ready = true
        r.controller.talkPressed()
        assertTrue(r.controller.isBusy)
    }

    @Test
    fun switchingClearsTheOldVoiceTurnAndDropsLateRecognition() = runTest {
        val r = ControllerRig(this)
        r.controller.talkPressed()
        val previous = r.stt.current!!
        previous.trySend(SttPartial("Old partial"))
        runCurrent()
        assertEquals("Old partial", r.state.partialTranscript)
        r.controller.end()
        r.controller.onProfileSwitch()
        previous.trySend(SttFinal("Late result"))
        runCurrent()
        assertEquals(VoiceSessionState(), r.state)
        assertEquals(1, r.stt.listenCount)
    }

    @Test
    fun theSessionIsRebuiltWhenTheSelectedRecognitionModelChanges() = runTest {
        val r = ControllerRig(this, installed = listOf(ModelIds.moonshineTiny))
        r.controller.talkPressed()
        runCurrent()
        assertEquals(VoicePhase.listening, r.state.phase)
        assertEquals(1, r.stt.listenCount)
        val before = r.stt.cancelCount

        r.settings.update { it.copy(sttModelId = ModelIds.moonshineTiny) }
        runCurrent()
        // The old session was disposed (its microphone released) and the new one is idle.
        assertEquals(VoicePhase.idle, r.state.phase)
        assertTrue(r.stt.cancelCount > before)

        // The chosen model's engine is in use now, not the phone's recogniser.
        r.controller.talkPressed()
        runCurrent()
        assertEquals(1, r.stt.listenCount)
        assertTrue(r.state.error!!.startsWith("Could not load"))
    }

    @Test
    fun theSessionIsRebuiltWhenTheChosenModelBecomesInstalled() = runTest {
        val r = ControllerRig(this, initial = AppSettings(sttModelId = ModelIds.moonshineTiny))
        r.controller.talkPressed()
        runCurrent()
        assertEquals(VoicePhase.listening, r.state.phase)
        val before = r.stt.cancelCount

        // A model nobody chose installing changes nothing.
        r.manager.setStatus(ModelIds.kokoro, ModelStatus(phase = ModelPhase.installed))
        runCurrent()
        assertEquals(VoicePhase.listening, r.state.phase)

        r.manager.setStatus(ModelIds.moonshineTiny, ModelStatus(phase = ModelPhase.installed))
        runCurrent()
        assertEquals(VoicePhase.idle, r.state.phase)
        assertTrue(r.stt.cancelCount > before)
    }

    @Test
    fun theSessionIsRebuiltWhenTheChosenVoiceChanges() = runTest {
        val r = ControllerRig(this, installed = listOf(ModelIds.kokoro))
        r.controller.talkPressed()
        runCurrent()
        assertEquals(VoicePhase.listening, r.state.phase)

        r.settings.update { it.copy(ttsModelId = ModelIds.kokoro) }
        runCurrent()
        assertEquals(VoicePhase.idle, r.state.phase)
    }

    @Test
    fun theSessionIsNotRebuiltWhenUnrelatedSettingsChange() = runTest {
        val r = ControllerRig(this)
        r.controller.talkPressed()
        runCurrent()
        assertEquals(VoicePhase.listening, r.state.phase)
        val cancelsBefore = r.stt.cancelCount

        r.settings.update {
            it.copy(
                handsFree = false,
                narrateThinking = false,
                keepScreenAwake = true,
                spokenLanguage = "bn-BD",
                rewriteReplies = false,
                interruptBySpeaking = false,
            )
        }
        runCurrent()
        assertEquals(VoicePhase.listening, r.state.phase)
        assertEquals(cancelsBefore, r.stt.cancelCount)
        assertEquals(1, r.stt.listenCount)
    }

    @Test
    fun keepAwakeFollowsActiveAndTheKeepScreenAwakeSetting() = runTest {
        val r = ControllerRig(this, initial = AppSettings(keepScreenAwake = true))
        assertTrue(r.platform.keepAwakeCalls.isEmpty())

        r.controller.talkPressed()
        runCurrent()
        assertEquals(listOf(true), r.platform.keepAwakeCalls)

        r.controller.end()
        runCurrent()
        assertEquals(listOf(true, false), r.platform.keepAwakeCalls)
    }

    @Test
    fun keepAwakeStaysOffWhenTheSettingIsOff() = runTest {
        val r = ControllerRig(this, initial = AppSettings(keepScreenAwake = false))
        r.controller.talkPressed()
        runCurrent()
        assertEquals(VoicePhase.listening, r.state.phase)
        r.controller.end()
        runCurrent()
        assertTrue(r.platform.keepAwakeCalls.isEmpty())
    }

    @Test
    fun keepAwakeIsReleasedWhenTheSessionIsRebuilt() = runTest {
        val r = ControllerRig(this, initial = AppSettings(keepScreenAwake = true), installed = listOf(ModelIds.moonshineTiny))
        r.controller.talkPressed()
        runCurrent()
        assertEquals(listOf(true), r.platform.keepAwakeCalls)
        r.settings.update { it.copy(sttModelId = ModelIds.moonshineTiny) }
        runCurrent()
        assertEquals(listOf(true, false), r.platform.keepAwakeCalls)
    }

    @Test
    fun aTextOnlyRouteSaysSoAndDoesNotStart() = runTest {
        val r = ControllerRig(this, initial = AppSettings(voiceRoute = VoiceRoutePreference.hermes))
        assertFalse(r.controller.voiceAvailable)
        assertEquals(ActiveVoiceRoute.textOnly, r.controller.activeRoute.value)
        r.controller.talkPressed()
        runCurrent()
        assertEquals(
            "This server has no voice model. Use the Chat tab, or change the voice route in Settings.",
            r.state.error,
        )
        assertEquals(VoicePhase.idle, r.state.phase)
        assertEquals(0, r.platform.micPermissionRequests)
        assertEquals(0, r.stt.listenCount)
    }

    @Test
    fun hermesNativeVoiceIsNotSupportedYet() = runTest {
        val r = ControllerRig(this)
        assertTrue(r.connection.connect("http://192.168.1.10:8642", ""))
        runCurrent()
        assertEquals(ActiveVoiceRoute.hermesNative, r.controller.activeRoute.value)
        assertFalse(r.controller.voiceAvailable)
        r.controller.talkPressed()
        runCurrent()
        assertEquals(
            "Hermes native voice is not supported by this build yet. Choose \"Always on-device\" in Settings.",
            r.state.error,
        )
        assertEquals(0, r.stt.listenCount)

        r.settings.update { it.copy(voiceRoute = VoiceRoutePreference.onDevice) }
        runCurrent()
        assertTrue(r.controller.voiceAvailable)
    }

    @Test
    fun aDeniedMicrophoneSetsThePermissionMessageAndDoesNotStart() = runTest {
        val r = ControllerRig(this, micPermission = false)
        r.controller.talkPressed()
        runCurrent()
        assertEquals("Microphone permission is needed to listen.", r.state.error)
        assertEquals(VoicePhase.idle, r.state.phase)
        assertEquals(1, r.platform.micPermissionRequests)
        assertEquals(0, r.stt.listenCount)

        // Granted later: it starts, and the message is cleared.
        r.platform.micPermission = true
        r.controller.talkPressed()
        runCurrent()
        assertEquals(VoicePhase.listening, r.state.phase)
        assertNull(r.state.error)
        assertEquals(2, r.platform.micPermissionRequests)
    }

    @Test
    fun theMicrophoneIsOnlyRequestedWhenStartingFromIdle() = runTest {
        val r = ControllerRig(this)
        r.controller.talkPressed()
        runCurrent()
        assertEquals(1, r.platform.micPermissionRequests)
        r.controller.talkPressed()
        runCurrent()
        assertEquals(1, r.platform.micPermissionRequests)
    }

    @Test
    fun toggleMuteMutesAndUnmutes() = runTest {
        val r = ControllerRig(this)
        r.controller.toggleMute()
        runCurrent()
        assertTrue(r.state.muted)
        r.controller.toggleMute()
        runCurrent()
        assertFalse(r.state.muted)
    }

    /** Like the sherpa backend: one voice at a time, replaced by every load. */
    private class OneVoiceBackend : SherpaBackend by UnsupportedSherpaBackend {
        private var loaded = ""
        val spokenWith = mutableListOf<String>()

        override suspend fun loadTts(runtime: ModelRuntime, dir: String, params: Map<String, Any>) {
            loaded = dir
        }

        override suspend fun synthesize(text: String, speed: Double): SynthesizedAudio {
            spokenWith.add(loaded)
            return SynthesizedAudio(FloatArray(100), 22050)
        }
    }

    @Test
    fun theVoiceInUseIsLoadedAgainAfterAnotherVoiceWasPreviewed() = runTest {
        val backend = OneVoiceBackend()
        val r = ControllerRig(
            this,
            initial = AppSettings(ttsModelId = TEST_VOICE_ID),
            installed = listOf(TEST_VOICE_ID, ModelIds.kokoro),
            sherpa = backend,
            catalog = catalogWithTestVoice,
        )
        for (id in listOf(TEST_VOICE_ID, ModelIds.kokoro, TEST_VOICE_ID)) {
            r.controller.preview.play(VoicePick(id))
            runCurrent()
            (r.platform.pcmPlayer as FakePlayer).finish()
            runCurrent()
        }
        assertEquals(
            listOf(TEST_VOICE_ID, ModelIds.kokoro, TEST_VOICE_ID).map { "/fake/$it" },
            backend.spokenWith,
        )
    }

    @Test
    fun noPreviewStartsWhileASessionRuns() = runTest {
        val r = ControllerRig(this)
        r.controller.talkPressed()
        runCurrent()
        r.controller.preview.play(VoicePick(null))
        runCurrent()
        assertNull(r.controller.preview.state.value.playing)
        assertTrue((r.platform.systemTextToSpeech as FakeTts).spoken.isEmpty())
    }

    @Test
    fun speakOnceSpeaksThroughTheSystemVoiceAndEndsIdle() = runTest {
        val r = ControllerRig(this)
        val tts = r.platform.systemTextToSpeech as FakeTts
        val job = backgroundScope.launch { r.controller.speakOnce("Hello there.", messageId = "reply") }
        runCurrent()
        assertEquals(VoicePhase.speaking, r.state.phase)
        assertEquals("reply", r.state.replayingMessageId)
        tts.finishSentence()
        runCurrent()
        assertTrue(job.isCompleted)
        assertEquals(listOf("Hello there."), tts.spoken)
        assertEquals(VoicePhase.idle, r.state.phase)
        assertNull(r.state.replayingMessageId)
    }

    @Test
    fun aTextTurnIsSentWithoutTheMicrophone() = runTest {
        // Hands-free off: with it on, the session would listen for the next turn afterwards.
        val r = ControllerRig(this, initial = AppSettings(handsFree = false), micPermission = false)
        r.controller.startTextTurn("What can you do?")
        runCurrent()
        assertEquals(listOf("What can you do?" to MessageOrigin.spoken), r.conversation.sent)
        assertEquals("What can you do?", r.state.lastUserText)
        assertEquals(0, r.platform.micPermissionRequests)
        assertEquals(0, r.stt.listenCount)
    }

    @Test
    fun phoneOnlyKeepsTheRouteOnThePhone() = runTest {
        val r = ControllerRig(
            this,
            initial = AppSettings(
                voiceRoute = VoiceRoutePreference.hermes,
                serverMode = dev.hermesvoice.settings.ServerMode.phoneOnly,
            ),
        )
        assertTrue(r.controller.voiceAvailable)
        assertEquals(ActiveVoiceRoute.onDevice, r.controller.activeRoute.value)
    }

    @Test
    fun gatewayContextDescribesTheEnginesAndSwitchesInUse() = runTest {
        val r = ControllerRig(
            this,
            initial = AppSettings(spokenLanguage = "bn-BD", handsFree = false),
            installed = listOf(ModelIds.gemmaE2b),
        )
        val ctx = r.controller.gatewayContext(MessageOrigin.spoken)
        assertEquals("Android", ctx.platform)
        val input = ctx.input as GatewayContext.Input.Spoken
        assertEquals(r.stt.id, input.recognizerId)
        assertEquals("bn-BD", input.language)
        val output = ctx.output as GatewayContext.Output.Spoken
        assertNotNull(output.rewriter)
        assertTrue(output.narration)
        assertFalse(output.handsFree)

        r.settings.update { it.copy(rewriteReplies = false, narrateThinking = false) }
        val off = r.controller.gatewayContext(MessageOrigin.spoken).output as GatewayContext.Output.Spoken
        assertNull(off.rewriter)
        assertFalse(off.narration)

        val typed = r.controller.gatewayContext(MessageOrigin.typed)
        assertEquals(GatewayContext.Input.Typed, typed.input)
        assertEquals(GatewayContext.Output.Screen, typed.output)

        val choice = r.controller.gatewayContext(MessageOrigin.choice)
        assertEquals("choice", choice.metadata()["input_mode"])
        assertEquals(GatewayContext.Output.Screen, choice.output)
        assertTrue("tapped a choice" in choice.systemNote())
    }

    @Test
    fun theCompanionIsCreatedOncePerSelectionAndDisposedWhenItChanges() = runTest {
        val r = ControllerRig(this, installed = listOf(ModelIds.gemmaE2b))
        val first = r.controller.currentCompanion()
        assertNotNull(first)
        assertSame(first, r.controller.currentCompanion())

        r.settings.update { it.copy(rewriteReplies = false) }
        assertNull(r.controller.currentCompanion())

        r.settings.update { it.copy(rewriteReplies = true) }
        val second = r.controller.currentCompanion()
        assertNotNull(second)
        assertNotSame(first, second)
        assertSame(second, r.controller.currentCompanion())
    }

    @Test
    fun withoutAnInstalledModelThereIsNoCompanion() = runTest {
        val r = ControllerRig(this)
        assertNull(r.controller.currentCompanion())
    }

    @Test
    fun lfm3HelpersFollowTheInstalledParts() = runTest {
        val none = ControllerRig(this)
        assertFalse(none.controller.lfm3VoiceReady())
        assertNull(none.controller.lfm3SpeedRtf())
        assertNull(none.controller.lfm3FirstSoundMs())
        val failure = assertFailsWith<IllegalStateException> { none.controller.lfm3Benchmark() }
        assertEquals("LFM3 Omni is not fully downloaded.", failure.message)

        val both = ControllerRig(this, installed = listOf(ModelIds.lfm3Omni, ModelIds.lfm3OmniVoice))
        assertTrue(both.controller.lfm3VoiceReady())
    }

    @Test
    fun disposeReleasesTheScreenWakeAndStopsWatching() = runTest {
        val r = ControllerRig(this, initial = AppSettings(keepScreenAwake = true), installed = listOf(ModelIds.moonshineTiny))
        r.controller.talkPressed()
        runCurrent()
        val before = r.stt.cancelCount
        r.controller.dispose()
        runCurrent()
        assertEquals(listOf(true, false), r.platform.keepAwakeCalls)
        assertTrue(r.stt.cancelCount > before)

        // Nothing rebuilds after dispose.
        r.settings.update { it.copy(sttModelId = ModelIds.moonshineTiny) }
        runCurrent()
        assertEquals(listOf(true, false), r.platform.keepAwakeCalls)
    }
}

class DescribeVoiceErrorTest {
    @Test
    fun speechEngineErrorsKeepTheirMessage() {
        assertEquals("no voice", describeVoiceError(SpeechEngineException("no voice")))
    }

    @Test
    fun hermesErrorsAreWordedForTheUser() {
        assertEquals(
            "Hermes rejected the API key. Check it on the Connect screen.",
            describeVoiceError(HermesUnauthorized()),
        )
        assertEquals(
            "Could not reach Hermes. Check the server and your network.",
            describeVoiceError(HermesUnreachable()),
        )
        assertEquals("Hermes stopped responding.", describeVoiceError(HermesTimeout()))
        assertEquals("HTTP 500 it is", describeVoiceError(HermesHttpError(500, "HTTP 500 it is")))
    }

    @Test
    fun aStateErrorKeepsItsMessageAndAnythingElseIsWrapped() {
        assertEquals("Could not answer that on the phone.", describeVoiceError(IllegalStateException("Could not answer that on the phone.")))
        assertEquals("Something went wrong: ${RuntimeException("x")}", describeVoiceError(RuntimeException("x")))
    }
}
