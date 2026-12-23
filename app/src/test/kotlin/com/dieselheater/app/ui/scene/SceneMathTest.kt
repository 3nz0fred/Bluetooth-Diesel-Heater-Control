package com.dieselheater.app.ui.scene

import com.dieselheater.core.model.HeaterState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SceneMathTest {
    // a phone: 400 x 850, heater framed between y 120 and 420
    private fun phone(at: Float = 0f, bottoms: FloatArray = FloatArray(4) { 420f }) =
        Camera.frame(at, -0.32f, 0.2f, 0f, 400f, 120f, bottoms, 400f, 850f, narrow = true)

    @Test
    fun the_heater_sits_in_the_free_space() {
        val cam = phone()
        val mid = cam.project(floatArrayOf(0f, 0f, 0f))
        assertEquals(200f, mid[0], 1f)
        assertEquals(270f, mid[1], 1f)
        for (part in PARTS.values) {
            val p = cam.project(part)
            assertTrue(p[0] in 0f..400f && p[1] in 110f..430f, "${p.toList()}")
        }
    }

    @Test
    fun beside_a_pane_it_is_centred_in_its_own_side() {
        val cam = Camera.frame(0f, -0.32f, 0.2f, 80f, 500f, 60f, FloatArray(4) { 500f }, 1000f, 600f, narrow = true)
        assertEquals(290f, cam.project(floatArrayOf(0f, 0f, 0f))[0], 1f)
    }

    @Test
    fun a_section_taller_than_the_screen_holds_the_camera_while_it_scrolls() {
        val tops = floatArrayOf(0f, 900f, 1600f, 2300f)
        val extras = floatArrayOf(200f, 0f, 0f, 0f)          // the first is 200 taller than the 700 screen
        assertEquals(0f, sectionAt(0f, tops, extras), 1e-4f)
        assertEquals(0f, sectionAt(200f, tops, extras), 1e-4f)
        assertEquals(0.5f, sectionAt(550f, tops, extras), 1e-4f)
        assertEquals(1f, sectionAt(900f, tops, extras), 1e-4f)
        assertEquals(3f, sectionAt(9000f, tops, extras), 1e-4f)
        var last = -1f
        for (s in 0..2400 step 10) sectionAt(s.toFloat(), tops, extras).let { assertTrue(it >= last); last = it }
    }

    @Test
    fun a_pane_that_does_not_scroll_stays_on_the_heater() {
        assertEquals(0f, sectionAt(0f, FloatArray(4), FloatArray(4)), 1e-4f)
    }

    @Test
    fun the_parts_follow_the_readings() {
        fun parts(phase: String, mode: String? = "level", gear: Int? = 5, case: Double? = null) =
            heaterParts(HeaterState(phase = phase, mode = mode, gear = gear, caseTemp = case))
        assertEquals(Parts(), heaterParts(null))
        assertTrue(parts("standby").let { it.fan == 0f && it.flame == 0f && it.pump == 0f })
        assertTrue(parts("ignition").let { it.glow == 1f && it.flame in 0.01f..0.2f })
        assertTrue(parts("running").let { it.flame > 0.5f && it.pump > 0f && it.fan > 0.5f })
        assertTrue(parts("running", mode = "ventilation").let { it.flame == 0f && it.pump == 0f && it.fan > 0f })
        assertTrue(parts("cooldown", case = 160.0).let { it.flame == 0f && it.fan > 0f && it.heat > 0.6f })
        assertTrue(parts("running", gear = 10).flame > parts("running", gear = 1).flame)
    }
}
