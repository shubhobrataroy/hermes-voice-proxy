package dev.hermesvoice.platform

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.ComponentActivity
import dev.hermesvoice.onboarding.androidPermissionApplies
import dev.hermesvoice.onboarding.mapPermissionStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Android's runtime permissions for the first-run cards: RECORD_AUDIO, NEARBY_WIFI_DEVICES and
 * POST_NOTIFICATIONS (the last two from Android 13). Each is asked only when its card is tapped.
 *
 * The launchers are registered when the activity attaches, which must happen in `onCreate`.
 * Whether a permission was asked before is kept in [prefs], so a refusal for good can be told
 * apart from "never asked" (see [mapPermissionStatus]).
 */
internal class AndroidAppPermissions(
    context: Context,
    private val prefs: android.content.SharedPreferences,
) : AppPermissions {
    private val app = context.applicationContext
    private var activity: ComponentActivity? = null
    private var requesters: Map<PermissionKind, PermissionRequester> = emptyMap()

    private val _statuses = MutableStateFlow(read())
    override val statuses: StateFlow<Map<PermissionKind, PermissionStatus>> = _statuses.asStateFlow()

    fun attach(activity: ComponentActivity) {
        this.activity = activity
        requesters = PermissionKind.entries
            .filter { androidPermissionApplies(it, Build.VERSION.SDK_INT) }
            .associateWith { PermissionRequester(activity, permissionOf(it)) }
        refresh()
    }

    fun detach() {
        activity = null
        requesters = emptyMap()
    }

    override suspend fun request(kind: PermissionKind): PermissionStatus {
        val requester = requesters[kind] ?: return _statuses.value[kind] ?: PermissionStatus.notApplicable
        val before = _statuses.value[kind]
        if (before == PermissionStatus.permanentlyDenied) {
            // The system would not show its dialog any more.
            openAppSettings()
            return before
        }
        requester.request()
        prefs.edit().putBoolean(askedKey(kind), true).apply()
        refresh()
        return _statuses.value[kind] ?: PermissionStatus.notApplicable
    }

    override fun refresh() {
        _statuses.value = read()
    }

    override fun openAppSettings() {
        val intent = Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", app.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        (activity ?: app).startActivity(intent)
    }

    private fun read(): Map<PermissionKind, PermissionStatus> = PermissionKind.entries.associateWith { kind ->
        val applies = androidPermissionApplies(kind, Build.VERSION.SDK_INT)
        val permission = if (applies) permissionOf(kind) else null
        mapPermissionStatus(
            applies = applies,
            granted = permission != null && app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED,
            shouldShowRationale = permission != null &&
                activity?.shouldShowRequestPermissionRationale(permission) == true,
            askedBefore = prefs.getBoolean(askedKey(kind), false),
        )
    }

    private fun askedKey(kind: PermissionKind) = "permission_asked_${kind.name}"

    private fun permissionOf(kind: PermissionKind): String = when (kind) {
        PermissionKind.microphone -> Manifest.permission.RECORD_AUDIO
        PermissionKind.nearbyDevices -> Manifest.permission.NEARBY_WIFI_DEVICES
        PermissionKind.notifications -> Manifest.permission.POST_NOTIFICATIONS
    }
}
