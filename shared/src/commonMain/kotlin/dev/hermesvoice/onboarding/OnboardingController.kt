package dev.hermesvoice.onboarding

import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** The six first-run steps, in the order they are shown. */
enum class OnboardingStep {
    welcome,
    how,
    permissions,
    server,
    voice,
    ready,
    ;

    /** 1-based position, as the progress dots say it: "Step 3 of 6". */
    val number: Int get() = ordinal + 1

    val nextOrNull: OnboardingStep? get() = entries.getOrNull(ordinal + 1)
    val previousOrNull: OnboardingStep? get() = entries.getOrNull(ordinal - 1)

    companion object {
        val count: Int get() = entries.size
    }
}

/** What is saved between runs: whether onboarding is done, and how far it got. */
data class OnboardingRecord(
    val completed: Boolean = false,
    val furthest: OnboardingStep = OnboardingStep.welcome,
) {
    fun toJson(): JsonObject = JsonObject(
        mapOf("completed" to JsonPrimitive(completed), "furthest" to JsonPrimitive(furthest.name)),
    )

    companion object {
        /** Tolerant parser: unknown or missing fields fall back to the defaults. */
        fun fromJson(json: JsonObject): OnboardingRecord = OnboardingRecord(
            completed = (json["completed"] as? JsonPrimitive)?.booleanOrNull ?: false,
            furthest = OnboardingStep.entries.firstOrNull {
                it.name == (json["furthest"] as? JsonPrimitive)?.contentOrNull
            } ?: OnboardingStep.welcome,
        )
    }
}

/** Keeps the [OnboardingRecord] as one JSON string in the platform preferences. */
class OnboardingStore(private val settings: Settings) {
    /** The saved record, or null when this install has never saved one. */
    fun load(): OnboardingRecord? {
        val raw = settings.getStringOrNull(STORAGE_KEY) ?: return null
        return try {
            (Json.parseToJsonElement(raw) as? JsonObject)?.let(OnboardingRecord::fromJson)
        } catch (_: Exception) {
            null
        }
    }

    fun save(record: OnboardingRecord) {
        settings.putString(STORAGE_KEY, record.toJson().toString())
    }

    companion object {
        const val STORAGE_KEY = "onboarding_v1"
    }
}

/**
 * Where the first-run flow is.
 *
 * - [step] is the step on screen.
 * - [furthest] is the furthest step reached; it is saved, so a killed app resumes there.
 * - [completed] is true once the flow was finished or skipped; the app then opens on the main
 *   shell.
 * - [skipped] is true when Skip took the person to Ready: no server and no downloads were
 *   chosen.
 */
data class OnboardingState(
    val step: OnboardingStep = OnboardingStep.welcome,
    val furthest: OnboardingStep = OnboardingStep.welcome,
    val completed: Boolean = false,
    val skipped: Boolean = false,
)

/**
 * The first-run state machine. Every change is saved at once through [store], so it survives
 * the process being killed. Calls are confined to the main thread, like every controller.
 */
class OnboardingController private constructor(
    private val store: OnboardingStore,
    initial: OnboardingState,
) {
    private val _state = MutableStateFlow(initial)
    val state: StateFlow<OnboardingState> = _state.asStateFlow()

    /** Forward one step. From Ready it does nothing; finishing is [complete]. */
    fun next() {
        val to = _state.value.step.nextOrNull ?: return
        goTo(to)
    }

    /** Back one step; from Welcome it does nothing. */
    fun back() {
        val to = _state.value.step.previousOrNull ?: return
        set(_state.value.copy(step = to))
    }

    /** Shows [step]. Moving past the furthest step reached raises it. */
    fun goTo(step: OnboardingStep) {
        val now = _state.value
        val furthest = if (step > now.furthest) step else now.furthest
        set(now.copy(step = step, furthest = furthest))
    }

    /**
     * Skip, from any step: straight to Ready with the defaults (no server, no downloads), and
     * onboarding counts as done.
     */
    fun skip() {
        set(
            _state.value.copy(
                step = OnboardingStep.ready,
                furthest = OnboardingStep.ready,
                completed = true,
                skipped = true,
            ),
        )
    }

    /** The flow is finished; the app opens on the main shell from now on. */
    fun complete() {
        set(_state.value.copy(completed = true, furthest = OnboardingStep.ready))
    }

    /** Settings → About → Replay onboarding: back to Welcome, as on a new install. */
    fun replay() {
        set(OnboardingState())
    }

    private fun set(state: OnboardingState) {
        _state.value = state
        store.save(OnboardingRecord(state.completed, state.furthest))
    }

    companion object {
        /**
         * Loads the saved state. An install with no record that already has a server saved was
         * set up before onboarding existed: it counts as done and skips the flow. Otherwise the
         * flow resumes at the furthest step reached.
         */
        fun open(store: OnboardingStore, hasServer: Boolean): OnboardingController {
            val saved = store.load()
            val record = when {
                saved != null -> saved
                hasServer -> OnboardingRecord(completed = true, furthest = OnboardingStep.ready).also(store::save)
                else -> OnboardingRecord()
            }
            val state = OnboardingState(
                step = if (record.completed) OnboardingStep.ready else record.furthest,
                furthest = record.furthest,
                completed = record.completed,
            )
            return OnboardingController(store, state)
        }
    }
}
