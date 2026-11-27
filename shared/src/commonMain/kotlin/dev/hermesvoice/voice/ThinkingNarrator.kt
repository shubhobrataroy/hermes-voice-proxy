package dev.hermesvoice.voice

import dev.hermesvoice.chat.AgentActivity
import dev.hermesvoice.chat.AgentReasoning
import dev.hermesvoice.chat.AgentStatusNote
import dev.hermesvoice.chat.AgentToolFinished
import dev.hermesvoice.chat.AgentToolStarted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Keeps the user company while Hermes works on a reply.
 *
 * Pure logic: it is told when a turn starts, what the agent is doing and
 * when the answer begins, and it decides what short line (if any) should be
 * spoken, and what the screen should show. It never speaks itself.
 *
 * Rules:
 * * Nothing is said for the first [NarrationConfig.firstLineAfter]; quick
 *   answers stay quiet.
 * * Real events win: when the agent starts a tool, the next line names what
 *   it is doing ("Searching the web."), but lines are at least
 *   [NarrationConfig.minGap] apart, so a burst of tool calls is not read out
 *   one by one.
 * * When nothing has been said for a while, a varied holding line is used,
 *   with the gap growing so a long wait is not a stream of chatter.
 * * [stop] ends it at once (the answer started, or the user took over).
 *
 * Timers run as coroutines on [scope]; elapsed time comes from [timeSource].
 * All calls must come from one thread (the one [scope] runs on).
 */
