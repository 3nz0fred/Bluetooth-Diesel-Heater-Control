package com.dieselheater.core.usage

import com.dieselheater.core.model.HeaterState
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** In-memory [UsageStore] holding the raw file text (null = no file yet). */
class MemoryUsageStore(var text: String? = null) : UsageStore {
    override fun read(): JsonObject? = text?.let(::parseUsageJson)
    override fun write(all: JsonObject) { text = encodeUsageJson(all) }
}

private fun run(level: Int = 5) = HeaterState(phase = "running", gear = level)
private fun idle() = HeaterState(phase = "standby")

private fun burnOneLitre(t: UsageTracker) {
    t.update(run(10), 0.0)
    var now = 0.0
    val target = 3600.001 / 0.40                   // just over the litre a refill needs
    while (now < target) {
        val step = minOf(10.0, target - now)
        now += step
        t.update(run(10), now)
    }
    assertEquals(1.0, t.usedSinceRefill, 1e-6)
}

class UsageTrackerTest {
    @Test
    fun `test_counts_only_while_running`() {
        val t = UsageTracker(null, "a")
        t.update(idle(), 0.0)
        t.update(idle(), 10.0)
        var s = t.snapshot()
        assertTrue(s.totalRunS == 0.0 && s.sessionRunS == 0.0)
        assertEquals(s.tankL, s.fuelLeftL)
        t.update(run(), 20.0)
        t.update(run(), 30.0)
        s = t.snapshot()
        assertTrue(s.totalRunS == 20.0 && s.sessionRunS == 20.0)
        t.update(run(), 40.0)
        assertEquals(30.0, t.snapshot().totalRunS)
        assertTrue(t.snapshot().fuelLeftL < t.snapshot().tankL)
    }

    @Test
    fun `test_fuel_rate_by_level`() {
        val t = UsageTracker(null, "a")
        t.update(run(1), 0.0)
        assertEquals(0.13, t.snapshot().rateLph!!, 1e-6)
        t.update(run(10), 1.0)
        assertEquals(0.40, t.snapshot().rateLph!!, 1e-6)
        t.setTank(5.0)
        t.setFuelLeft(5.0)
        t.update(run(10), 1000.0) // gap, not counted
        val start = t.snapshot().fuelLeftL
        var now = 1000.0
        repeat(360) {
            now += 10
            t.update(run(10), now)
        }
        assertEquals(0.40, start - t.snapshot().fuelLeftL, 1e-6)
    }

    @Test
    fun `remembers when the heater clock was set`() {
        val store = MemoryUsageStore()
        val t = UsageTracker(store, "A")
        t.save()
        assertNull(t.clockSet)
        assertFalse("clock_set" in store.text!!)
        t.setClock(1346 to 1.7e9)
        assertEquals(1346 to 1.7e9, UsageTracker(store, "A").clockSet)
        assertNull(UsageTracker(store, "B").clockSet)
        for (bad in listOf("\"x\"", "[1346]", "[1440, 1.0]", "[-1, 1.0]", "[true, 1.0]", "[5, \"x\"]", "[5, null]", "[1.5, 1.0]", "{\"a\": 1}")) {
            assertNull(UsageTracker(MemoryUsageStore("{\"A\": {\"clock_set\": $bad}}"), "A").clockSet, bad)
        }
        t.setClock(null)
        assertFalse("clock_set" in store.text!!)
    }

    @Test
    fun `test_gear_wins_over_set_level`() {
        val t = UsageTracker(null, "a")
        t.update(HeaterState(phase = "running", gear = 10, setLevel = 1), 0.0)
        assertEquals(0.40, t.snapshot().rateLph!!, 1e-6)
    }

    @Test
    fun `test_gap_over_15s_not_counted`() {
        val t = UsageTracker(null, "a")
        t.update(run(), 0.0)
        t.update(run(), 16.0)
        assertEquals(0.0, t.snapshot().totalRunS)
        t.update(run(), 31.0) // exactly 15 counts
        assertEquals(15.0, t.snapshot().totalRunS)
    }

    @Test
    fun `test_tank_default_from_heater_setting`() {
        var t = UsageTracker(null, "a")
        t.update(HeaterState(phase = "standby", settings = mutableMapOf("tank_volume" to 1)), 0.0)
        assertEquals(5.0, t.snapshot().tankL)
        t = UsageTracker(null, "b")
        t.update(HeaterState(phase = "standby", settings = mutableMapOf("tank_volume" to 4)), 0.0)
        val s = t.snapshot()
        assertTrue(s.tankL == 20.0 && s.fuelLeftL == 20.0)
        t = UsageTracker(null, "c")
        t.update(idle(), 0.0)
        assertEquals(5.0, t.snapshot().tankL)
    }

