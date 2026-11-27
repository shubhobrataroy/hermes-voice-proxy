package dev.hermesvoice.mcp

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.util.Log
import org.json.JSONArray
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The phone's alarms and reminders: kept in app-private preferences, armed with
 * [AlarmManager] and shown as notifications by [ScheduleReceiver]. They belong to this app,
 * not to the phone's Clock app, so they can be set while the app is in the background.
 */
class PhoneSchedule private constructor(private val context: Context) : Schedule {
    private val prefs = context.getSharedPreferences("hermes_schedule", Context.MODE_PRIVATE)

    /** Called after every change, on whichever thread made it. [AndroidPhoneTools] listens. */
    @Volatile var onChange: (() -> Unit)? = null

    @Synchronized
    override fun all(): List<ScheduledItem> {
        val array = try { JSONArray(prefs.getString(KEY, "[]")) } catch (_: Exception) { JSONArray() }
        return (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let(ScheduledItem::fromJson) }
    }

    @Synchronized
    override fun add(item: ScheduledItem) {
        save(all().filter { it.id != item.id } + item)
        arm(item)
    }

    @Synchronized
    override fun remove(id: String): Boolean {
        val items = all()
        if (items.none { it.id == id }) return false
        save(items.filter { it.id != id })
        alarmManager().cancel(firePendingIntent(id))
        Notices.dismiss(context, id)
        return true
    }

    /** The alarm for [id] went off: show it, then drop it or move it to its next day. */
    @Synchronized
    fun fired(id: String) {
        val item = all().firstOrNull { it.id == id } ?: return
        Notices.show(context, item)
        val rest = all().filter { it.id != id }
        if (item.repeats) {
            val next = item.copy(triggerAt = nextTrigger(item))
            save(rest + next)
            arm(next)
        } else {
            save(rest)
        }
    }

    /**
     * Arms everything again. Alarms do not survive a restart, and a repeating one follows the
     * clock on the wall, so this runs after boot, after an app update and when the time or
     * time zone changes. Anything that came due meanwhile is shown now.
     */
    @Synchronized
    fun rearmAll() {
        val now = System.currentTimeMillis()
        val kept = ArrayList<ScheduledItem>()
        for (item in all()) {
            val due = item.triggerAt <= now
            if (due) Notices.show(context, item)
            when {
                item.repeats -> kept.add(item.copy(triggerAt = nextTrigger(item)))
                !due -> kept.add(item)
            }
        }
        save(kept)
        kept.forEach(::arm)
    }

    fun canBeExact(): Boolean = alarmManager().canScheduleExactAlarms()

    private fun nextTrigger(item: ScheduledItem): Long =
        ScheduleMath.nextOccurrence(item.repeatDays, item.hour, item.minute, ZonedDateTime.now())
            .toInstant().toEpochMilli()

    private fun save(items: List<ScheduledItem>) {
        val array = JSONArray()
        items.forEach { array.put(it.toJson()) }
        prefs.edit().putString(KEY, array.toString()).apply()
        onChange?.invoke()
    }

    private fun arm(item: ScheduledItem) {
        val manager = alarmManager()
        val fire = firePendingIntent(item.id)
        try {
            when {
                !manager.canScheduleExactAlarms() ->
                    manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.triggerAt, fire)
                item.kind == ScheduleKind.ALARM ->
                    manager.setAlarmClock(AlarmManager.AlarmClockInfo(item.triggerAt, Notices.openApp(context)), fire)
                else -> manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.triggerAt, fire)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "exact alarm refused, using an inexact one", e)
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.triggerAt, fire)
        }
    }

    private fun alarmManager() = context.getSystemService(AlarmManager::class.java)

    private fun firePendingIntent(id: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        ScheduleReceiver.intent(context, ScheduleReceiver.ACTION_FIRE, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val TAG = "PhoneSchedule"
        private const val KEY = "items"

        @Volatile private var instance: PhoneSchedule? = null

        fun get(context: Context): PhoneSchedule =
            instance ?: synchronized(this) {
                instance ?: PhoneSchedule(context.applicationContext).also { instance = it }
            }
    }
}

