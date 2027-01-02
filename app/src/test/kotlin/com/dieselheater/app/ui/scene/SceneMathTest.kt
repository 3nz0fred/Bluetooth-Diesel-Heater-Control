package com.dieselheater.app.ui.scene

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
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
    fun one_swipe_moves_one_section() {
        val tops = floatArrayOf(0f, 800f, 1600f, 2400f)
        val flat = FloatArray(4)
        fun stop(from: Float, now: Float, v: Float, extras: FloatArray = flat, t: FloatArray = tops) = stageStop(from, now, v, t, extras, 60f, 800f)
        assertEquals(800f, stop(0f, 90f, 0f))                 // a short slow drag is enough
        assertEquals(800f, stop(0f, 30f, 900f))               // and so is a flick
        assertEquals(800f, stop(0f, 300f, 20_000f))           // however hard: one section
        assertEquals(800f, stop(1600f, 1500f, -3_000f))
        assertEquals(0f, stop(0f, 20f, 0f))                   // a touch that hardly moved goes back
        assertEquals(0f, stop(0f, 300f, -900f))               // changed their mind
        assertEquals(2400f, stop(2400f, 2400f, 5_000f))
        assertEquals(0f, stop(0f, 0f, -5_000f))
        assertEquals(1600f, stop(760f, 880f, 900f))           // swiped again just before it had settled on 800
    }

    @Test
    fun a_tall_section_scrolls_to_its_end_before_the_next() {
        val tops = floatArrayOf(0f, 1300f, 2100f, 2900f)
        val extras = floatArrayOf(500f, 0f, 0f, 0f)
        fun stop(from: Float, now: Float, v: Float) = stageStop(from, now, v, tops, extras, 60f, 800f)
        assertEquals(500f, stop(0f, 200f, 9_000f))
        assertEquals(500f, stop(0f, 200f, 500f))              // a gentle flick shows the rest of it too
        assertEquals(500f, stop(0f, 200f, 0f))                // and a finger that stopped before it lifted
        assertEquals(0f, stop(500f, 300f, 0f))
        assertEquals(500f, stop(0f, 640f, 0f))                // dragged past its end: the end first
        assertEquals(0f, stop(0f, 30f, 0f))                   // a touch that hardly moved goes back
        assertEquals(0f, stop(500f, 300f, -500f))
        assertEquals(1300f, stop(500f, 640f, 500f))
        assertEquals(500f, stop(1300f, 1200f, -500f))
    }

    @Test
    fun a_very_tall_section_moves_by_a_screen_a_swipe() {
        val tops = floatArrayOf(0f, 2900f, 3700f, 4500f)
        val extras = floatArrayOf(2100f, 0f, 0f, 0f)
        fun stop(from: Float, now: Float, v: Float) = stageStop(from, now, v, tops, extras, 60f, 800f)
        assertEquals(720f, stop(0f, 200f, 5_000f))            // nine tenths, so nothing is skipped
        assertEquals(1440f, stop(720f, 900f, 5_000f))
        assertEquals(2100f, stop(1440f, 1600f, 5_000f))
        assertEquals(1380f, stop(2100f, 1900f, -5_000f))
    }

    @Test
    fun the_picture_scrolls_away_with_a_section_taller_than_the_screen() {
        fun y(at: Float, lift: Float) = Camera.frame(at, -0.32f, 0.2f, 0f, 400f, 100f, FloatArray(4) { 500f }, 400f, 900f, true, lift).project(floatArrayOf(0f, 0f, 0f))[1]
        assertEquals(y(0f, 0f) - 250f, y(0f, 250f), 1f)
        assertEquals(y(1f, 0f), y(1f, 250f), 1f)              // the next section is not moved
    }

    @Test
    fun sections_that_share_the_last_screen_do_not_hold_a_swipe_back() {
        val tops = floatArrayOf(0f, 500f, 700f, 700f)          // the last two both end the pane
        fun stop(from: Float, now: Float, v: Float) = stageStop(from, now, v, tops, FloatArray(4), 60f, 800f)
        assertEquals(500f, stop(700f, 600f, -900f))
        assertEquals(700f, stop(500f, 600f, 900f))
        assertEquals(0f, stop(0f, 0f, 900f))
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
        assertTrue(parts("ignition").let { it.glow == 1f && it.flame == 0f && it.pump == 0f })
        assertTrue(parts("running").let { it.flame > 0.5f && it.pump > 0f && it.fan > 0.5f })
        assertTrue(parts("running", mode = "ventilation").let { it.flame == 0f && it.pump == 0f && it.fan > 0f })
        assertTrue(parts("cooldown", case = 160.0).let { it.flame == 0f && it.fan > 0f && it.heat > 0.6f })
        assertTrue(parts("running", gear = 10).flame > parts("running", gear = 1).flame)
    }

    /** Alike blades that move half a gap or more between two pictures seem to turn the other way. */
    @Test
    fun the_fan_never_looks_as_if_it_turns_backwards() {
        for (fps in listOf(60, 30, 20, 10)) for (v in 1..20) assertTrue(fanTurn(1f / fps, v / 20f) in 0.0001f..BLADE_GAP * 0.3001f)
        for (fps in listOf(60, 30)) {       // steady at the usual rates, and faster with the heater's fan
            val speeds = (1..19).map { fanTurn(1f / fps, it / 20f) }
            assertEquals(speeds.sorted().distinct(), speeds)
        }
    }

    /** The same cases as tests/test_heater_picture.py in the Windows app. */
    @Test
    fun a_part_is_drawn_as_the_heater_reports_it_or_not_made_up() {
        fun case(phase: String, pump: Boolean? = null, glow: Boolean? = null): List<Any?> {
            val s = HeaterState(phase = phase, gear = 5, pumpOn = pump, glowOn = glow)
            val p = heaterParts(s)
            val w = partWords(s, p)
            return listOf(p.pump > 0, p.glow > 0.3f, p.flame > 0, w["Fuel pump"], w["Glow plug"], w["Burner"])
        }
        assertEquals(listOf(false, true, false, "Not reported", "On", "Lighting"), case("ignition"))
        assertEquals(listOf(false, true, false, "Off", "On", "Lighting"), case("ignition", false, true))
        assertEquals(listOf(true, true, true, "Running", "On", "Lighting"), case("ignition", true, true))
        assertEquals(listOf(true, false, true, "Running", "Off", "Lighting"), case("ignition", true, false))
        assertEquals(listOf(false, false, false, "Off", "Not reported", "Off"), case("self_test"))
        assertEquals(listOf(true, false, true, "Running", "Off", "Level 5"), case("running"))
        assertEquals(listOf(false, false, true, "Off", "Off", "Level 5"), case("running", false))
        assertEquals(listOf(true, false, false, "Running", "Off", "Off"), case("priming"))
        assertEquals(listOf(false, false, false, "Not reported", "Not reported", "Not reported"), case("unknown"))      // Webasto Cronus never says
        assertEquals(listOf(true, false, false, "Running", "Not reported", "Not reported"), case("unknown", true))
    }

    @Test
    fun the_air_only_ever_moves_forward() {
        var at = 0f
        repeat(40_000) {
            val next = airMove(at, 1f / 30, 0.5f + 0.5f * kotlin.math.sin(it / 50f))
            assertTrue((next - at + AIR_ROUND) % AIR_ROUND in 0f..0.107f)
            at = next
        }
    }

    /** In dp: a phone upright, its picture [room] high, and the heater turned to every angle a finger can. */
    private fun everyAngle(w: Float, h: Float, room: Float, narrow: Boolean, check: (Offset, Rect, List<Rect>, Rect, String) -> Unit) {
        val top = 100f
        for (turn in -13..11) {
            val cam = Camera.frame(0f, turn / 10f, 0.2f, 0f, w, top, FloatArray(4) { top + room }, w, h, narrow)
            fun at(p: FloatArray) = cam.project(p).let { Offset(it[0], it[1]) }
            val words = Size(62f, 28f)
            val others = listOf(TANK_MARK to true, SOOT_MARK to false).mapNotNull { (m, above) -> estimateSpot(at(m), at(TANK_FOOT), above, words, w, top + room, 1f)?.box }
            val area = Rect(0f, top, w, top + room)
            val p = at(PARTS.getValue("Fuel pump"))
            check(p, pumpSpot(p, Size(50f, 28f), area, others, 1f), others, area, "$w x $h, room $room, turn $turn")
        }
    }

    @Test
    fun `the pump's label shows at every angle and runs into no other`() {
        var beside = 0
        val astray = mutableListOf<String>()
        for ((w, h, narrow) in listOf(Triple(360f, 740f, true), Triple(412f, 915f, true), Triple(480f, 900f, true), Triple(700f, 500f, false)))
            for (room in listOf(170f, 200f, 240f, 280f, 340f, 420f)) everyAngle(w, h, room, narrow) { p, box, others, area, run ->
                assertTrue(box.left >= area.left && box.top >= area.top && box.right <= area.right && box.bottom <= area.bottom, "$run: $box outside $area")
                others.forEach { assertTrue(!box.overlaps(it), "$run: $box over $it") }
                assertTrue(!box.contains(p), "$run: covers the pump")
                val far = maxOf(box.left - p.x, p.x - box.right, 0f) + maxOf(box.top - p.y, p.y - box.bottom, 0f)
                if (far > 70f) astray += "$run: $far"
                if (box.top <= p.y) beside++
            }
        assertEquals(emptyList<String>(), astray, "too far from the pump")
        assertTrue(beside > 50, "never needed to go beside the pump")
    }
}
