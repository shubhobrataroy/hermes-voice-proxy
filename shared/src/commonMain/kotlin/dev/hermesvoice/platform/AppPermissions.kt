package dev.hermesvoice.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The runtime permissions the first-run flow asks for, one card each. */
enum class PermissionKind {
    /** Required: the phone has to hear you. */
    microphone,

    /** Optional: finding Hermes servers on this Wi‑Fi. */
    nearbyDevices,

    /** Optional: telling you when a long task finishes or the server drops. */
    notifications,
}

/** What a permission card shows. */
enum class PermissionStatus {
    granted,

    /** Never asked on this install. */
    notAsked,

    /** Refused, but the system will still show its dialog: offer "Try again". */
    denied,

    /** Refused for good: only the app's system settings can change it. */
    permanentlyDenied,

    /** This platform or OS version has no such permission; the card is hidden. */
    notApplicable,
}

/**
 * Runtime permissions, so shared screens can ask for them and show their real state. A
 * platform that has none returns [NoAppPermissions]: every card is then hidden.
 */
interface AppPermissions {
    /** The state of every kind, kept current by [refresh]. */
    val statuses: StateFlow<Map<PermissionKind, PermissionStatus>>

    /** Shows the system prompt for [kind] (when it still can) and returns the new state. */
    suspend fun request(kind: PermissionKind): PermissionStatus

    /** Reads the real state again; call it when the app comes back to the foreground. */
    fun refresh() {}

    /** Opens this app's page in the system settings, for a permission refused for good. */
    fun openAppSettings() {}
}

/** No runtime permissions here (desktop). */
object NoAppPermissions : AppPermissions {
    override val statuses: StateFlow<Map<PermissionKind, PermissionStatus>> =
        MutableStateFlow(PermissionKind.entries.associateWith { PermissionStatus.notApplicable })

    override suspend fun request(kind: PermissionKind): PermissionStatus = PermissionStatus.notApplicable
}

/**
 * Only the microphone, asked through the platform's existing requester (iOS). Nearby devices
 * and notifications are not applicable.
 */
class MicOnlyPermissions(private val requestMic: suspend () -> Boolean) : AppPermissions {
    private val _statuses = MutableStateFlow(
        PermissionKind.entries.associateWith {
            if (it == PermissionKind.microphone) PermissionStatus.notAsked else PermissionStatus.notApplicable
        },
    )
    override val statuses: StateFlow<Map<PermissionKind, PermissionStatus>> = _statuses.asStateFlow()

    override suspend fun request(kind: PermissionKind): PermissionStatus {
        if (kind != PermissionKind.microphone) return PermissionStatus.notApplicable
        val status = if (requestMic()) PermissionStatus.granted else PermissionStatus.permanentlyDenied
        _statuses.value = _statuses.value + (kind to status)
        return status
    }
}
