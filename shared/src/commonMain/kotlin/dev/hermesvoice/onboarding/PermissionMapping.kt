package dev.hermesvoice.onboarding

import dev.hermesvoice.platform.PermissionKind
import dev.hermesvoice.platform.PermissionStatus

/** Android 13 (Tiramisu): the first release with NEARBY_WIFI_DEVICES and POST_NOTIFICATIONS. */
const val ANDROID_TIRAMISU = 33

/** Whether Android [sdk] has a runtime permission for [kind] at all. */
fun androidPermissionApplies(kind: PermissionKind, sdk: Int): Boolean = when (kind) {
    PermissionKind.microphone -> true
    PermissionKind.nearbyDevices, PermissionKind.notifications -> sdk >= ANDROID_TIRAMISU
}

/**
 * What a permission card shows, from what Android reports.
 *
 * Android does not say "refused for good" directly. After a refusal it offers a rationale
 * (`shouldShowRequestPermissionRationale` is true); after the second refusal, or "Don't ask
 * again", it stops offering one and also stops showing the dialog. So a permission that is not
 * granted, has been asked for before, and has no rationale is permanently denied, and only the
 * app's settings page can change it.
 */
fun mapPermissionStatus(
    applies: Boolean,
    granted: Boolean,
    shouldShowRationale: Boolean,
    askedBefore: Boolean,
): PermissionStatus = when {
    !applies -> PermissionStatus.notApplicable
    granted -> PermissionStatus.granted
    shouldShowRationale -> PermissionStatus.denied
    !askedBefore -> PermissionStatus.notAsked
    else -> PermissionStatus.permanentlyDenied
}

/** The cards the Permissions step shows: those that apply here, in a fixed order. */
fun visiblePermissionCards(statuses: Map<PermissionKind, PermissionStatus>): List<PermissionKind> =
    PermissionKind.entries.filter { (statuses[it] ?: PermissionStatus.notApplicable) != PermissionStatus.notApplicable }
