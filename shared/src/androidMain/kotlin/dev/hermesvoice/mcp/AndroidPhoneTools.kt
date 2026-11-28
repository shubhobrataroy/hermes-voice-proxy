package dev.hermesvoice.mcp

import android.Manifest
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import dev.hermesvoice.phonetools.PhoneTools
import dev.hermesvoice.phonetools.PhoneToolsStatus
import dev.hermesvoice.phonetools.ScheduledEntry
import dev.hermesvoice.platform.PermissionRequester
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Android's [PhoneTools]: switches [McpService] on and off, reads where Hermes should connect,
 * and shows or cancels what Hermes has scheduled. One per process. The Activity attaches itself
 * for the two prompts that need a window and detaches when it is destroyed.
 */
class AndroidPhoneTools(context: Context) : PhoneTools {
    private val app: Context = context.applicationContext
    private val schedule = PhoneSchedule.get(app)

    private val _status = MutableStateFlow(read())
    override val status: StateFlow<PhoneToolsStatus> = _status.asStateFlow()

    private var activity: ComponentActivity? = null
    private var notifications: PermissionRequester? = null

    init {
        // Hermes sets and cancels things, and the service starts and stops, while a screen is open.
        schedule.onChange = ::refresh
        McpService.onChange = ::refresh
        // The user left it on: make sure it is running whenever the app is open.
        if (McpPrefs.enabled(app) && !McpService.running) McpService.start(app)
    }

    /** Call from `Activity.onCreate`, before the activity is started. */
    fun attach(activity: ComponentActivity) {
        notifications?.cancel()
        this.activity = activity
        if (Build.VERSION.SDK_INT >= 33) {
            notifications = PermissionRequester(activity, Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** Call from `Activity.onDestroy`. Ignored unless [activity] is the one attached. */
    fun detach(activity: ComponentActivity) {
        if (this.activity !== activity) return
        notifications?.cancel()
        this.activity = null
        notifications = null
    }

    override fun refresh() {
        _status.value = read()
    }

    override suspend fun setEnabled(enabled: Boolean) {
        if (enabled) {
            // A refused prompt does not block the switch; the status says when notifications are off.
            notifications?.request()
            askToStayReachable()
        }
        McpPrefs.setEnabled(app, enabled)
        if (enabled) McpService.start(app) else McpService.stop(app)
        // Shows "Starting…" until the service reports through McpService.onChange.
        refresh()
    }

    override fun newKey() {
        McpPrefs.newKey(app)
        refresh()
    }

    override fun cancel(id: String) {
        schedule.remove(id)
        refresh()
    }

    override fun copySetup() {
        val clip = ClipData.newPlainText("Hermes setup", read().hermesConfig(revealKey = true))
        // Keeps the key out of the clipboard preview on Android 13 and newer.
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        app.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    /** Asks to be left out of battery optimisation, so the server answers while the phone sleeps. */
    private fun askToStayReachable() {
        val activity = activity ?: return
        if (app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName)) return
        try {
            activity.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${app.packageName}")),
            )
        } catch (e: Exception) {
            Log.w(TAG, "could not ask about battery optimisation", e)
        }
    }

    private fun read(): PhoneToolsStatus {
        val zone = ZoneId.systemDefault()
        return PhoneToolsStatus(
            enabled = McpPrefs.enabled(app),
            running = McpService.running,
            error = McpService.error,
            port = McpPrefs.port(app),
            addresses = McpPrefs.addresses(),
            accessKey = McpPrefs.key(app),
            notificationsAllowed = app.getSystemService(NotificationManager::class.java).areNotificationsEnabled(),
            items = schedule.all().sortedBy { it.triggerAt }.map {
                ScheduledEntry(
                    id = it.id,
                    isAlarm = it.kind == ScheduleKind.ALARM,
                    text = it.text,
                    whenText = WHEN.format(Instant.ofEpochMilli(it.triggerAt).atZone(zone)),
                    repeatDays = it.repeatDays.sorted(),
                )
            },
        )
    }

    private companion object {
        const val TAG = "AndroidPhoneTools"
        val WHEN: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.ENGLISH)
    }
}