    @Test
    fun `test_refill_calibrates_factor`() {
        var t = UsageTracker(null, "a")
        burnOneLitre(t)
        t.refill(1.2)
        val s = t.snapshot()
        assertEquals(1.1, s.factor, 1e-6) // moves halfway towards the measured 1.2
        assertEquals(s.tankL, s.fuelLeftL)
        assertEquals(0.0, t.usedSinceRefill)

        t = UsageTracker(null, "b")
        burnOneLitre(t)
        t.refill(10.0)
        assertEquals(1.25, t.snapshot().factor, 1e-6) // one refill moves it at most 25 %

        t = UsageTracker(null, "c")
        t.update(run(10), 0.0)
        t.update(run(10), 10.0)
        assertTrue(t.usedSinceRefill < 0.2)
        t.refill(3.0)
        assertEquals(1.0, t.snapshot().factor)
    }

    @Test
    fun `test_refill_ignores_zero_and_small_samples`() {
        var t = UsageTracker(null, "z")
        burnOneLitre(t)
        t.refill(0.0) // "0" typed in the litres box: no calibration
        assertEquals(1.0, t.snapshot().factor)
        t = UsageTracker(null, "s")
        t.update(run(10), 0.0)
        for (i in 1 until 140) t.update(run(10), i * 10.0) // about 0.2 L: too little to judge from
        assertTrue(t.usedSinceRefill > 0.15 && t.usedSinceRefill < 1.0)
        t.refill(5.0)
        assertEquals(1.0, t.snapshot().factor)
    }

    @Test
    fun `test_persists_per_device`() {
        val store = MemoryUsageStore()
        val a = UsageTracker(store, "A")
        val b = UsageTracker(store, "B")
        a.update(run(), 0.0)
        a.update(run(), 10.0)
        b.update(idle(), 0.0)
        b.setTank(40.0)
        a.save()
        b.save()
        val a2 = UsageTracker(store, "A")
        val b2 = UsageTracker(store, "B")
        assertEquals(10.0, a2.snapshot().totalRunS)
        assertEquals(10.0, a2.snapshot().sessionRunS)     // the last burn, until the heater lights again
        assertEquals(5.0, a2.snapshot().tankL)
        assertEquals(40.0, b2.snapshot().tankL)
        assertEquals(0.0, b2.snapshot().totalRunS)
        assertEquals(setOf("A", "B"), store.read()!!.keys)
    }

    @Test
    fun `test_low_flag_and_hours_left`() {
        val t = UsageTracker(null, "a")
        t.update(run(5), 0.0)
        t.setFuelLeft(0.5)
        val s = t.snapshot()
        assertTrue(s.fuelPct == 10.0 && s.low)
        assertEquals(Math.round(0.5 / s.rateLph!! * 100) / 100.0, s.hoursLeft!!, 1e-6)
        t.setFuelLeft(4.0)
        assertFalse(t.snapshot().low)
    }

    @Test
    fun `test_corrupt_file_starts_fresh`() {
        val store = MemoryUsageStore("{not json")
        val t = UsageTracker(store, "a")
        val s = t.snapshot()
        assertTrue(s.totalRunS == 0.0 && s.rateLph == null && s.hoursLeft == null)
        t.update(idle(), 0.0)
        t.save()
        assertTrue("a" in store.read()!!)
    }

    @Test
    fun `test_memory_only_never_writes`() {
        val t = UsageTracker(null, "a")
        t.update(run(), 0.0)
        t.update(run(), 10.0)
        t.setTank(10.0)
        t.refill(null)
        t.save() // no store: nothing to write, must not throw
    }

    @Test
    fun `test_setters_clamp`() {
        val t = UsageTracker(null, "a")
        t.update(idle(), 0.0)
        t.setTank(1000.0)
        assertEquals(200.0, t.snapshot().tankL)
        t.setFuelLeft(500.0)
        assertEquals(200.0, t.snapshot().fuelLeftL)
        t.setTank(10.0)
        assertEquals(10.0, t.snapshot().fuelLeftL)
        t.setRates(1.0, 0.01)
        val s = t.snapshot()
        assertTrue(s.lphMin == 0.05 && s.lphMax == 1.0)
        t.update(run(5), 1.0)
        t.resetTotal()
        assertEquals(0.0, t.snapshot().totalRunS)
    }

