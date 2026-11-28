package dev.hermesvoice.onboarding

import dev.hermesvoice.platform.MicOnlyPermissions
import dev.hermesvoice.platform.NoAppPermissions
import dev.hermesvoice.platform.PermissionKind
import dev.hermesvoice.platform.PermissionStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class PermissionMappingTest {
    @Test
    fun androidTwelveHasNoNearbyOrNotificationPermission() {
        assertTrue(androidPermissionApplies(PermissionKind.microphone, 31))
        assertFalse(androidPermissionApplies(PermissionKind.nearbyDevices, 32))
        assertFalse(androidPermissionApplies(PermissionKind.notifications, 32))
        assertTrue(androidPermissionApplies(PermissionKind.nearbyDevices, 33))
        assertTrue(androidPermissionApplies(PermissionKind.notifications, 36))
    }

    @Test
    fun whatAndroidReportsMapsToTheCardState() {
        fun map(applies: Boolean = true, granted: Boolean = false, rationale: Boolean = false, asked: Boolean = false) =
            mapPermissionStatus(applies, granted, rationale, asked)

        assertEquals(PermissionStatus.notApplicable, map(applies = false, granted = true))
        assertEquals(PermissionStatus.granted, map(granted = true))
        assertEquals(PermissionStatus.granted, map(granted = true, asked = true))
        assertEquals(PermissionStatus.notAsked, map())
        // Refused once: Android offers a rationale and will ask again.
        assertEquals(PermissionStatus.denied, map(rationale = true, asked = true))
        // Refused twice or "Don't ask again": no rationale, no dialog.
        assertEquals(PermissionStatus.permanentlyDenied, map(asked = true))
        // A rationale without our own record (data cleared) still means it can be asked.
        assertEquals(PermissionStatus.denied, map(rationale = true))
    }

    @Test
    fun onlyApplicableCardsAreShownInAFixedOrder() {
        val statuses = mapOf(
            PermissionKind.notifications to PermissionStatus.notAsked,
            PermissionKind.nearbyDevices to PermissionStatus.notApplicable,
            PermissionKind.microphone to PermissionStatus.granted,
        )
        assertEquals(listOf(PermissionKind.microphone, PermissionKind.notifications), visiblePermissionCards(statuses))
        assertEquals(emptyList(), visiblePermissionCards(NoAppPermissions.statuses.value))
    }

    @Test
    fun micOnlyPlatformsAskForTheMicrophoneAndHideTheRest() = runTest {
        var answer = false
        val p = MicOnlyPermissions { answer }
        assertEquals(listOf(PermissionKind.microphone), visiblePermissionCards(p.statuses.value))
        assertEquals(PermissionStatus.notAsked, p.statuses.value[PermissionKind.microphone])
        assertEquals(PermissionStatus.permanentlyDenied, p.request(PermissionKind.microphone))
        answer = true
        assertEquals(PermissionStatus.granted, p.request(PermissionKind.microphone))
        assertEquals(PermissionStatus.notApplicable, p.request(PermissionKind.notifications))
    }
}
