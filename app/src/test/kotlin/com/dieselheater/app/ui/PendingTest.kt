package com.dieselheater.app.ui

import com.dieselheater.core.controller.DeviceRef
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.programs.ProgramStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PendingTest {
    private fun state(phase: String = "running", power: Boolean = true, mode: String = "level", level: Int = 5, temp: Double = 22.0) =
        HeaterState(powerOn = power, phase = phase, mode = mode, setLevel = level, setTemp = temp)

    @Test
    fun heater_counts_as_on_only_while_heating_or_starting() {
        assertTrue(isOn(state("running")))
        assertTrue(isOn(state("ignition")))
        assertFalse(isOn(state("cooldown")))
        assertFalse(isOn(state("standby", power = false)))
        assertFalse(isOn(state("shutting_down")))
        assertFalse(isOn(null))
    }

    @Test
    fun a_pending_value_settles_when_the_heater_reports_it() {
        val p = mapOf(
            "level" to PendingChange(7, 0, "level"),
            "mode" to PendingChange("temperature", 0, "mode"),
            "temp" to PendingChange(23.0, 0, "target"),
            "power" to PendingChange(false, 0, "stop"),
        )
        val r = settle(p, state(phase = "cooldown", power = false, mode = "temperature", level = 7, temp = 23.3), nowMs = 1000)
        assertEquals(setOf("level", "mode", "temp", "power"), r.confirmed)   // temp within 0.6 like app.js
        assertTrue(r.expired.isEmpty())
    }

    @Test
    fun a_pending_value_the_heater_never_reports_expires_after_nine_seconds() {
        val p = mapOf("level" to PendingChange(7, 0, "the heat output to level 7"))
        assertTrue(settle(p, state(level = 5), nowMs = 8_999).let { it.confirmed.isEmpty() && it.expired.isEmpty() })
        val late = settle(p, state(level = 5), nowMs = 9_001)
        assertEquals(listOf("level"), late.expired.map { it.first })
    }

    @Test
    fun disconnect_is_confirmed_only_when_an_ending_is_owed_and_the_heater_is_out_of_range() {
        fun snap(link: String, program: String? = null, finishing: String? = null, exit: Boolean = false) = Snapshot(
            seq = 1, link = link, demo = false, device = DeviceRef("AA", "Heater"), family = null, familyLabel = null,
            state = state(), caps = null, statusAge = 1.0, fresh = true,
            program = ProgramStatus(program, null, "restore", 100.0, 600.0, null, finishing, null),
            usage = null, devices = emptyList(), scanning = false, error = null, exitPending = exit,
        )
        assertNull(disconnectWarning(snap("connected", "turbo")))                 // in range: the ending can still be sent
        assertNull(disconnectWarning(snap("reconnecting")))                       // nothing owed
        val turbo = disconnectWarning(snap("reconnecting", "turbo"))
        assertNotNull(turbo)
        assertEquals(
            "Turbo's end hasn't reached the heater yet — it stays at full power until the app reconnects. Disconnect anyway?",
            turbo,
        )
        assertTrue(disconnectWarning(snap("reconnecting", "burn_off"))!!.startsWith("The burn-off's end hasn't reached the heater yet"))
        assertTrue(disconnectWarning(snap("reconnecting", finishing = "stop"))!!.contains("stop"))
        assertNotNull(disconnectWarning(snap("reconnecting", exit = true)))
    }
}