/** Receives the alarm going off, the Dismiss button, and the events after which alarms must be armed again. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.data?.lastPathSegment
        when (intent.action) {
            ACTION_FIRE -> if (id != null) PhoneSchedule.get(context).fired(id)
            ACTION_DISMISS -> if (id != null) Notices.dismiss(context, id)
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                PhoneSchedule.get(context).rearmAll()
                if (McpPrefs.enabled(context)) McpService.start(context)
            }
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> PhoneSchedule.get(context).rearmAll()
        }
    }

    companion object {
        const val ACTION_FIRE = "dev.hermesvoice.hermes_voice_proxy.SCHEDULE_FIRE"
        const val ACTION_DISMISS = "dev.hermesvoice.hermes_voice_proxy.SCHEDULE_DISMISS"

        /** The id rides in the data URI so each item gets its own PendingIntent. */
        fun intent(context: Context, action: String, id: String): Intent =
            Intent(context, ScheduleReceiver::class.java)
                .setAction(action)
                .setData(Uri.parse("hermes-schedule://item/$id"))
    }
}

/** Notification channels and the notifications for alarms, reminders and the running server. */
object Notices {
    private const val CHANNEL_ALARMS = "hermes_alarms"
    private const val CHANNEL_REMINDERS = "hermes_reminders"
    const val CHANNEL_SERVER = "hermes_phone_tools"
    private const val ALARM_RINGS_FOR_MS = 10 * 60 * 1000L

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val alarms = NotificationChannel(CHANNEL_ALARMS, "Alarms", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Alarms Hermes set for you. They ring until dismissed."
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            enableVibration(true)
            setBypassDnd(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val reminders =
            NotificationChannel(CHANNEL_REMINDERS, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Reminders Hermes set for you."
                enableVibration(true)
            }
        val server =
            NotificationChannel(CHANNEL_SERVER, "Hermes phone tools", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while Hermes can set alarms and reminders on this phone."
                setShowBadge(false)
            }
        manager.createNotificationChannels(listOf(alarms, reminders, server))
    }

    fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        // The launcher activity, whichever app module hosts this library.
        (context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent())
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun show(context: Context, item: ScheduledItem) {
        ensureChannels(context)
        val alarm = item.kind == ScheduleKind.ALARM
        val time = Instant.ofEpochMilli(item.triggerAt).atZone(ZoneId.systemDefault())
        val clock = "%02d:%02d".format(time.hour, time.minute)
        val builder = Notification.Builder(context, if (alarm) CHANNEL_ALARMS else CHANNEL_REMINDERS)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(if (alarm) item.text.ifEmpty { "Alarm" } else "Reminder")
            .setContentText(if (alarm) "Alarm · $clock" else item.text)
            .setWhen(item.triggerAt)
            .setShowWhen(true)
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
        if (alarm) {
            val dismiss = PendingIntent.getBroadcast(
                context,
                0,
                ScheduleReceiver.intent(context, ScheduleReceiver.ACTION_DISMISS, item.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setCategory(Notification.CATEGORY_ALARM)
                .setOngoing(true)
                .setTimeoutAfter(ALARM_RINGS_FOR_MS)
                .addAction(Notification.Action.Builder(null, "Dismiss", dismiss).build())
        } else {
            builder.setCategory(Notification.CATEGORY_REMINDER)
                .setStyle(Notification.BigTextStyle().bigText(item.text))
        }
        val notification = builder.build()
        // Insistent: the alarm sound repeats until the notification is dismissed or times out.
        if (alarm) notification.flags = notification.flags or Notification.FLAG_INSISTENT
        context.getSystemService(NotificationManager::class.java).notify(item.id, 1, notification)
    }

    fun dismiss(context: Context, id: String) {
        context.getSystemService(NotificationManager::class.java).cancel(id, 1)
    }
}
