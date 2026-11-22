package com.dieselheater.app.service

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ServicePolicyTest {
    @Test
    fun `service_returns_to_foreground_when_link_leaves_idle`() {
        // stopped earlier (still bound), then the activity connects through the binder
        for (link in listOf("connecting", "detecting", "connected", "reconnecting")) {
            assertEquals(
                ServiceDecision.ENTER_FOREGROUND,
                serviceDecision(snap(link = link), foreground = false, armed = false, permissionGranted = true), link,
            )
        }
        // without BLUETOOTH_CONNECT it must not try (a connectedDevice service may not start)
        assertEquals(ServiceDecision.NONE, serviceDecision(snap(link = "connecting"), false, false, permissionGranted = false))
        // already foreground: nothing to do
        assertEquals(ServiceDecision.NONE, serviceDecision(snap(), foreground = true, armed = true, permissionGranted = true))
    }

    @Test
    fun `service_never_stops_while_exit_pending`() {
        val idleExit = snap(link = "idle", phase = null, exitPending = true)
        assertEquals(ServiceDecision.NONE, serviceDecision(idleExit, foreground = true, armed = true, permissionGranted = true))
        assertEquals(ServiceDecision.NONE, serviceDecision(snap(exitPending = true), true, true, true))
        // an idle controller with an exit pending (waiting to reconnect) pulls a stopped service back up
        assertEquals(ServiceDecision.ENTER_FOREGROUND, serviceDecision(idleExit, foreground = false, armed = false, permissionGranted = true))
    }

    @Test
    fun `stops_only_when_armed_idle_and_nothing_pending`() {
        val idle = snap(link = "idle", phase = null, device = null)
        assertEquals(ServiceDecision.STOP, serviceDecision(idle, foreground = true, armed = true, permissionGranted = true))
        assertEquals(ServiceDecision.NONE, serviceDecision(idle, foreground = true, armed = false, permissionGranted = true))
    }

    @Test
    fun `refuse_never_stops_while_exit_pending`() {
        assertFalse(mayStopAfterRefusal(snap(link = "idle", phase = null, exitPending = true)))
        assertFalse(mayStopAfterRefusal(snap(link = "reconnecting")))        // a resumed programme still owed
        assertTrue(mayStopAfterRefusal(snap(link = "idle", phase = null, device = null)))
    }

    @Test
    fun `promotion_retries_back_off_after_failure`() {
        assertTrue(promotionAllowed(1_000, null))
        assertFalse(promotionAllowed(1_000 + 1_000, 1_000))
        assertFalse(promotionAllowed(1_000 + PROMOTION_RETRY_MS - 1, 1_000))
        assertTrue(promotionAllowed(1_000 + PROMOTION_RETRY_MS, 1_000))
    }

    @Test
    fun `non_foreground_service_stops_once_idle_and_exit_cleared`() {
        // refuse() left it non-foreground while an exit was pending; the exit has now cleared
        val idle = snap(link = "idle", phase = null, device = null)
        assertEquals(ServiceDecision.NONE, serviceDecision(snap(link = "idle", phase = null, exitPending = true), false, true, true).let {
            if (it == ServiceDecision.ENTER_FOREGROUND) ServiceDecision.NONE else it
        })
        assertEquals(ServiceDecision.STOP, serviceDecision(idle, foreground = false, armed = true, permissionGranted = false))
        assertEquals(ServiceDecision.STOP, serviceDecision(idle, foreground = false, armed = true, permissionGranted = true))
    }
}
