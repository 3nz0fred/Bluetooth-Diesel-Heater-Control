package com.dieselheater.app.ui

import com.dieselheater.core.model.cToF
import com.dieselheater.core.model.fToC
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DialMathTest {
    private val range = 8..36

    @Test
    fun fahrenheit_targets_step_whole_degrees() {
        // 22 C is shown as 72 F; one step up is 73 F, converted exactly as app.js does (#17 fix)
        assertEquals(72, cToF(22.0))
        val up = DialMath.nudge(22.0, +1, "F")
        assertEquals(73, cToF(up))
        assertEquals(fToC(73.0), up)
        assertEquals(71, cToF(DialMath.nudge(22.0, -1, "F")))

        // every whole degree F is reachable, one at a time, in both directions
        var t = 22.0
        repeat(25) {
            val n = DialMath.nudge(t, +1, "F")
            assertEquals(cToF(t) + 1, cToF(n), "up from $t")
            t = n
        }
        repeat(50) {
            val n = DialMath.nudge(t, -1, "F")
            assertEquals(cToF(t) - 1, cToF(n), "down from $t")
            t = n
        }
    }

    @Test
    fun fahrenheit_drag_lands_on_whole_degrees() {
        // top of the dial = middle of the range = 22 C = 72 F
        val top = DialMath.targetFromAngle(270f, range, "F")
        assertEquals(fToC(72.0), top)
        assertEquals(72, cToF(top))
        // every angle gives a whole-F value inside the range
        for (deg in 0..359) {
            val c = DialMath.targetFromAngle(deg.toFloat(), range, "F")
            assertEquals(cToF(c), cToF(fToC(cToF(c).toDouble())), "deg $deg")
            assert(c >= 8.0 && c <= 36.0) { "deg $deg -> $c" }
        }
    }

    @Test
    fun celsius_nudges_by_0_5_or_1_as_windows() {
        // Windows: next = round(shown) + dir, whole degrees; a half-degree target snaps to a whole one first
        assertEquals(23.0, DialMath.nudge(22.0, +1, "C"))
        assertEquals(21.0, DialMath.nudge(22.0, -1, "C"))
        assertEquals(24.0, DialMath.nudge(22.5, +1, "C"))   // JS Math.round(22.5) = 23, then +1
        assertEquals(22.0, DialMath.nudge(22.5, -1, "C"))
        assertEquals(21.0, DialMath.nudge(21.5, -1, "C"))   // 21.5 shows as 22, then -1
    }

    @Test
    fun drag_angles_map_onto_the_range_with_the_bottom_gap_snapping_to_the_nearer_end() {
        assertEquals(8.0, DialMath.targetFromAngle(135f, range, "C"))     // start of the arc, lower left
        assertEquals(36.0, DialMath.targetFromAngle(45f, range, "C"))     // end of the arc, lower right
        assertEquals(22.0, DialMath.targetFromAngle(270f, range, "C"))    // straight up: the middle
        assertEquals(8.0, DialMath.targetFromAngle(100f, range, "C"))     // gap, nearer the start
        assertEquals(36.0, DialMath.targetFromAngle(80f, range, "C"))     // gap, nearer the end
        assertEquals(22.0, DialMath.targetFromAngle(-90f, range, "C"))    // negative angles normalise
    }

    @Test
    fun clamp_keeps_a_target_inside_the_range() {
        assertEquals(36.0, DialMath.clamp(40.0, range))
        assertEquals(8.0, DialMath.clamp(3.0, range))
        assertEquals(20.0, DialMath.clamp(20.0, range))
    }

    @Test
    fun display_follows_the_heaters_unit() {
        assertEquals("72", DialMath.formatTarget(22.0, "F"))
        assertEquals("22", DialMath.formatTarget(22.0, "C"))
        assertEquals("71.6", DialMath.formatTemp(22.0, "F"))
        assertEquals("21.4", DialMath.formatTemp(21.4, "C"))
        assertEquals("22", DialMath.formatTemp(22.0, "C"))
    }
}