    @Test
    fun `test_infinity_in_usage_file_is_ignored`() {
        val store = MemoryUsageStore("""{"A": {"total_run_s": Infinity, "fuel_left_l": NaN, "tank_l": 5}}""")
        val snap = UsageTracker(store, "A").snapshot()
        Json.encodeToString(snap) // must stay valid JSON for the UI (throws on non-finite)
        assertEquals(0.0, snap.totalRunS)
    }

    @Test
    fun `test_refill_typo_cannot_drag_calibration_far`() {
        val t = UsageTracker(null, "x")
        burnOneLitre(t)
        t.refill(0.1) // meant 1.0
        assertTrue(t.snapshot().factor >= 0.8)
    }

    @Test
    fun `nan_set_tank_behaves_like_python`() {
        val t = UsageTracker(null, "n")
        t.update(idle(), 0.0)
        t.setTank(Double.NaN)
        assertEquals(200.0, t.snapshot().tankL)
        Json.encodeToString(t.snapshot()) // must not throw
    }

    @Test
    fun `nan_set_fuel_left_behaves_like_python`() {
        val t = UsageTracker(null, "n")
        t.update(idle(), 0.0)
        t.setTank(10.0)
        t.setFuelLeft(Double.NaN)
        assertEquals(10.0, t.snapshot().fuelLeftL) // min(hi, nan) = hi = tank
        Json.encodeToString(t.snapshot())
    }

    @Test
    fun `nan_set_rates_behaves_like_python`() {
        val t = UsageTracker(null, "n")
        t.setRates(Double.NaN, 0.3)
        assertTrue(t.snapshot().lphMin == 0.3 && t.snapshot().lphMax == 2.0) // nan -> 2.0, then swapped
        t.setRates(0.3, Double.NaN)
        assertTrue(t.snapshot().lphMin == 0.3 && t.snapshot().lphMax == 2.0)
        Json.encodeToString(t.snapshot())
    }

    @Test
    fun `nan_refill_behaves_like_python`() {
        val t = UsageTracker(null, "n")
        burnOneLitre(t)
        t.refill(Double.NaN) // NaN > 0 is false: no calibration
        assertEquals(1.0, t.snapshot().factor)
        Json.encodeToString(t.snapshot())
    }

    @Test
    fun `fuel_profiles_weight_and_soot`() {
        val t = UsageTracker(null, "f")
        t.setTank(20.0)
        t.setFuelType("hvo")
        t.update(run(10), 0.0)
        t.update(run(10), 10.0)
        val s = t.snapshot()
        assertEquals("hvo", s.fuelType)
        assertEquals(0.40, s.rateLph!!, 1e-6)
        assertEquals(15.6, s.tankWeightKg, 0.05)
        assertTrue(s.fuelWeightKg < s.tankWeightKg)

        t.setFuelType("diesel")
        for (sec in 25..310 step 15) {
            t.update(run(2), sec.toDouble())
        }
        val sootDiesel = t.snapshot().sootPct
        assertTrue(sootDiesel > 0.0)

        for (sec in 325..385 step 15) {
            t.update(run(10), sec.toDouble(), burnOffActive = true)
        }
        assertTrue(t.snapshot().sootPct < sootDiesel)

        t.resetSoot()
        assertEquals(0.0, t.snapshot().sootPct)
    }

    @Test
    fun `soot_builds_the_same_on_every_fuel`() {
        for ((level, perHour) in listOf(2 to 4.0, 5 to 1.4)) for (fuel in FUEL_PROFILES.keys) {
            val t = UsageTracker(null, "s")
            t.setFuelType(fuel)
            for (sec in 0..600 step 15) t.update(run(level), sec.toDouble())
            assertEquals(perHour / 6, t.sootPct, 1e-9, "$fuel at level $level")
        }
    }

    /** Change in soot in points, and litres burned, both per hour. The same cases as tests/test_usage.py. */
    private fun anHour(level: Int, top: Int = 10, burn: Boolean = false, low: Int = 1): Pair<Double, Double> {
        val t = UsageTracker(null, "s")
        t.setTank(50.0); t.refill()
        for (sec in 0..3600 step 10) t.update(run(2), sec.toDouble())                    // some soot to clear
        t.refill()
        val before = t.snapshot()
        for (sec in 3610..3670 step 10) t.update(run(level), sec.toDouble(), burnOffActive = burn, top = top, low = low)
        val after = t.snapshot()
        return (after.sootPct - before.sootPct) * 3600 / 70 to (before.fuelLeftL - after.fuelLeftL) * 3600 / 70
    }

