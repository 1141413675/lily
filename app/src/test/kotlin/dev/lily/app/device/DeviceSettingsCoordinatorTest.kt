package dev.lily.app.device

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSettingsCoordinatorTest {

    private class FakePermissions(
        var calendar: Boolean = false,
        var notification: Boolean = false,
        var microphone: Boolean = false,
        var failCalendar: Boolean = false,
        var failNotification: Boolean = false,
        var failMicrophone: Boolean = false,
    ) : DevicePermissionGateway {
        override suspend fun calendarGranted(): Boolean {
            if (failCalendar) error("calendar unavailable")
            return calendar
        }

        override suspend fun notificationAccessGranted(): Boolean {
            if (failNotification) error("notification unavailable")
            return notification
        }

        override fun microphoneGranted(): Boolean {
            if (failMicrophone) error("microphone unavailable")
            return microphone
        }
    }

    private fun coordinator(permissions: FakePermissions) =
        DeviceSettingsCoordinator(permissions, deviceModel = "Test Phone", androidRelease = "15")

    @Test
    fun initialStateIsSafeAndCarriesDeviceInfo() {
        val state = coordinator(FakePermissions()).state.value

        assertFalse(state.calendarGranted)
        assertFalse(state.notificationGranted)
        assertFalse(state.microphoneGranted)
        assertTrue(state.photoPickerAvailable)
        assertEquals("Test Phone", state.deviceModel)
        assertEquals("15", state.androidRelease)
    }

    @Test
    fun refreshLoadsEveryPermissionCombination() = runBlocking {
        for (calendar in listOf(false, true)) {
            for (notification in listOf(false, true)) {
                for (microphone in listOf(false, true)) {
                    val coordinator = coordinator(
                        FakePermissions(calendar = calendar, notification = notification, microphone = microphone),
                    )
                    coordinator.refresh()
                    val state = coordinator.state.value
                    assertEquals("calendar=$calendar notification=$notification microphone=$microphone", calendar, state.calendarGranted)
                    assertEquals("calendar=$calendar notification=$notification microphone=$microphone", notification, state.notificationGranted)
                    assertEquals("calendar=$calendar notification=$notification microphone=$microphone", microphone, state.microphoneGranted)
                    assertTrue(state.photoPickerAvailable)
                }
            }
        }
    }

    @Test
    fun notificationRefreshKeepsOtherPermissionsUnchanged() = runBlocking {
        val permissions = FakePermissions(calendar = true, notification = false, microphone = true)
        val coordinator = coordinator(permissions)
        coordinator.refresh()

        permissions.notification = true
        coordinator.refreshNotificationAccess()

        assertTrue(coordinator.state.value.calendarGranted)
        assertTrue(coordinator.state.value.notificationGranted)
        assertTrue(coordinator.state.value.microphoneGranted)

        permissions.notification = false
        coordinator.refreshNotificationAccess()

        assertTrue(coordinator.state.value.calendarGranted)
        assertFalse(coordinator.state.value.notificationGranted)
        assertTrue(coordinator.state.value.microphoneGranted)
    }

    @Test
    fun refreshLoadsAllGrantedStates() = runBlocking {
        val permissions = FakePermissions(calendar = true, notification = true, microphone = true)
        val coordinator = coordinator(permissions)

        coordinator.refresh()

        val state = coordinator.state.value
        assertTrue(state.calendarGranted)
        assertTrue(state.notificationGranted)
        assertTrue(state.microphoneGranted)
        assertTrue(state.photoPickerAvailable)
    }

    @Test
    fun permissionResultsOnlyUpdateTheirOwnRow() = runBlocking {
        val coordinator = coordinator(
            FakePermissions(calendar = false, notification = true, microphone = false),
        )
        coordinator.refresh()

        coordinator.setCalendarGranted(true)
        assertTrue(coordinator.state.value.calendarGranted)
        assertTrue(coordinator.state.value.notificationGranted)
        assertFalse(coordinator.state.value.microphoneGranted)

        coordinator.setMicrophoneGranted(true)
        assertTrue(coordinator.state.value.calendarGranted)
        assertTrue(coordinator.state.value.notificationGranted)
        assertTrue(coordinator.state.value.microphoneGranted)
    }

    @Test
    fun failedCalendarReadDoesNotGrantOrBreakOtherRows() = runBlocking {
        val permissions = FakePermissions(
            calendar = true,
            notification = true,
            microphone = true,
            failCalendar = true,
        )
        val coordinator = coordinator(permissions)

        coordinator.refresh()

        assertFalse(coordinator.state.value.calendarGranted)
        assertTrue(coordinator.state.value.notificationGranted)
        assertTrue(coordinator.state.value.microphoneGranted)
    }

    @Test
    fun failedNotificationAndMicrophoneReadStayUngranted() = runBlocking {
        val permissions = FakePermissions(
            calendar = true,
            notification = true,
            microphone = true,
            failNotification = true,
            failMicrophone = true,
        )
        val coordinator = coordinator(permissions)

        coordinator.refresh()

        assertTrue(coordinator.state.value.calendarGranted)
        assertFalse(coordinator.state.value.notificationGranted)
        assertFalse(coordinator.state.value.microphoneGranted)
    }
}
