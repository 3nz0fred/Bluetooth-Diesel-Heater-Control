package com.dieselheater.app.ui

import com.dieselheater.app.ui.screens.programCardModel
import com.dieselheater.app.ui.screens.statusText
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

class FixRound1Test {
    private fun snap(phase: String, program: ProgramStatus) = Snapshot(
        seq = 1, link = "connected", demo = false, device = DeviceRef("AA", "Heater"), family = null, familyLabel = null,
        state = HeaterState(powerOn = phase != "standby", phase = phase, mode = "level", setLevel = 5), caps = null,
        statusAge = 1.0, fresh = true, program = program, usage = null, devices = emptyList(), scanning = false, error = null,
    )

    private fun prog(program: String? = null, emergency: String? = null, finishing: String? = null, cooldown: Double? = null) =
        ProgramStatus(program, null, null, null, null, emergency, finishing, cooldown)

    @Test
    fun cooldown_shows_progress_card_model() {
        val m = programCardModel(snap("cooldown", prog(cooldown = 0.4)))
        assertNotNull(m)
        assertTrue(m!!.cooling)
        assertEquals(0.4, m.status.cooldown)
        assertTrue(programCardModel(snap("shutting_down", prog()))!!.cooling)
        assertNull(programCardModel(snap("running", prog())))
        assertNull(programCardModel(snap("standby", prog())))
        // an ending in progress shows its own card, but not while the heater is cooling (app.js)
        assertFalse(programCardModel(snap("running", prog(finishing = "restore")))!!.cooling)
        assertTrue(programCardModel(snap("cooldown", prog(finishing = "stop")))!!.cooling)
        // a failure and the emergency stop always show
        assertFalse(programCardModel(snap("cooldown", prog(finishing = "failed")))!!.cooling)
        assertFalse(programCardModel(snap("cooldown", prog(emergency = "sending")))!!.cooling)
        assertFalse(programCardModel(snap("running", prog(program = "turbo")))!!.cooling)
    }

    @Test
    fun cancelled_drag_discards_the_draft() {
        val d = DragTracker()
        d.begin(grabbed = true)
        assertTrue(d.move(22.0))
        assertFalse(d.move(22.0))                 // no change: no new draft, no tick
        assertTrue(d.cancel())                    // a draft was showing: the view model must drop it
        assertNull(d.end())                       // and nothing is sent afterwards
        // a normal drag sends its last value
        d.begin(true); d.move(21.0); d.move(23.0)
        assertEquals(23.0, d.end())
        // a touch that did not grab the notch never drafts or sends
        d.begin(false)
        assertFalse(d.move(20.0))
        assertNull(d.end())
        assertFalse(d.cancel())
    }

    @Test
    fun pending_target_is_marked_on_the_dial_model() {
        assertEquals("Target 23°\nThermostat", DialMath.targetLine("temperature", 23.0, null, "C", pending = false))
        assertEquals("Target 23° …\nThermostat", DialMath.targetLine("temperature", 23.0, null, "C", pending = true))
        assertEquals("Level 7 …\nManual", DialMath.targetLine("level", null, 7, "C", pending = true))
        assertEquals("Target 73° …\nThermostat", DialMath.targetLine("temperature", 22.8, null, "F", pending = true))
        assertNull(DialMath.targetLine("temperature", null, null, "C", pending = true))
    }

    @Test
    fun status_line_does_not_repeat_the_trackers_standby() {
        assertEquals("", statusText(snap("standby", prog())))
        assertEquals("Heating at level 5", statusText(snap("running", prog())))
    }
}