class ThinkingNarrator(
    /** Called with a line that should be spoken now. */
    private val onLine: (String) -> Unit,
    /** Called whenever the on-screen activity changes. */
    private val onView: (ThinkingView) -> Unit,
    private val scope: CoroutineScope,
    val config: NarrationConfig = NarrationConfig(),
    /**
     * When set, updates after the first are worded by this from the agent's
     * real activity. The stock line is used when it returns null, fails or is
     * slow.
     */
    private val compose: LineComposer? = null,
    private val random: Random = Random.Default,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    private var _active = false
    private var speakLines = true
    private var speaking = false
    private var timer: Job? = null
    private var holdingGap: Duration = Duration.ZERO
    private var pendingToolLine: String? = null
    private var lastLine = ""
    private var lastSpokenToolLine = ""
    private var saidAnything = false
    private val steps = ArrayList<ActivityStep>()
    private val allSteps = ArrayList<String>()
    private var startedAt: TimeMark? = null
    private var lastLineEnded: TimeMark? = null

    /**
     * Bumped by [start], [finishing] and [stop]; a composed line for an older
     * turn is dropped.
     */
    private var turn = 0
    private var finishing = false
    private var headline = ""
    private var reasoning = ""

    val active: Boolean get() = _active

    /** A turn was sent. [speak] false keeps the screen updated but says nothing. */
    fun start(speak: Boolean = true) {
        stop()
        _active = true
        speakLines = speak
        speaking = false
        saidAnything = false
        pendingToolLine = null
        lastSpokenToolLine = ""
        holdingGap = config.holdingGap
        steps.clear()
        allSteps.clear()
        startedAt = timeSource.markNow()
        turn++
        finishing = false
        headline = "Thinking"
        reasoning = ""
        emitView()
        schedule(config.firstLineAfter)
    }

    /** The agent reported something. */
    fun onActivity(activity: AgentActivity) {
        if (!_active) return
        when (activity) {
            is AgentToolStarted -> {
                val phrase = describeTool(activity.tool)
                headline = phrase
                val detail = (activity.label ?: "").trim()
                val step = if (detail.isEmpty() || detail == activity.tool) {
                    phrase
                } else {
                    "$phrase: ${shorten(detail, 60)}"
                }
                steps.add(ActivityStep(text = step))
                allSteps.add(step)
                while (allSteps.size > 12) allSteps.removeAt(0)
                while (steps.size > 4) steps.removeAt(0)
                pendingToolLine = "$phrase."
                emitView()
                // Speak about it as soon as the gap rule allows.
                if (saidAnything && !speaking) schedule(untilGapOver())
            }

            is AgentToolFinished -> {
                for (i in steps.indices.reversed()) {
                    if (!steps[i].done) {
                        steps[i] = ActivityStep(text = steps[i].text, done = true)
                        break
                    }
                }
                headline = "Thinking"
                emitView()
            }

            is AgentReasoning -> {
                reasoning = tail(reasoning + activity.text, 160)
                emitView()
            }

            is AgentStatusNote -> {
                headline = shorten(activity.text, 60)
                emitView()
            }
        }
    }

    /** The caller finished speaking the last line (or dropped it). */
    fun lineFinished() {
        if (!_active) return
        speaking = false
        if (finishing) return
        lastLineEnded = timeSource.markNow()
        schedule(if (pendingToolLine != null) config.minGap else holdingGap)
    }

    /**
     * Hermes has answered and the spoken reply is being prepared: no new
     * lines, but the screen keeps showing that something is happening.
     */
    fun finishing(headline: String) {
        if (!_active) return
        timer?.cancel()
        timer = null
        turn++
        finishing = true
        pendingToolLine = null
        this.headline = headline
        emitView()
    }

    /** The answer started, the turn failed, or the user took over. */
    fun stop() {
        timer?.cancel()
        timer = null
        turn++
        if (!_active) return
        _active = false
        speaking = false
        steps.clear()
        headline = ""
        reasoning = ""
        onView(ThinkingView())
    }

    private fun untilGapOver(): Duration {
        val ended = lastLineEnded ?: return Duration.ZERO
        val left = config.minGap - ended.elapsedNow()
        return if (left.isNegative()) Duration.ZERO else left
    }

    private fun schedule(after: Duration) {
        timer?.cancel()
        timer = scope.launch {
            delay(after)
            tick()
        }
    }

    private fun tick() {
        if (!_active || speaking) return
        val line: String
        val tool = pendingToolLine
        if (!saidAnything) {
            // First line: say what is happening if we know, otherwise an opener.
            line = tool ?: pick(openers)
        } else if (tool != null && tool != lastSpokenToolLine) {
            line = tool
        } else {
            line = pick(holdingLines)
            val grown = holdingGap + config.holdingGapGrowth
            holdingGap = if (grown > config.maxHoldingGap) config.maxHoldingGap else grown
        }
        if (finishing) return
        if (tool != null && line == tool) lastSpokenToolLine = tool
        pendingToolLine = null
        val first = !saidAnything
        saidAnything = true
        val composer = compose
        // The first line must be instant, and an update nobody hears is not
        // worth the model's time.
        if (composer == null || first || !speakLines || allSteps.isEmpty()) {
            say(line)
            return
        }
        speaking = true
        val forTurn = turn
        val stock = line
        val snapshot = NarrationSnapshot(
            steps = allSteps.toList(),
            reasoning = reasoning,
            elapsed = startedAt?.elapsedNow() ?: Duration.ZERO,
            previousLine = lastLine,
        )
        scope.launch {
            val written = composed(composer, snapshot)
            if (!_active || forTurn != turn) return@launch
            val text = written?.trim() ?: ""
            say(if (text.isEmpty() || text == lastLine) stock else text)
        }
    }

    /** The composer's line, or null when it failed or took too long. */
    private suspend fun composed(composer: LineComposer, snapshot: NarrationSnapshot): String? =
        try {
            withTimeout(config.composeTimeout) { composer(snapshot) }
        } catch (e: TimeoutCancellationException) {
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    private fun say(line: String) {
        lastLine = line
        if (speakLines) {
            speaking = true
            onLine(line)
        } else {
            lineFinished()
        }
    }

    private fun pick(pool: List<String>): String {
        var line: String
        do {
            line = pool[random.nextInt(pool.size)]
        } while (line == lastLine && pool.size > 1)
        return line
    }

    private fun emitView() = onView(
        ThinkingView(
            headline = headline,
            steps = steps.toList(),
            reasoning = reasoning,
        ),
    )

    private companion object {
        val openers = listOf(
            "One moment.",
            "Let me look into that.",
            "Give me a second.",
            "On it.",
            "Let me check.",
        )

        val holdingLines = listOf(
            "Still working on it.",
            "This is taking a little while.",
            "Still here, still working.",
            "Bear with me.",
            "Almost there, I hope.",
            "Still on it.",
            "Hang tight.",
            "I am still working on that.",
        )

        fun shorten(s: String, max: Int): String {
            val one = whitespaceRun.replace(s, " ").trim()
            return if (one.length <= max) one else "${one.substring(0, max - 1).trimEnd()}…"
        }

        fun tail(s: String, max: Int): String {
            val one = whitespaceRun.replace(s, " ")
            return if (one.length <= max) one else "…${one.substring(one.length - max)}"
        }

        val whitespaceRun = Regex("$WS+")
    }
}

private val toolNameSeparators = Regex("[_\\-.]+")

/** A short, speakable description of a Hermes tool, from its name. */
fun describeTool(tool: String): String {
    val t = tool.lowercase()
    fun has(s: String) = t.contains(s)
    if (has("terminal") || has("shell") || has("bash") || has("exec")) {
        return "Running a command"
    }
    if (has("search") && (has("web") || has("google") || t == "search")) {
        return "Searching the web"
    }
    if (has("browser") || has("navigate") || has("web_extract") || has("fetch")) {
        return "Reading a web page"
    }
    if (has("search") || has("grep") || has("find")) return "Searching"
    if (has("read_file") || has("read")) return "Reading a file"
    if (has("write") || has("patch") || has("edit")) return "Editing a file"
    if (has("memory") || has("recall")) return "Checking my memory"
    if (has("delegate") || has("subagent")) {
        return "Handing part of it to a helper"
    }
    if (has("image") || has("vision")) return "Looking at an image"
    if (has("code") || has("python")) return "Running some code"
    if (has("todo") || has("plan")) return "Planning the steps"
    if (has("skill")) return "Looking up how to do that"
    if (has("cron") || has("schedule")) return "Checking the schedule"
    if (has("send") || has("message")) return "Sending a message"
    if (has("tts") || has("speech") || has("transcri")) {
        return "Working with audio"
    }
    val words = toolNameSeparators.replace(tool, " ").trim()
    return if (words.isEmpty()) "Using a tool" else "Using ${words.lowercase()}"
}
