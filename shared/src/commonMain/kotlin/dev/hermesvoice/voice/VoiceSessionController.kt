package dev.hermesvoice.voice

import dev.hermesvoice.chat.ConversationActions
import dev.hermesvoice.chat.MessageOrigin
import dev.hermesvoice.connection.ConnectionController
import dev.hermesvoice.gateway.GatewayContext
import dev.hermesvoice.hermes.HermesApi
import dev.hermesvoice.hermes.HermesException
import dev.hermesvoice.hermes.HermesTimeout
import dev.hermesvoice.hermes.HermesUnauthorized
import dev.hermesvoice.hermes.HermesUnreachable
import dev.hermesvoice.models.ModelManager
import dev.hermesvoice.models.ModelRuntime
import dev.hermesvoice.settings.SettingsController
import dev.hermesvoice.voice.companion.CompanionModel
import dev.hermesvoice.voice.engines.Lfm3Paths
import dev.hermesvoice.voice.engines.Lfm3TextToSpeech
import dev.hermesvoice.voice.engines.NeuralTextToSpeech
import dev.hermesvoice.voice.engines.PcmSpeechToText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

/**
 * Ties the voice session to the app: builds the [VoiceSession] from the
 * selected engines, exposes its state, keeps the screen awake while a
 * session is active, and asks for the microphone before listening.
 *
 * The session is rebuilt (the old one disposed, with the engines it owned)
 * whenever the selected speech engines change: the recognition or voice
 * model chosen in settings, or whether the chosen model is installed. Other
 * settings are read at the moment they are needed. Like [VoiceSession], this
 * assumes a single-threaded [scope].
 */