    @Test
    fun `full power is the same however it was started and on heaters with fewer levels`() {
        val full = anHour(10)
        assertEquals(0.40, full.second, 1e-6)
        assertTrue(full.first < -170, "${full.first}")
        assertEquals(full, anHour(10, burn = true))
        assertEquals(anHour(1), anHour(3, low = 3, top = 9))
        assertEquals(full, anHour(9, low = 3, top = 9))
        assertEquals(full, anHour(6, top = 6))
        assertEquals(anHour(1), anHour(1, top = 6))
        assertTrue(anHour(8).first in -10.0..0.0)
    }

    @Test
    fun `fan only burns nothing`() {
        val t = UsageTracker(null, "v")
        for (sec in 0..600 step 10) t.update(run(8).also { it.mode = "ventilation" }, sec.toDouble())
        val s = t.snapshot()
        assertEquals(listOf(s.tankL, 0.0, 0.0), listOf(s.fuelLeftL, s.totalRunS, s.sootPct))
    }

    // Heating time follows the burn, not the connection (tests/test_usage.py).
    private fun UsageTracker.burn() = snapshot().let { it.sessionRunS to it.sessionEst }

    @Test
    fun `heating time starts again at the next ignition`() {
        val t = UsageTracker(null, "a")
        listOf(idle(), run(), run(), HeaterState(phase = "cooldown"), idle()).forEachIndexed { i, s -> t.update(s, i * 10.0) }
        assertEquals(20.0 to false, t.burn())
        t.update(HeaterState(phase = "ignition"), 50.0)
        t.update(run(), 60.0)
        assertEquals(10.0 to false, t.burn())
        assertEquals(30.0, t.snapshot().totalRunS)
    }

    @Test
    fun `heating time survives closing and reopening the app`() {
        val store = MemoryUsageStore()
        val a = UsageTracker(store, "A")
        a.update(idle(), 5.0, wall = 1000.0)
        a.update(run(), 10.0, wall = 1005.0)
        a.update(run(), 20.0, wall = 1015.0)
        a.save()
        val b = UsageTracker(store, "A")
        b.update(run(), 3.0, wall = 1315.0)
        assertEquals(315.0 to true, b.burn())
        b.update(run(), 13.0, wall = 1325.0)
        assertEquals(325.0 to true, b.burn())
        assertEquals(25.0, b.snapshot().totalRunS)
    }

    @Test
    fun `the end of a burn is saved at once`() {
        val store = MemoryUsageStore()
        val a = UsageTracker(store, "A")
        a.update(idle(), 0.0, wall = 1000.0)
        a.update(run(), 10.0, wall = 1010.0)
        a.update(idle(), 12.0, wall = 1012.0)
        val b = UsageTracker(store, "A")
        b.update(run(), 0.0, wall = 5000.0)
        assertEquals(0.0 to true, b.burn())
    }

    @Test
    fun `a day old or backwards clock gap is never added`() {
        val store = MemoryUsageStore()
        val a = UsageTracker(store, "A")
        a.update(idle(), 0.0, wall = 100_000.0)
        a.update(run(), 10.0, wall = 100_010.0)
        a.save()
        val text = store.text
        fun reopened(wall: Double) = UsageTracker(MemoryUsageStore(text), "A").also { it.update(run(), 0.0, wall = wall) }.burn()
        assertEquals(0.0 to true, reopened(100_010.0 + 25 * 3600))
        assertEquals(10.0 to true, reopened(50_000.0))
        assertEquals(18.0 to false, reopened(100_018.0))
    }

    @Test
    fun `a damaged burn record is ignored`() {
        for (bad in listOf("\"x\"", "[]", "{\"run_s\": \"9\"}", "{\"run_s\": -5, \"at\": 1, \"on\": true, \"est\": false}",
            "{\"run_s\": 5, \"at\": null, \"on\": true, \"est\": false}", "{\"run_s\": 5, \"at\": 1, \"on\": 1, \"est\": false}")) {
            val t = UsageTracker(MemoryUsageStore("{\"A\": {\"total_run_s\": 50, \"burn\": $bad}}"), "A")
            assertEquals(0.0 to false, t.burn(), bad)
            assertEquals(50.0, t.snapshot().totalRunS)
        }
    }
}
