package com.dieselheater.app.service

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class WakePolicyTest {
    @Test
    fun `held_while_heating`() {
        assertTrue(shouldHoldWakeLock(snap()))
        assertTrue(shouldHoldWakeLock(snap(phase = "ignition")))
        assertTrue(shouldHoldWakeLock(snap(phase = "cooldown", powerOn = false)))   // still cooling: not confirmed off
        assertTrue(shouldHoldWakeLock(snap(link = "reconnecting")))                  // last seen running
    }

    @Test
    fun `held_while_programme_or_exit_pending_even_out_of_range`() {
        assertTrue(shouldHoldWakeLock(snap(link = "reconnecting", phase = "off", program = "turbo", remainingS = 60.0)))
        assertTrue(shouldHoldWakeLock(snap(link = "reconnecting", phase = "off", exitPending = true)))
        assertTrue(shouldHoldWakeLock(snap(phase = "off", emergency = "sending")))
        assertTrue(shouldHoldWakeLock(snap(phase = "off", finishing = "restore")))
        assertTrue(shouldHoldWakeLock(snap(phase = "off", finishing = "stop")))
        assertTrue(shouldHoldWakeLock(snap(phase = "off", exitPending = true)))
    }

    @Test
    fun `released_when_off_and_idle`() {
        assertFalse(shouldHoldWakeLock(snap(phase = "off")))
        assertFalse(shouldHoldWakeLock(snap(phase = "standby")))
        assertFalse(shouldHoldWakeLock(snap(link = "reconnecting", phase = "off")))
        assertFalse(shouldHoldWakeLock(snap(phase = "off", finishing = "failed")))   // gave up: nothing left to send
        assertFalse(shouldHoldWakeLock(snap(phase = "off", emergency = "confirmed")))
        assertFalse(shouldHoldWakeLock(snap(link = "idle", phase = null, device = null)))
        assertFalse(shouldHoldWakeLock(snap(link = "idle", phase = "running", program = "turbo", exitPending = true)))
    }

    @Test
    fun `unrecognised_heater_does_not_hold_the_wake_lock`() {
        // M1: connected, no protocol answered, nothing owed
        assertFalse(shouldHoldWakeLock(snap(phase = null)))
        assertFalse(shouldHoldWakeLock(snap(phase = null, error = "Connected, but the device didn't answer")))
    }

    @Test
    fun `resumed_programme_waiting_for_an_unidentified_heater_holds_it`() {
        assertTrue(shouldHoldWakeLock(snap(link = "reconnecting", phase = null, program = "turbo", remainingS = 300.0, totalS = 900.0)))
        assertTrue(shouldHoldWakeLock(snap(link = "reconnecting", phase = null, exitPending = true, finishing = "restore")))
    }
}
