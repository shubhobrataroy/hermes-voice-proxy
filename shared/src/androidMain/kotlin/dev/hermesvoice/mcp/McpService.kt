package dev.hermesvoice.mcp

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Base64
import android.util.Log
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

/** What the user chose, and the access key. App-private preferences. */
object McpPrefs {
    const val DEFAULT_PORT = 8765

    private fun prefs(context: Context) = context.getSharedPreferences("hermes_mcp", Context.MODE_PRIVATE)

    fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)

    fun setEnabled(context: Context, value: Boolean) = prefs(context).edit().putBoolean("enabled", value).apply()

    fun port(context: Context) = prefs(context).getInt("port", DEFAULT_PORT)

    /** The bearer key Hermes must send; made on first use. */
    fun key(context: Context): String {
        val prefs = prefs(context)
        prefs.getString("key", null)?.let { return it }
        return newKey(context)
    }

    @Synchronized
    fun newKey(context: Context): String {
        val bytes = ByteArray(24).also(SecureRandom()::nextBytes)
        val key = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        prefs(context).edit().putString("key", key).apply()
        return key
    }

    /** This phone's addresses on the local network, Wi-Fi first. */
    fun addresses(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress }
            .mapNotNull { it.hostAddress }
    } catch (_: Exception) {
        emptyList()
    }
}

/**
 * Keeps the MCP server reachable while the app is in the background. Hermes connects to
 * `http://<phone>:<port>/mcp` with the access key and gets the alarm and reminder tools.
 */
class McpService : Service() {
    private var server: HttpServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Notices.ensureChannels(this)
        val port = McpPrefs.port(this)
        val notification = Notification.Builder(this, Notices.CHANNEL_SERVER)
            .setSmallIcon(dev.hermesvoice.shared.R.drawable.ic_stat_hermes)
            .setContentTitle("Hermes can set alarms and reminders")
            .setContentText("Listening on port $port")
            .setContentIntent(Notices.openApp(this))
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        val context = applicationContext
        val endpoint = McpEndpoint({ McpPrefs.key(context) }, ScheduleTools(PhoneSchedule.get(context)))
        try {
            server = HttpServer(endpoint::handle).also { it.start(port) }
            running = true
            error = null
        } catch (e: Exception) {
            Log.e(TAG, "could not listen on port $port", e)
            error = "Port $port is in use"
            stopSelf()
        }
        onChange?.invoke()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        server?.stop()
        server = null
        running = false
        onChange?.invoke()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "McpService"
        private const val NOTIFICATION_ID = 8765

        @Volatile var running = false
            private set

        /** Why the server is not running although it was asked to, or null. */
        @Volatile var error: String? = null
            private set

        /** Called on the main thread when the server starts, fails to start or stops. */
        @Volatile var onChange: (() -> Unit)? = null

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, McpService::class.java))
            } catch (e: Exception) {
                // Android refuses a background start in some states; the app starts it when next opened.
                Log.w(TAG, "could not start now", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, McpService::class.java))
        }
    }
}
