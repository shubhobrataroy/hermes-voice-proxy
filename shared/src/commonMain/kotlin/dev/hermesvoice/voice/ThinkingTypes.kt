package dev.hermesvoice.voice

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/*
 * Plain types of the thinking narration: it keeps the user company while
 * Hermes works on a reply, deciding what short line (if any) should be
 * spoken and what the screen should show.
 */

data class NarrationConfig(
    /** Quiet time before the first line. */
    val firstLineAfter: Duration = 2500.milliseconds,
    /** Minimum time between the end of one line and the start of the next. */
    val minGap: Duration = 7.seconds,
    /** Quiet time before the first timed holding line after any line. */
    val holdingGap: Duration = 12.seconds,
    /** Added to the holding gap after every holding line. */
    val holdingGapGrowth: Duration = 4.seconds,
    val maxHoldingGap: Duration = 30.seconds,
    /** Longest wait for a composed update before the stock line is used. */
    val composeTimeout: Duration = 6.seconds,
)

/**
 * Words an update from what the agent is doing (the on-device model).
 * Returns null when it has nothing better than the stock line.
 */
typealias LineComposer = suspend (NarrationSnapshot) -> String?

/** What the narrator knows when it asks for a composed update. */
data class NarrationSnapshot(
    /** Every tool step of this turn, oldest first. */
    val steps: List<String>,
    val reasoning: String,
    val elapsed: Duration,
    val previousLine: String,
)

/** One step shown on the Voice screen. */
data class ActivityStep(val text: String, val done: Boolean = false)

/** What the screen shows while thinking. */
data class ThinkingView(
    /** The current activity in a few words, e.g. "Running a command". */
    val headline: String = "",
    /** Recent tool steps, oldest first (at most a handful). */
    val steps: List<ActivityStep> = emptyList(),
    /** The tail of the model's reasoning, when the server streams it. */
    val reasoning: String = "",
) {
    val isEmpty: Boolean get() = headline.isEmpty() && steps.isEmpty() && reasoning.isEmpty()
}
