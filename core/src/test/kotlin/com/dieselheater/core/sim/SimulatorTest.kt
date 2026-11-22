package com.dieselheater.core.sim

import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.protocols.AaProtocol
import com.dieselheater.core.protocols.build
import com.dieselheater.core.protocols.xorPassword
import kotlin.random.Random
import com.dieselheater.core.controller.Transport
import com.dieselheater.core.model.uuid16
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SimulatorTest {
    private fun state(sim: SimHeater): HeaterState {
        val p = AaProtocol()
        assertTrue(p.parse(sim.frame()))
        assertEquals("AA66-enc", p.family)
        return p.state
    }

    private fun heater(cabin: Double = 11.5) = SimHeater(cabin = cabin, random = Random(42))

    @Test
    fun `sim_power_cycle`() {
        val sim = heater(10.0)
        assertEquals("standby", state(sim).phase)
        sim.handle(build(3, 1))
        sim.advance(2.0)
        assertEquals("self_test", state(sim).phase)
        sim.advance(10.0)
        assertEquals("ignition", state(sim).phase)
        sim.advance(30.0)
        var s = state(sim)
        assertTrue(s.phase == "running" && s.powerOn == true)
        sim.advance(120.0)
        assertTrue(state(sim).cabinTemp!! > 12)
        val hotCase = state(sim).caseTemp!!
        assertTrue(hotCase > 80)
        sim.handle(build(3, 0))
        sim.advance(5.0)
        assertEquals("cooldown", state(sim).phase)
        sim.advance(60.0)
        s = state(sim)
        assertTrue(s.phase == "standby" && s.powerOn == false)
        assertTrue(s.caseTemp!! < hotCase)
    }

    @Test
    fun `sim_mode_and_setpoints`() {
        val sim = heater()
        sim.handle(build(2, 2))
        sim.handle(build(4, 27))
        var s = state(sim)
        assertTrue(s.mode == "temperature" && s.setTemp == 27.0)
        sim.handle(build(2, 1))
        sim.handle(build(4, 7))
        s = state(sim)
        assertTrue(s.mode == "level" && s.setLevel == 7)
    }

    @Test
    fun `sim_settings_and_bad_pin`() {
        val sim = heater()
        sim.handle(build(16, 6))
        sim.handle(build(20, -3))
        assertEquals(6, state(sim).settings["tank_volume"])
        assertEquals(-3, state(sim).settings["temp_offset"])
        sim.handle(build(3, 1, pin = 9999)) // wrong PIN is ignored
        assertEquals(false, state(sim).powerOn)
    }

    @Test
    fun `sim_only_answers_status_requests`() {
        val sim = heater()
        val r = sim.handle(build(1, 0))
        assertEquals(1, r.size)
        assertTrue(r[0].contentEquals(sim.frame()))
        assertTrue(sim.handle(build(3, 1)).isEmpty())
        assertTrue(sim.handle(byteArrayOf(1, 2)).isEmpty())
        assertEquals(48, xorPassword(sim.frame()).size)
    }

    @Test
    fun `sim_fan_only_from_standby`() {
        val sim = heater()
        sim.handle(build(2, 3))
        var s = state(sim)
        assertTrue(s.phase == "ventilation" && s.mode == "ventilation" && s.powerOn == true)
        sim.advance(30.0)
        assertTrue(state(sim).caseTemp!! < 40) // no fuel burned
        sim.handle(build(3, 0))
        assertEquals("standby", state(sim).phase)
    }

    @Test
    fun `sim_frames_parse_with_aa_codec_across_a_full_run`() {
        val sim = heater(10.0)
        val seen = mutableListOf<String>()
        fun check() {
            val p = AaProtocol()
            assertTrue(p.parse(sim.frame()), "frame must parse")
            assertNotNull(p.state.phase)
            seen += p.state.phase
        }
        check()
        sim.handle(build(3, 1))
        repeat(60) { sim.advance(1.0); check() }
        sim.handle(build(3, 0))
        repeat(60) { sim.advance(1.0); check() }
        assertTrue("running" in seen)
        assertEquals("standby", seen.last())
    }

    @Test
    fun `sim_transport_replies_after_40ms_and_ticks_time`() = runTest {
        val t: Transport = SimTransport(timeScale = 1.0, heater = heater(10.0), scope = backgroundScope)
        val devs = t.scan(0.0)
        assertEquals("DEMO", devs[0].address)
        val frames = mutableListOf<ByteArray>()
        val chars = t.connect("DEMO", { frames += it }, {})
        assertEquals(setOf("read", "write", "notify"), chars[uuid16(0xFFE1)])
        t.startNotify(uuid16(0xFFE1))
        t.write(uuid16(0xFFE1), build(1, 0))
        advanceTimeBy(30)
        assertTrue(frames.isEmpty())
        advanceTimeBy(20)
        assertEquals(1, frames.size)
        t.write(uuid16(0xFFE1), build(3, 1))
        advanceTimeBy(6000)
        t.write(uuid16(0xFFE1), build(1, 0))
        advanceTimeBy(50)
        val p = AaProtocol()
        assertTrue(p.parse(frames.last()))
        assertEquals("ignition", p.state.phase)
        t.disconnect()
    }

    @Test
    fun `concurrent_ticks_and_writes_keep_frames_consistent`() {
        val sim = heater(10.0)
        val errors = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val threads = (0 until 6).map { n ->
            Thread {
                try {
                    repeat(3000) { i ->
                        when (n % 3) {
                            0 -> sim.advance(0.1)
                            1 -> sim.handle(build(if (i % 2 == 0) 3 else 2, i % 2 + 1))
                            else -> {
                                val p = AaProtocol()
                                assertTrue(p.parse(sim.frame()))
                            }
                        }
                    }
                } catch (t: Throwable) { errors += t }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertTrue(errors.isEmpty(), errors.firstOrNull()?.toString())
        assertTrue(AaProtocol().parse(sim.frame()))
    }

    @Test
    fun `disconnect_stops_ticks_and_replies`() = runTest {
        val sim = heater(10.0)
        val t = SimTransport(1.0, sim, backgroundScope)
        val frames = mutableListOf<ByteArray>()
        t.connect("DEMO", { frames += it }, {})
        t.write(uuid16(0xFFE1), build(1, 0))
        t.disconnect()
        advanceTimeBy(100)
        assertTrue(frames.isEmpty())
        sim.handle(build(3, 1))
        advanceTimeBy(5000)
        t.write(uuid16(0xFFE1), build(1, 0))
        advanceTimeBy(100)
        assertTrue(frames.isEmpty())
        assertEquals("self_test", state(sim).phase)
    }
}
