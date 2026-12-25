package com.dieselheater.core.sim

import com.dieselheater.core.config.AppConfig
import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.model.Timer
import com.dieselheater.core.model.WallClock
import com.dieselheater.core.protocols.DemoProtocol
import com.dieselheater.core.protocols.Detect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDateTime

private const val NOON = 12 * 60

/** The demo heater offers the features of every heater family. The same cases as tests/test_demo_features.py. */
class DemoFeaturesTest {
    /** The demo protocol talking straight to the simulated heater, at a clock the test sets. */
    private class Demo(cabin: Double = 11.5) {
        var now: LocalDateTime = at(0, NOON)
        val clock = WallClock { now }
        val sim = SimHeater(cabin = cabin, clock = clock)
        val p = DemoProtocol(clock = clock)
        init { after(0.1) }

        fun at(day: Int, minutes: Int): LocalDateTime = LocalDateTime.of(2026, 1, 5 + day, minutes / 60, minutes % 60)   // 5 January 2026: a Monday
        fun poll(): HeaterState {
            for (f in sim.handle(p.statusRequest())) {
                assertEquals(f.size, p.frameLength(f.copyOf(6)))
                p.parse(f)
            }
            return p.state
        }
        fun send(frames: List<ByteArray>): HeaterState { frames.forEach { sim.handle(it) }; return poll() }
        fun after(seconds: Double): HeaterState { sim.advance(seconds); return poll() }
        fun goTo(day: Int, minutes: Int): HeaterState { now = at(day, minutes); return after(1.0) }
    }

    @Test
    fun `offers every mode and priming and timers`() {
        val caps = Demo().p.capabilities()
        assertEquals(listOf("level", "temperature", "ventilation", "boost", "start_stop", "cleaning"), caps.modes)
        assertTrue(caps.supportsPriming && caps.timers!!.chooseDays)
        assertEquals(listOf("level", "temperature"), caps.timers!!.modes)
    }

    @Test
    fun `every setting reports and takes a value`() {
        val d = Demo()
        for (spec in d.p.capabilities().settings) {
            if (spec.kind == "action") { d.send(d.p.cmdSetting(spec.key, 0)); continue }
            val old = d.p.state.settings.getValue(spec.key)
            val choices = spec.options?.map { it.first } ?: if (spec.kind == "bool") listOf(0, 1) else listOf(spec.min!!, spec.max!!)
            assertTrue(old in choices || spec.kind == "int", spec.key)
            val new = choices.first { it != old }
            assertEquals(new, d.send(d.p.cmdSetting(spec.key, new)).settings[spec.key], spec.key)
            d.send(d.p.cmdSetting(spec.key, old))
        }
        val keys = d.p.capabilities().settings.map { it.key }.toSet()
        assertTrue(keys.containsAll(listOf("gear_comp", "rf433", "startup_temp_diff", "shutdown_temp_diff", "high_altitude",
            "altitude_correction", "co_shutoff", "co_limit", "wifi", "sound", "max_heat", "reset_fuel", "sync_clock")))
        assertTrue(keys.none { it.startsWith("timer_") })                  // the timer card replaces them
    }

    @Test
    fun `readings follow the heater`() {
        val d = Demo()
        val info = d.poll().info
        assertEquals(listOf("0 rpm", "0.0 Hz", "0.0 W"), listOf(info["Fan speed"], info["Fuel pump"], info["Glow plug"]))
        assertTrue(info.keys.containsAll(listOf("Intake temp", "Outlet temp", "Fuel level", "Fuel used", "Heater run time",
            "Ignitions", "Firmware", "Serial number", "Rated power", "Heater clock", "Part number")))
        d.send(d.p.cmdPower(true))
        assertEquals("95.0 W", d.after(6.0).info["Glow plug"])
        val s = d.after(30.0)
        assertEquals("running", s.phase)
        assertTrue(s.info.getValue("Fan speed").substringBefore(' ').toInt() > 1000)
        assertEquals("0.0 W", s.info["Glow plug"])
    }

    @Test
    fun `boost only while running and ends with the run`() {
        val d = Demo()
        assertThrows<IllegalArgumentException> { d.p.cmdMode("boost") }
        d.send(d.p.cmdPower(true))
        d.after(30.0)
        assertEquals("boost", d.send(d.p.cmdMode("boost")).mode)
        d.send(d.p.cmdPower(false))
        val s = d.after(60.0)
        assertEquals(Triple("standby", "level", 5), Triple(s.phase, s.mode, s.setLevel))
    }