class VoiceSessionController(
    private val settings: SettingsController,
    private val connection: ConnectionController,
    private val api: () -> HermesApi?,
    private val conversation: ConversationActions,
    private val engines: VoiceEngines,
    private val manager: ModelManager,
    private val setKeepAwake: (Boolean) -> Unit,
    private val requestMicPermission: suspend () -> Boolean,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
    private val timeSource: TimeSource = TimeSource.Monotonic,
    /** Device family told to Hermes in the gateway context. */
    private val platformName: String = "unknown",
    private val canStartTurn: () -> Boolean = { true },
    private val profileVoice: () -> String? = { null },
    private val profileVoiceChanges: Flow<String?> = flowOf(null),
) {
    /** What decides that a different session is needed. */
    private data class Selection(
        val sttId: String?,
        val sttInstalledAt: String?,
        val ttsId: String?,
        val ttsInstalledAt: String?,
        val lfm3Paths: Triple<String, String, String?>?,
    )

    /** A built session and the engines it owns. */
    private class Built(
        val selection: Selection,
        val session: VoiceSession,
        val stt: SpeechToText,
        val chosenTts: TextToSpeech,
        val forwarder: Job,
    )

    private val _state = MutableStateFlow(VoiceSessionState())
    val state: StateFlow<VoiceSessionState> = _state.asStateFlow()

    /** The route in effect, from the Settings preference and server capabilities. */
    val activeRoute: StateFlow<ActiveVoiceRoute> = combine(
        settings.state.map { it.voiceRoute to it.phoneOnly },
        connection.activeCapabilities,
    ) { (preference, phoneOnly), caps -> resolveVoiceRoute(preference, caps, phoneOnly) }
        .stateIn(scope, SharingStarted.Eagerly, currentRoute())

    private var built: Built
    private var sessionNumber = 0
    private var keepAwakeHeld = false

    private var companionKey: Triple<Boolean, String?, String?>? = null
    private var companion: CompanionModel? = null
    private var disposed = false

    /** Screens of the app that are visible. Two overlap while one replaces another. */
    private var visibleScreens = 0

    /** True once every screen that was shown has been hidden. */
    private var hidden = false

    private val watcher: Job

    init {
        built = build(selection())
        watcher = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            combine(settings.state, manager.statuses, profileVoiceChanges) { _, _, _ -> selection() }.collect { next ->
                if (!disposed && next != built.selection) rebuild(next)
            }
        }
    }

    /**
     * False when the selected route cannot do voice on this build
     * (text-only fallback, or Hermes native voice which is not implemented).
     */
    val voiceAvailable: Boolean get() = currentRoute() == ActiveVoiceRoute.onDevice

    /** A screen of the app became visible. */
    fun screenShown() {
        visibleScreens++
        hidden = false
    }

    /**
     * A screen of the app went away. When none is left, listening stops: the user is no longer
     * looking, and phones silence a background app's microphone. A reply on its way is still
     * spoken, but hands-free does not start listening again after it.
     */
    suspend fun screenHidden() {
        if (visibleScreens == 0) return
        if (--visibleScreens > 0) return
        hidden = true
        if (_state.value.phase == VoicePhase.listening) {
            log("session=$sessionNumber end reason=app_hidden")
            built.session.end()
        }
    }

    private var pendingCommands = 0
    val isBusy: Boolean get() = pendingCommands > 0 || built.session.state.value.active

    /** Called on the main thread after the switch coordinator has reserved an idle session. */
    fun onProfileSwitch() {
        check(!isBusy)
        built.session.resetForProfile()
        _state.value = built.session.state.value
    }

    private suspend fun withTurn(block: suspend () -> Unit) {
        if (!canStartTurn() || disposed) return
        val next = selection()
        if (!isBusy && next != built.selection) rebuild(next)
        pendingCommands++
        try {
            block()
        } finally {
            pendingCommands--
        }
    }

    /** The big talk button. */
    suspend fun talkPressed() = withTurn {
        if (!voiceAvailable && !_state.value.active) {
            log("start_blocked route=${currentRoute()}")
            _state.value = _state.value.copy(error = routeUnavailableMessage())
            return@withTurn
        }
        if (!_state.value.active && !requestMicPermission()) {
            log("start_blocked microphone_permission=denied")
            _state.value = _state.value.copy(error = MIC_PERMISSION_MESSAGE)
            return@withTurn
        }
        built.session.talkPressed()
    }

    suspend fun toggleMute() = built.session.setMuted(!_state.value.muted)

    /** End the session (the red X). */
    suspend fun end() = built.session.end()

    /**
     * Starts a turn with [text] as if it had been said: shown as the user's words, sent, and
     * the reply spoken. Used by the suggestion chips at the end of onboarding; the microphone
     * is not needed for it.
     */
    suspend fun startTextTurn(text: String) {
        if (!voiceAvailable) {
            _state.value = _state.value.copy(error = routeUnavailableMessage())
            return
        }
        built.session.startTextTurn(text)
    }

    /** Speak a reply again (Chat screen's "Play again"). */
    suspend fun speakOnce(text: String, messageId: String? = null) = withTurn { built.session.speakOnce(text, messageId) }

    /** Stops everything and releases the engines. */
    fun dispose() {
        if (disposed) return
        disposed = true
        preview.stop()
        watcher.cancel()
        release(built)
        retire(companion)
        companion = null
        companionKey = null
        if (keepAwakeHeld) {
            keepAwakeHeld = false
            quietly { setKeepAwake(false) }
        }
    }

    // ---------------------------------------------------------- gateway context

    /**
     * What the app does for a turn whose message came in as [origin], for
     * Hermes to read (see [GatewayContext]). A spoken message gets the
     * engines and switches in use right now; a typed one is shown on screen.
     */
    fun gatewayContext(origin: MessageOrigin): GatewayContext {
        val s = settings.state.value
        if (origin != MessageOrigin.spoken) {
            val input = if (origin == MessageOrigin.choice) GatewayContext.Input.Choice else GatewayContext.Input.Typed
            return GatewayContext(platformName, input, GatewayContext.Output.Screen)
        }
        val b = built
        return GatewayContext(
            platform = platformName,
            input = GatewayContext.Input.Spoken(
                recognizerId = b.stt.id,
                recognizerLabel = b.stt.label,
                language = s.spokenLanguage,
            ),
            output = GatewayContext.Output.Spoken(
                voiceId = b.chosenTts.id,
                voiceLabel = b.chosenTts.label,
                // The chosen voice's own languages, not the phone-voice fallback's.
                voiceLanguages = (b.chosenTts as? VoiceLanguages)?.languages ?: emptySet(),
                rewriter = if (s.rewriteReplies) engines.companionSpec()?.name else null,
                narration = s.narrateThinking,
                handsFree = s.handsFree,
            ),
        )
    }

    // ------------------------------------------------------------ models screen

    /** How long the LFM3 voice took to the first sound, from its last sentence. */
    fun lfm3FirstSoundMs(): Double? {
        val voice = built.chosenTts as? Lfm3TextToSpeech ?: return null
        return (voice.lastStats["first_sound_ms"] as? Number)?.toDouble()
    }

    /**
     * Previews of any installed voice for the voice picker. The voice in use speaks with
     * the session's own engine; any other gets an engine built for the preview and
     * disposed after it. Nothing plays while a session is running.
     */
    val preview: VoicePreview = VoicePreview(
        engineFor = ::previewEngine,
        busy = { _state.value.active },
        scope = scope,
        // The sherpa backend holds one voice; a previewed one replaced the voice in use.
        afterOwned = { (built.chosenTts as? NeuralTextToSpeech)?.reloadBeforeNextSpeech() },
    )

    private fun previewEngine(ttsModelId: String?): PreviewEngine {
        val current = built
        if (ttsModelId == current.selection.ttsId) return PreviewEngine(current.chosenTts, owned = false)
        val system = engines.textToSpeech(null)
        val tts = engines.textToSpeech(ttsModelId)
        return PreviewEngine(tts, owned = tts !== system && tts !== current.chosenTts)
    }

    /** Both parts of LFM3 Omni are installed. */
    fun lfm3VoiceReady(): Boolean = engines.lfm3VoicePaths() != null

    /** Seconds of work per second of speech, once measured; null before. */
    suspend fun lfm3SpeedRtf(): Double? = engines.lfm3Speed()?.rtf

    /** Runs the LFM3 voice speed test. */
    suspend fun lfm3Benchmark(): Map<String, Any?> = engines.lfm3Benchmark()

    // ----------------------------------------------------------------- building

    private fun currentRoute(): ActiveVoiceRoute =
        resolveVoiceRoute(
            settings.state.value.voiceRoute,
            connection.activeCapabilities.value,
            settings.state.value.phoneOnly,
        )

    private fun selection(): Selection {
        val s = settings.state.value
        val ttsId = (profileVoice() ?: s.ttsModelId)?.ifEmpty { null }
        val ttsSpec = ttsId?.let { manager.spec(it) }
        val lfm3: Lfm3Paths? =
            if (ttsSpec?.runtime == ModelRuntime.litertLfm3Voice) engines.lfm3VoicePaths() else null
        return Selection(
            sttId = s.sttModelId,
            sttInstalledAt = s.sttModelId?.let { manager.installedPath(it) },
            ttsId = ttsId,
            ttsInstalledAt = ttsId?.let { manager.installedPath(it) },
            lfm3Paths = lfm3?.let { Triple(it.bundle, it.workDir, it.voiceDir) },
        )
    }

    private fun rebuild(next: Selection) {
        val old = built
        log("session=$sessionNumber rebuild active=${old.session.state.value.active}")
        release(old)
        built = build(next)
        _state.value = built.session.state.value
        if (keepAwakeHeld) {
            keepAwakeHeld = false
            quietly { setKeepAwake(false) }
        }
    }

    private fun build(selection: Selection): Built {
        val stt = engines.speechToText(selection.sttId)
        val chosenTts = engines.textToSpeech(selection.ttsId)
        val tts = engines.voiceOutput(chosenTts)
        val number = ++sessionNumber
        val sessionLog: (String) -> Unit = { log("session=$number $it") }
        sessionLog("engines stt=${stt.id} tts=${tts.id}")
        val session = VoiceSession(
            stt = stt,
            tts = tts,
            send = { text -> conversation.send(text, MessageOrigin.spoken) },
            cancelSend = { conversation.cancel() },
            scope = scope,
            options = {
                val s = settings.state.value
                VoiceSessionOptions(
                    handsFree = s.handsFree && !hidden,
                    locale = s.spokenLanguage,
                    narrate = s.narrateThinking,
                    // A model-based recogniser waits 8 s for speech by itself; the
                    // phone's recogniser gives up after 2 s, so it gets retries.
                    maxSilentRetries = if (stt is PcmSpeechToText) 0 else 2,
                )
            },
            describeError = ::describeVoiceError,
            activity = conversation.activity,
            voicer = ReplyVoicer(
                log = sessionLog,
                // In phone-only mode the same model writes the answer itself, so it is not
                // also asked to reword it.
                companion = { if (settings.state.value.phoneOnly) null else currentCompanion() },
                profile = {
                    VoiceProfile(
                        languages = if (tts is VoiceLanguages) tts.languages else emptySet(),
                        preferred = settings.state.value.spokenLanguage,
                    )
                },
            ),
            localAnswer = LocalAnswers(api = api).let { answers -> { text: String -> answers.match(text) } },
            timeSource = timeSource,
            log = sessionLog,
        )
        val forwarder = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            session.state.collect { s ->
                _state.value = s
                syncKeepAwake(s)
            }
        }
        return Built(selection, session, stt, chosenTts, forwarder)
    }

    /** Disposes a session and the engines it owned. */
    private fun release(old: Built) {
        old.forwarder.cancel()
        scope.launch {
            old.session.dispose()
            if (old.stt is PcmSpeechToText) quietlySuspend { old.stt.dispose() }
            if (old.chosenTts is Lfm3TextToSpeech) quietlySuspend { old.chosenTts.dispose() }
        }
    }

    /**
     * The companion model for the current settings, created once for each
     * (rewrite switch, installed model) and disposed when that changes.
     */
    internal fun currentCompanion(): CompanionModel? {
        val rewrite = settings.state.value.rewriteReplies
        val spec = engines.companionSpec()
        val key = Triple(rewrite, spec?.id, spec?.let { manager.installedPath(it.id) })
        if (key != companionKey) {
            retire(companion)
            companion = engines.companionModel(rewrite)
            companionKey = key
        }
        return companion
    }

    private fun retire(model: CompanionModel?) {
        if (model == null) return
        scope.launch { quietlySuspend { model.dispose() } }
    }

    private fun syncKeepAwake(s: VoiceSessionState) {
        val want = s.active && settings.state.value.keepScreenAwake
        if (want == keepAwakeHeld) return
        keepAwakeHeld = want
        quietly { setKeepAwake(want) }
    }

    private fun routeUnavailableMessage(): String = when (currentRoute()) {
        ActiveVoiceRoute.textOnly ->
            "This server has no voice model. Use the Chat tab, or change " +
                "the voice route in Settings."
        ActiveVoiceRoute.hermesNative ->
            "Hermes native voice is not supported by this build yet. " +
                "Choose \"Always on-device\" in Settings."
        ActiveVoiceRoute.onDevice -> ""
    }

    private inline fun quietly(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Best effort.
        }
    }

    private suspend inline fun quietlySuspend(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Best effort.
        }
    }

    private companion object {
        const val MIC_PERMISSION_MESSAGE = "Microphone permission is needed to listen."
    }
}

/** Short, human-readable text for anything the voice loop can throw. */
fun describeVoiceError(error: Throwable): String {
    if (error is SpeechEngineException) return error.message
    if (error is HermesUnauthorized) {
        return "Hermes rejected the API key. Check it on the Connect screen."
    }
    if (error is HermesUnreachable) {
        return "Could not reach Hermes. Check the server and your network."
    }
    if (error is HermesTimeout) return "Hermes stopped responding."
    if (error is HermesException) return error.message
    if (error is IllegalStateException) return error.message ?: ""
    return "Something went wrong: $error"
}
