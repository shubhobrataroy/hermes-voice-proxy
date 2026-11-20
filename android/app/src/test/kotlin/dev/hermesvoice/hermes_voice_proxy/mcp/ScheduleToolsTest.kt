package dev.hermesvoice.hermes_voice_proxy.mcp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class MemorySchedule : Schedule {
    val items = ArrayList<ScheduledItem>()
    override fun all(): List<ScheduledItem> = items.toList()
    override fun add(item: ScheduledItem) { items.add(item) }
    override fun remove(id: String): Boolean = items.removeIf { it.id == id }
}

class ScheduleToolsTest {
    private val zone = ZoneId.of("Asia/Dhaka")

    // Saturday 21 November 2026, 22:15 in Dhaka.
    private val now = ZonedDateTime.of(2026, 11, 21, 22, 15, 0, 0, zone)
    private val schedule = MemorySchedule()
    private var ids = 0
    private val tools = ScheduleTools(schedule, now = { now }, newId = { "id${++ids}" })

    private fun call(name: String, vararg args: Pair<String, Any>): ToolResult =
        tools.call(name, JSONObject(mapOf(*args)))!!

    private fun at(item: ScheduledItem) = java.time.Instant.ofEpochMilli(item.triggerAt).atZone(zone)

    @Test fun `a clock time already past today means tomorrow`() {
        val result = call("set_alarm", "time" to "07:30", "label" to "Wake up")
        assertFalse(result.isError)
        val item = schedule.items.single()
        assertEquals(ScheduleKind.ALARM, item.kind)
        assertEquals("Wake up", item.text)
        assertEquals(ZonedDateTime.of(2026, 11, 22, 7, 30, 0, 0, zone), at(item))
        assertFalse(item.repeats)
        assertTrue(result.text, result.text.contains("Sunday 22 November 2026 at 07:30"))
        assertTrue(result.text, result.text.contains("id1"))
        assertTrue(result.text, result.text.contains("Asia/Dhaka"))
    }

    @Test fun `a clock time still ahead today stays today`() {
        call("set_alarm", "time" to "23:00")
        assertEquals(ZonedDateTime.of(2026, 11, 21, 23, 0, 0, 0, zone), at(schedule.items.single()))
    }

    @Test fun `in_minutes counts from the phone's clock`() {
        val result = call("set_reminder", "message" to "Take the rice off", "in_minutes" to 20)
        assertFalse(result.isError)
        val item = schedule.items.single()
        assertEquals(ScheduleKind.REMINDER, item.kind)
        assertEquals(now.plusMinutes(20), at(item))
    }

    @Test fun `a date and time without an offset is the phone's local time`() {
        call("set_reminder", "message" to "Call the bank", "time" to "2026-11-23T10:00")
        assertEquals(ZonedDateTime.of(2026, 11, 23, 10, 0, 0, 0, zone), at(schedule.items.single()))
    }

    @Test fun `an offset is honoured`() {
        call("set_reminder", "message" to "Standup", "time" to "2026-11-23T04:00:00Z")
        assertEquals(ZonedDateTime.of(2026, 11, 23, 10, 0, 0, 0, zone), at(schedule.items.single()))
    }

    @Test fun `a past date is refused and nothing is stored`() {
        val result = call("set_reminder", "message" to "Too late", "time" to "2026-11-21T09:00")
        assertTrue(result.isError)
        assertTrue(result.text, result.text.contains("already passed"))
        assertTrue(result.text, result.text.contains("Phone time is Saturday 21 November 2026 at 22:15"))
        assertTrue(schedule.items.isEmpty())
    }

    @Test fun `weekday repeats start on the next matching day`() {
        val result = call("set_alarm", "time" to "06:45", "repeat_days" to JSONArray(listOf("mon", "tue", "wed", "thu", "fri")))
        assertFalse(result.text, result.isError)
        val item = schedule.items.single()
        assertEquals(setOf(1, 2, 3, 4, 5), item.repeatDays)
        assertEquals(6, item.hour)
        assertEquals(45, item.minute)
        assertEquals(ZonedDateTime.of(2026, 11, 23, 6, 45, 0, 0, zone), at(item)) // Monday
        assertTrue(result.text, result.text.contains("every weekday"))
    }

    @Test fun `bad input is refused with a reason`() {
        assertTrue(call("set_alarm").isError)
        assertTrue(call("set_alarm", "time" to "07:30", "in_minutes" to 5).isError)
        assertTrue(call("set_alarm", "time" to "25:00").isError)
        assertTrue(call("set_alarm", "time" to "half past seven").isError)
        assertTrue(call("set_alarm", "in_minutes" to -3).isError)
        assertTrue(call("set_alarm", "in_minutes" to 5, "repeat_days" to JSONArray(listOf("mon"))).isError)
        assertTrue(call("set_alarm", "time" to "07:30", "repeat_days" to JSONArray(listOf("someday"))).isError)
        assertTrue(call("set_reminder", "time" to "07:30").isError)
        assertTrue(call("set_reminder", "message" to "x".repeat(501), "time" to "07:30").isError)
        assertTrue(schedule.items.isEmpty())
    }

    @Test fun `list is soonest first and can be narrowed`() {
        call("set_reminder", "message" to "Later", "in_minutes" to 90)
        call("set_alarm", "time" to "23:00", "label" to "Sooner")
        val all = call("list_scheduled").text.lines()
        assertTrue(all[0], all[0].startsWith("id2: alarm, Saturday 21 November 2026 at 23:00 — Sooner"))
        assertTrue(all[1], all[1].startsWith("id1: reminder"))
        val alarms = call("list_scheduled", "kind" to "alarm").text
        assertFalse(alarms.contains("reminder,"))
    }

    @Test fun `an empty list says so`() {
        assertTrue(call("list_scheduled").text.startsWith("Nothing is scheduled"))
    }

    @Test fun `cancel removes by id and reports an unknown id`() {
        call("set_alarm", "time" to "23:00")
        assertTrue(call("cancel_scheduled", "id" to "nope").isError)
        assertFalse(call("cancel_scheduled", "id" to "id1").isError)
        assertTrue(schedule.items.isEmpty())
    }

    @Test fun `the phone is not filled without limit`() {
        repeat(ScheduleTools.MAX_ITEMS) { call("set_alarm", "in_minutes" to it + 1) }
        assertTrue(call("set_alarm", "in_minutes" to 5).isError)
        assertEquals(ScheduleTools.MAX_ITEMS, schedule.items.size)
    }

    @Test fun `unknown tools are not answered`() {
        assertNull(tools.call("open_the_pod_bay_doors", JSONObject()))
    }

    @Test fun `every tool has a schema`() {
        val list = tools.list()
        val names = (0 until list.length()).map { list.getJSONObject(it).getString("name") }
        assertEquals(listOf("set_alarm", "set_reminder", "list_scheduled", "cancel_scheduled", "get_phone_time"), names)
        for (i in 0 until list.length()) {
            assertEquals("object", list.getJSONObject(i).getJSONObject("inputSchema").getString("type"))
        }
    }

    @Test fun `items survive a round trip through json`() {
        val item = ScheduledItem("abc", ScheduleKind.REMINDER, "Water the plants", 1234L, setOf(7, 1), 9, 5)
        assertEquals(item, ScheduledItem.fromJson(JSONObject(item.toJson().toString())))
    }

    @Test fun `next occurrence skips to the following week when today's time has gone`() {
        val next = ScheduleMath.nextOccurrence(setOf(6), 22, 15, now) // Saturday, exactly now
        assertEquals(ZonedDateTime.of(2026, 11, 28, 22, 15, 0, 0, zone), next)
    }
}
