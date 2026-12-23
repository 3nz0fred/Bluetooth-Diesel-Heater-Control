package com.dieselheater.core.usage

import com.dieselheater.core.config.AppConfig
import com.dieselheater.core.model.HeaterState
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** The fuel and soot switch, and how the old themes carry over (twin of test_look_and_tracking.py). */
class TrackingSwitchTest {
    private fun burn(t: UsageTracker, start: Double): Double {
        for (i in 0 until 720) t.update(HeaterState(phase = "running", gear = 2), start + i * 10)
        return start + 7200
    }

    @Test
    fun `off shows a full tank and a clean burner and works nothing out`() {
        val t = UsageTracker(null, "a", 15.0)
        t.setTank(5.0)
        t.setFuelLeft(0.5)
        val now = burn(t, 0.0)
        val used = t.usedSinceRefill
        val soot = t.sootPct
        val run = t.totalRunS
        assertTrue(t.snapshot().low && soot > 0)
        t.tracking = false
        burn(t, now)
        val s = t.snapshot()
        assertEquals(listOf(5.0, 100.0, 0.0), listOf(s.fuelLeftL, s.fuelPct, s.sootPct))
        assertFalse(s.low || s.sootDue || s.tracking)
        assertNull(s.rateLph)
        assertNull(s.hoursLeft)
        assertEquals(used, t.usedSinceRefill)
        assertEquals(soot, t.sootPct)
        assertTrue(t.totalRunS > run)
        t.tracking = true
        assertTrue(t.snapshot().fuelLeftL < 5 && t.snapshot().sootPct > 0)
    }

    private fun look(json: String?) = AppConfig.load(json).let { listOf(it.lookMode, it.lookColour, it.lookSurface) }

    @Test
    fun `old themes carry over and a chosen look stays`() {
        assertEquals(listOf("system", "slate", "glass"), look(null))
        assertEquals(listOf("system", "slate", "flat"), look("""{"theme": "system"}"""))
        assertEquals(listOf("light", "ember", "glass"), look("""{"theme": "glass_light"}"""))
        assertEquals(listOf("black", "custom", "glass"), look("""{"theme": "neon", "neon_accent": "#12ab34"}"""))
        assertEquals("#12ab34", AppConfig.load("""{"theme": "neon", "neon_accent": "#12ab34"}""").lookCustom)
        assertEquals(listOf("black", "ocean", "flat"),
            look("""{"theme": "light", "look_mode": "black", "look_colour": "ocean", "look_surface": "flat"}"""))
    }
}
