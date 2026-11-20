package dev.hermesvoice.hermes_voice_proxy

import android.app.NotificationManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.hermesvoice.hermes_voice_proxy.mcp.McpPrefs
import dev.hermesvoice.hermes_voice_proxy.mcp.McpService
import dev.hermesvoice.hermes_voice_proxy.mcp.PhoneSchedule
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

/**
 * Lets the Settings screen switch the phone's MCP server on and off, read where Hermes
 * should connect, and see or cancel what Hermes has scheduled.
 */
class McpChannel(messenger: BinaryMessenger, private val context: Context) : MethodChannel.MethodCallHandler {
    private val channel = MethodChannel(messenger, "hermes_voice/mcp")
    private val main = Handler(Looper.getMainLooper())

    init {
        channel.setMethodCallHandler(this)
        // Hermes sets and cancels things while the screen is open; tell it to read the status again.
        PhoneSchedule.get(context).onChange = { main.post { channel.invokeMethod("changed", null) } }
        // The user left it on: make sure it is running whenever the app is open.
        if (McpPrefs.enabled(context) && !McpService.running) McpService.start(context)
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "status" -> result.success(status())
            "setEnabled" -> {
                val on = call.argument<Boolean>("enabled") ?: false
                McpPrefs.setEnabled(context, on)
                if (on) McpService.start(context) else McpService.stop(context)
                // The service starts and stops on the main thread after this call returns.
                main.postDelayed({ result.success(status()) }, 400)
            }
            "newKey" -> {
                McpPrefs.newKey(context)
                result.success(status())
            }
            "cancel" -> {
                call.argument<String>("id")?.let { PhoneSchedule.get(context).remove(it) }
                result.success(status())
            }
            else -> result.notImplemented()
        }
    }

    private fun status(): Map<String, Any?> {
        val schedule = PhoneSchedule.get(context)
        return mapOf(
            "enabled" to McpPrefs.enabled(context),
            "running" to McpService.running,
            "error" to McpService.error,
            "port" to McpPrefs.port(context),
            "addresses" to McpPrefs.addresses(),
            "key" to McpPrefs.key(context),
            "notificationsAllowed" to
                context.getSystemService(NotificationManager::class.java).areNotificationsEnabled(),
            "exactAlarms" to schedule.canBeExact(),
            "items" to schedule.all().sortedBy { it.triggerAt }.map {
                mapOf(
                    "id" to it.id,
                    "kind" to it.kind.wire,
                    "text" to it.text,
                    "triggerAt" to it.triggerAt,
                    "repeatDays" to it.repeatDays.sorted(),
                )
            },
        )
    }

    fun dispose() {
        PhoneSchedule.get(context).onChange = null
        channel.setMethodCallHandler(null)
    }
}
