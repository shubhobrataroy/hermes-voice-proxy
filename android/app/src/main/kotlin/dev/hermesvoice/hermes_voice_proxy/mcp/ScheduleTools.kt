package dev.hermesvoice.hermes_voice_proxy.mcp

import org.json.JSONArray
import org.json.JSONObject
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

enum class ScheduleKind(val wire: String) {
    ALARM("alarm"), REMINDER("reminder");

    companion object {
        fun of(wire: String?) = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * One alarm or reminder. [repeatDays] holds ISO week days (1 = Monday … 7 = Sunday); when it
 * is not empty the item repeats at [hour]:[minute] on the phone's clock and [triggerAt] is
 * only the next time it goes off.
 */
data class ScheduledItem(
    val id: String,
    val kind: ScheduleKind,
    val text: String,
    val triggerAt: Long,
    val repeatDays: Set<Int> = emptySet(),
    val hour: Int = 0,
    val minute: Int = 0,
) {
    val repeats get() = repeatDays.isNotEmpty()

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("kind", kind.wire)
        .put("text", text)
        .put("triggerAt", triggerAt)
        .put("repeatDays", JSONArray(repeatDays.sorted()))
        .put("hour", hour)
        .put("minute", minute)

    companion object {
        fun fromJson(json: JSONObject): ScheduledItem? {
            val kind = ScheduleKind.of(json.optString("kind")) ?: return null
            val id = json.optString("id")
            if (id.isEmpty()) return null
            val days = json.optJSONArray("repeatDays") ?: JSONArray()
            return ScheduledItem(
                id = id,
                kind = kind,
                text = json.optString("text"),
                triggerAt = json.optLong("triggerAt"),
                repeatDays = (0 until days.length()).map { days.optInt(it) }.filter { it in 1..7 }.toSet(),
                hour = json.optInt("hour"),
                minute = json.optInt("minute"),
            )
        }
    }
}

/** Where alarms and reminders are kept. Adding one also arms it; removing disarms it. */
interface Schedule {
    fun all(): List<ScheduledItem>
    fun add(item: ScheduledItem)
    fun remove(id: String): Boolean
}

object ScheduleMath {
    /** The first moment strictly after [after] that falls on one of [days] at [hour]:[minute]. */
    fun nextOccurrence(days: Set<Int>, hour: Int, minute: Int, after: ZonedDateTime): ZonedDateTime {
        for (offset in 0..7) {
            val date = after.toLocalDate().plusDays(offset.toLong())
            if (date.dayOfWeek.value !in days) continue
            val candidate = date.atTime(hour, minute).atZone(after.zone)
            if (candidate.isAfter(after)) return candidate
        }
        throw IllegalArgumentException("no repeat days")
    }
}

/** The alarm and reminder tools Hermes sees. Plain JVM code: the Android parts sit behind [Schedule]. */
class ScheduleTools(
    private val schedule: Schedule,
    private val now: () -> ZonedDateTime = { ZonedDateTime.now() },
    private val newId: () -> String = ::randomId,
) : ToolSet {

    override fun list(): JSONArray = JSONArray()
        .put(
            tool(
                "set_alarm",
                "Set an alarm on the user's phone. It rings until the user dismisses it. " +
                    "Give `time` or `in_minutes`. Use this for waking up and for anything that must not be missed.",
                whenProperties().put("label", string("Short name shown while the alarm rings, e.g. \"Wake up\".")),
                required = emptyList(),
            ),
        )
        .put(
            tool(
                "set_reminder",
                "Remind the user of something with a notification on their phone at a given time. " +
                    "Give `message` and either `time` or `in_minutes`.",
                whenProperties().put("message", string("What to remind the user of, worded for them to read.")),
                required = listOf("message"),
            ),
        )
        .put(
            tool(
                "list_scheduled",
                "List the alarms and reminders that are waiting on the phone, soonest first, with their ids.",
                JSONObject().put(
                    "kind",
                    string("Only this kind. Leave out for both.").put("enum", JSONArray(listOf("alarm", "reminder"))),
                ),
                required = emptyList(),
            ),
        )
        .put(
            tool(
                "cancel_scheduled",
                "Cancel one alarm or reminder by the id that set_alarm, set_reminder or list_scheduled gave.",
                JSONObject().put("id", string("The id of the alarm or reminder.")),
                required = listOf("id"),
            ),
        )
        .put(
            tool(
                "get_phone_time",
                "The phone's current date, time, week day and time zone.",
                JSONObject(),
                required = emptyList(),
            ),
        )

    override fun call(name: String, arguments: JSONObject): ToolResult? = try {
        when (name) {
            "set_alarm" -> set(ScheduleKind.ALARM, arguments.optString("label").trim(), arguments)
            "set_reminder" -> {
                val message = arguments.optString("message").trim()
                if (message.isEmpty()) throw Refusal("`message` is required: say what to remind the user of.")
                set(ScheduleKind.REMINDER, message, arguments)
            }
            "list_scheduled" -> listScheduled(arguments)
            "cancel_scheduled" -> cancel(arguments)
            "get_phone_time" -> ToolResult(phoneTime())
            else -> null
        }
    } catch (refusal: Refusal) {
        ToolResult(refusal.message ?: "Not possible.", isError = true)
    }

    private class Refusal(message: String) : Exception(message)

    private fun set(kind: ScheduleKind, text: String, arguments: JSONObject): ToolResult {
        if (text.length > MAX_TEXT) throw Refusal("Keep the text under $MAX_TEXT characters.")
        if (schedule.all().size >= MAX_ITEMS) {
            throw Refusal("The phone already holds $MAX_ITEMS alarms and reminders. Cancel some first.")
        }
        val current = now()
        val days = repeatDays(arguments)
        val hasTime = arguments.has("time") && !arguments.isNull("time")
        val hasMinutes = arguments.has("in_minutes") && !arguments.isNull("in_minutes")
        if (hasTime == hasMinutes) throw Refusal("Give exactly one of `time` and `in_minutes`.")

        val trigger: ZonedDateTime
        if (hasMinutes) {
            if (days.isNotEmpty()) throw Refusal("`repeat_days` needs `time`, not `in_minutes`.")
            val minutes = arguments.optDouble("in_minutes", Double.NaN)
            if (minutes.isNaN() || minutes <= 0 || minutes > MAX_MINUTES_AHEAD) {
                throw Refusal("`in_minutes` must be a number above 0 and at most $MAX_MINUTES_AHEAD.")
            }
            trigger = current.plusSeconds(Math.round(minutes * 60))
        } else {
            val text0 = arguments.optString("time").trim()
            val clock = CLOCK_TIME.matchEntire(text0)
            if (clock != null) {
                val hour = clock.groupValues[1].toInt()
                val minute = clock.groupValues[2].toInt()
                if (hour > 23 || minute > 59) throw Refusal("\"$text0\" is not a time of day. Use 24-hour HH:MM.")
                val everyDay = days.ifEmpty { (1..7).toSet() }
                trigger = ScheduleMath.nextOccurrence(everyDay, hour, minute, current)
            } else {
                val exact = parseDateTime(text0, current.zone)
                    ?: throw Refusal(
                        "Could not read the time \"$text0\". Use 24-hour HH:MM for the next time the clock " +
                            "shows it, or a date and time such as 2026-03-09T07:30. ${phoneTime()}",
                    )
                if (!exact.isAfter(current)) {
                    throw Refusal("${describe(exact)} has already passed. ${phoneTime()}")
                }
                trigger = if (days.isEmpty()) exact
                else ScheduleMath.nextOccurrence(days, exact.hour, exact.minute, exact.minusSeconds(1))
            }
        }

        val item = ScheduledItem(
            id = freshId(),
            kind = kind,
            text = text,
            triggerAt = trigger.toInstant().toEpochMilli(),
            repeatDays = days,
            hour = trigger.hour,
            minute = trigger.minute,
        )
        schedule.add(item)
        val what = if (kind == ScheduleKind.ALARM) "Alarm" else "Reminder"
        val repeat = if (days.isEmpty()) "" else ", then every ${dayNames(days)}"
        return ToolResult("$what set for ${describe(trigger)}$repeat. Its id is ${item.id}. ${phoneTime()}")
    }

    private fun listScheduled(arguments: JSONObject): ToolResult {
        val wanted = arguments.optString("kind").trim()
        val kind = if (wanted.isEmpty()) null
        else ScheduleKind.of(wanted) ?: throw Refusal("`kind` must be \"alarm\" or \"reminder\".")
        val zone = now().zone
        val items = schedule.all().filter { kind == null || it.kind == kind }.sortedBy { it.triggerAt }
        if (items.isEmpty()) return ToolResult("Nothing is scheduled on the phone. ${phoneTime()}")
        val lines = items.joinToString("\n") { item ->
            val at = Instant.ofEpochMilli(item.triggerAt).atZone(zone)
            val repeat = if (item.repeats) " (every ${dayNames(item.repeatDays)})" else ""
            val label = if (item.text.isEmpty()) "" else " — ${item.text}"
            "${item.id}: ${item.kind.wire}, ${describe(at)}$repeat$label"
        }
        return ToolResult("$lines\n${phoneTime()}")
    }

    private fun cancel(arguments: JSONObject): ToolResult {
        val id = arguments.optString("id").trim()
        if (id.isEmpty()) throw Refusal("`id` is required.")
        return if (schedule.remove(id)) ToolResult("Cancelled $id.")
        else ToolResult("Nothing on the phone has the id \"$id\". Use list_scheduled to see the ids.", isError = true)
    }

    private fun repeatDays(arguments: JSONObject): Set<Int> {
        val array = arguments.optJSONArray("repeat_days") ?: return emptySet()
        val days = HashSet<Int>()
        for (i in 0 until array.length()) {
            val name = array.optString(i).trim().lowercase(Locale.ROOT)
            val day = DAYS.indexOfFirst { name == it || (name.length >= 3 && it.startsWith(name)) }
            if (day < 0) throw Refusal("\"$name\" is not a week day. Use mon, tue, wed, thu, fri, sat, sun.")
            days.add(day + 1)
        }
        return days
    }

    private fun freshId(): String {
        val taken = schedule.all().map { it.id }.toSet()
        repeat(20) { newId().let { if (it !in taken) return it } }
        throw Refusal("Could not make an id. Try again.")
    }

    private fun phoneTime(): String {
        val current = now()
        return "Phone time is ${describe(current)}, time zone ${current.zone.id}."
    }

    private fun describe(at: ZonedDateTime): String = at.format(SPOKEN)

    private fun dayNames(days: Set<Int>): String = when (days.sorted()) {
        (1..7).toList() -> "day"
        (1..5).toList() -> "weekday"
        else -> days.sorted().joinToString(", ") { DAYS[it - 1].replaceFirstChar(Char::uppercase) }
    }

    private fun whenProperties(): JSONObject = JSONObject()
        .put(
            "time",
            string(
                "When, on the phone's clock. Either 24-hour HH:MM (the next time the clock shows it), or a " +
                    "date and time such as 2026-03-09T07:30. A UTC offset may be added.",
            ),
        )
        .put(
            "in_minutes",
            JSONObject().put("type", "number").put("description", "Minutes from now, instead of `time`."),
        )
        .put(
            "repeat_days",
            JSONObject()
                .put("type", "array")
                .put("description", "Repeat every week on these days at the time given. Leave out for once only.")
                .put("items", JSONObject().put("type", "string").put("enum", JSONArray(DAYS.map { it.take(3) }))),
        )

    private fun string(description: String): JSONObject =
        JSONObject().put("type", "string").put("description", description)

    private fun tool(name: String, description: String, properties: JSONObject, required: List<String>): JSONObject {
        val schema = JSONObject().put("type", "object").put("properties", properties)
        if (required.isNotEmpty()) schema.put("required", JSONArray(required))
        return JSONObject().put("name", name).put("description", description).put("inputSchema", schema)
    }

    companion object {
        const val MAX_ITEMS = 100
        const val MAX_TEXT = 500
        const val MAX_MINUTES_AHEAD = 366 * 24 * 60

        private val CLOCK_TIME = Regex("""(\d{1,2}):(\d{2})""")
        private val DAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
        private val SPOKEN = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy 'at' HH:mm", Locale.ENGLISH)
        private const val ID_LETTERS = "abcdefghjkmnpqrstuvwxyz23456789"

        fun randomId(): String {
            val random = java.security.SecureRandom()
            return String(CharArray(5) { ID_LETTERS[random.nextInt(ID_LETTERS.length)] })
        }

        /** A date and time with or without an offset; without one it is read in [zone]. */
        fun parseDateTime(text: String, zone: ZoneId): ZonedDateTime? {
            val iso = text.replace(' ', 'T')
            try {
                return OffsetDateTime.parse(iso).atZoneSameInstant(zone)
            } catch (_: DateTimeParseException) {
            }
            return try {
                LocalDateTime.parse(iso).atZone(zone)
            } catch (_: DateTimeException) {
                null
            }
        }
    }
}
