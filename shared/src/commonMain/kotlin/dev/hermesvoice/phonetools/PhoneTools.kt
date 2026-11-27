package dev.hermesvoice.phonetools

import kotlinx.coroutines.flow.StateFlow

/** One alarm or reminder waiting on the phone. */
data class ScheduledEntry(
    val id: String,
    val isAlarm: Boolean,
    /** The alarm's label (may be empty) or the reminder's message. */
    val text: String,
    /** When it next goes off, in the phone's own time and words: "Sun 22 Nov, 07:30". */
    val whenText: String,
    /** ISO week days (1 = Monday … 7 = Sunday); empty for once only. */
    val repeatDays: List<Int> = emptyList(),
)

data class PhoneToolsStatus(
    /** The user's choice. */
    val enabled: Boolean = false,
    /** The server is actually listening. */
    val running: Boolean = false,
    /** Why it is not listening although [enabled], when known. */
    val error: String? = null,
    val port: Int = 8765,
    /** The phone's addresses on the local network, Wi-Fi first. */
    val addresses: List<String> = emptyList(),
    /** The bearer key Hermes must send. */
    val accessKey: String = "",
    val notificationsAllowed: Boolean = true,
    val items: List<ScheduledEntry> = emptyList(),
) {
    /** `host:port`, or null when the phone has no local-network address. */
    val hostPort: String? get() = addresses.firstOrNull()?.let { "$it:$port" }

    /** The block for `~/.hermes/config.yaml`. With [revealKey] false the key is dotted out, for showing on screen. */
    fun hermesConfig(revealKey: Boolean): String {
        val key = if (revealKey) accessKey else "••••••••"
        return "mcp_servers:\n" +
            "  phone:\n" +
            "    url: http://${hostPort ?: "<phone-address>:$port"}/mcp\n" +
            "    headers:\n" +
            "      Authorization: \"Bearer $key\""
    }
}

/**
 * The phone's MCP server, through which the Hermes agent sets alarms and reminders here.
 * A platform that has one returns it from `PlatformServices.phoneTools`.
 */
interface PhoneTools {
    /** Follows what Hermes schedules and cancels while the app is open. */
    val status: StateFlow<PhoneToolsStatus>

    /** Reads the status again; for what cannot announce itself (Wi-Fi address, notification permission). */
    fun refresh()

    /** Switching on first asks for what the tools need: showing notifications, staying reachable asleep. */
    suspend fun setEnabled(enabled: Boolean)

    /** Replaces the access key; Hermes must be given the new one. */
    fun newKey()

    /** Cancels one alarm or reminder. */
    fun cancel(id: String)

    /** Puts the Hermes config block, with the real key, on the clipboard. */
    fun copySetup()
}