    @Test
    fun `clean-out runs then stops by itself`() {
        val d = Demo()
        var s = d.send(d.p.cmdMode("cleaning"))
        assertEquals(Triple("cleaning", "cleaning", true), Triple(s.phase, s.mode, s.powerOn))
        assertThrows<IllegalArgumentException> { d.p.cmdMode("level") }
        assertEquals("cooldown", d.after(CLEANING_S).phase)
        s = d.after(60.0)
        assertEquals("standby" to "level", s.phase to s.mode)
    }

    @Test
    fun `automatic start and stop waits for the room to cool`() {
        val d = Demo(cabin = 21.0)
        d.send(d.p.cmdMode("start_stop"))
        var s = d.send(d.p.cmdTemp(20.0) + d.p.cmdPower(true))
        assertEquals("start_stop" to 20.0, s.mode to s.setTemp)
        d.sim.cabin = 26.0
        d.after(30.0)
        s = d.after(45.0)
        assertEquals("waiting" to true, s.phase to s.powerOn)
        d.sim.cabin = 10.0
        assertEquals("self_test", d.after(1.0).phase)
        d.sim.cabin = 26.0
        d.after(80.0)
        assertEquals("standby", d.send(d.p.cmdPower(false)).phase)
    }

    @Test
    fun `fan only level changes the fan not the target`() {
        val d = Demo()
        d.send(d.p.cmdMode("ventilation"))
        val slow = d.send(d.p.cmdLevel(2)).info["Fan speed"]
        val s = d.send(d.p.cmdLevel(9))
        assertEquals(9 to 22.0, s.setLevel to s.setTemp)
        assertNotEquals(slow, s.info["Fan speed"])
    }

    @Test
    fun `priming counts down and can be stopped`() {
        val d = Demo()
        var s = d.send(d.p.cmdPrime(true))
        assertEquals(Triple("priming", PRIMING_S.toInt(), false), Triple(s.phase, s.primingRemainingS, s.powerOn))
        assertNotEquals("0.0 Hz", s.info["Fuel pump"])
        assertEquals(PRIMING_S.toInt() - 10, d.after(10.0).primingRemainingS)
        s = d.send(d.p.cmdPrime(false))
        assertEquals("standby" to null, s.phase to s.primingRemainingS)
        d.send(d.p.cmdPrime(true))
        assertEquals("standby", d.after(PRIMING_S + 1).phase)
        d.send(d.p.cmdPrime(true))
        assertEquals("standby", d.send(d.p.cmdPower(false)).phase)        // the emergency stop
    }

    private val timer = Timer(enabled = true, days = 1, on = NOON + 5, off = NOON + 65, mode = "temperature", value = 25)

    @Test
    fun `a timer starts and stops the demo heater`() {
        val d = Demo()
        assertEquals(listOf(25), d.send(d.p.cmdTimers(listOf(timer))).timers!!.map { it.value })
        assertEquals("standby", d.goTo(1, NOON + 5).phase)                // Tuesday: not its day
        var s = d.goTo(0, NOON + 5)
        assertEquals(listOf<Any?>("self_test", "temperature", 25.0, 60), listOf(s.phase, s.mode, s.setTemp, s.remainingMin))
        d.after(30.0)
        s = d.goTo(0, NOON + 65)
        assertEquals("cooldown", s.phase)
        assertNull(s.remainingMin)
    }

    @Test
    fun `a one-time timer switches itself off and bad ones are refused`() {
        val d = Demo()
        d.send(d.p.cmdTimers(listOf(timer.copy(days = 0, mode = "level", value = 3))))
        val s = d.goTo(4, NOON + 5)
        assertEquals(Triple("self_test", 3, false), Triple(s.phase, s.setLevel, s.timers!![0].enabled))
        for (bad in listOf(timer.copy(value = 60), timer.copy(mode = "level", value = 11), timer.copy(off = NOON + 5)))
            assertThrows<IllegalArgumentException> { d.p.cmdTimers(listOf(bad)) }
    }

    @Test
    fun `a real AA heater never gets the demo commands`() {
        val p = Detect.make("AA", AppConfig(), null)
        assertFalse(p is DemoProtocol)
        assertThrows<IllegalArgumentException> { p.cmdMode("cleaning") }
        assertThrows<IllegalArgumentException> { p.cmdPrime(true) }
        assertFalse(p.capabilities().supportsPriming)
        assertNull(p.capabilities().timers)
    }
}
