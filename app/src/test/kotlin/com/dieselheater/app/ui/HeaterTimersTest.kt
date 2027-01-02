package com.dieselheater.app.ui

import com.dieselheater.app.ui.components.phaseStep
import com.dieselheater.app.ui.screens.modeHelp
import com.dieselheater.core.model.Timer
import com.dieselheater.core.model.TimerSpec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The same rules as the Windows app's timer card (tests/test_timers_js.py). */
class HeaterTimersTest {
    private val week = TimerSpec(7, perDay = true, once = true)

    @Test
    fun overnight_rule_is_specific_to_bd39() {
        val night = listOf(Timer(enabled = true, on = 1320, off = 360))
        val spec = TimerSpec(3, chooseDays = true)
        assertTrue("same day" in timerProblem(spec, night, "HCALORY2")!!)
        assertNull(timerProblem(spec, night, "HCALORY12"))
        assertNull(timerProblem(spec, listOf(night.first().copy(enabled = false)), "HCALORY2"))
    }

    @Test
    fun nothing_is_made_up_before_the_heater_reports() {
        assertNull(startingTimers(week, null))
        val blank = startingTimers(week.copy(reported = false), null)!!
        assertEquals(7, blank.size)
        assertFalse(blank.any { it.enabled })
        assertEquals(listOf(Timer(true, 3, 60, 120)), startingTimers(week, listOf(Timer(true, 3, 60, 120))))
    }

    @Test
    fun an_unfinished_timer_cannot_be_saved() {
        val on = Timer(enabled = true, on = 60, off = 60)
        assertTrue("differ" in timerProblem(week, listOf(on))!!)
        assertTrue(timerProblem(week, listOf(on))!!.startsWith("Monday"))
        assertNull(timerProblem(week, listOf(on.copy(enabled = false))))
        val modes = TimerSpec(2, modes = listOf("level"), runTime = true)
        assertTrue("choose" in timerProblem(modes, listOf(on))!!)
        assertTrue("level" in timerProblem(modes, listOf(on.copy(mode = "level")))!!)
        assertNull(timerProblem(modes, listOf(on.copy(mode = "level", value = 5))))
    }

    @Test
    fun picked_times_follow_the_heaters_own_steps() {
        assertEquals(390, toStep(392, 5))
        assertEquals(392, toStep(392, 1))
        assertEquals(1435, toStep(1439, 5))          // never past midnight
    }

    @Test
    fun new_modes_and_phases_have_names() {
        for (m in listOf("start_stop", "cleaning")) {
            assertFalse(modeName(m) == m)
            assertNotNull(modeHelp(m))
        }
        assertEquals(0, phaseStep("waiting"))
        assertEquals(3, phaseStep("cleaning"))
        assertEquals("Target 21°\nAuto start/stop", DialMath.targetLine("start_stop", 21.0, null, "C", false))
    }
}
