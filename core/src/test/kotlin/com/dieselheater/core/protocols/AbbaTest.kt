package com.dieselheater.core.protocols

import com.dieselheater.core.model.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.Random

private fun H(s: String) = s.unhex()
private fun assertFrames(exp: List<ByteArray>, act: List<ByteArray>) {
    assertEquals(exp.map { it.hex() }, act.map { it.hex() })
}

private val S1 = H("abba11cc01000700010c002e02bc000104d2000000")
private val S2 = H("abba11cc06ff2a00000c002d012c00010000000000")

/** Mono frozen in time, so the toggle confirmation window never expires. */
private class FixedMono(var t: Double = 1000.0) : Mono {
    override fun now(): Double = t
}

class AbbaTest {
    @Test
    fun `test_status_request`() {
        assertEquals("baab04cc00000035", AbbaProtocol().statusRequest().hex())
    }

    @Test
    fun `test_parse_samples`() {
        val p = AbbaProtocol()
        assertTrue(p.parse(S1))
        val s = p.state
        assertTrue(s.phase == "running" && s.powerOn == true)
        assertTrue(s.mode == "level" && s.setLevel == 7)
        assertEquals(12.0, s.voltage!!, 1e-9)
        assertEquals(16.0, s.cabinTemp!!, 1e-9)
        assertEquals(700.0, s.caseTemp!!, 1e-9)
        assertEquals(1234, s.altitude)
        assertEquals(1, s.settings["auto_start_stop"])
        assertEquals(1, s.settings["high_altitude"])
        assertEquals(0, s.errorCode)

        assertTrue(p.parse(S2))
        assertTrue(p.state.phase == "standby" && p.state.powerOn == false)
        assertEquals(42, p.state.errorCode)
        assertEquals("Unknown fault (code 42)", p.state.errorText)
        assertEquals("level", p.state.mode)  // unchanged when the mode byte carries an error
    }

    @Test
    fun `test_level_steps`() {
        val p = AbbaProtocol()
        p.parse(S1)
        p.state.setLevel = 3
        assertFrames(List(2) { buildAbba(0xBB, 0xA2) }, p.cmdLevel(5))
        assertFrames(List(2) { buildAbba(0xBB, 0xA3) }, p.cmdLevel(1))
    }

    @Test
    fun `test_power_is_a_toggle_only_when_needed`() {
        val p = AbbaProtocol()
        p.parse(S1)  // heating
        assertFrames(emptyList(), p.cmdPower(true))
        assertFrames(listOf(buildAbba(0xBB, 0xA1)), p.cmdPower(false))
    }

    @Test
    fun `test_power_toggle_refused_when_state_unknown_or_in_flight`() {
        val p = AbbaProtocol(FixedMono())
        assertThrows(IllegalArgumentException::class.java) { p.cmdPower(false) } // unknown state
        p.parse(S1)                                                              // heating
        assertFrames(listOf(buildAbba(0xBB, 0xA1)), p.cmdPower(false))
        assertThrows(IllegalArgumentException::class.java) { p.cmdPower(false) } // not confirmed yet
        p.parse(S2)                                                              // standby: confirmed off
        assertFrames(listOf(buildAbba(0xBB, 0xA1)), p.cmdPower(true))
    }

    @Test
    fun `test_fan_only_tracks_phase_not_mode_byte`() {
        val vent = S1.copyOf()
        vent[4] = 4                                 // status 4 = ventilation; mode byte still says level
        val p = AbbaProtocol()
        p.parse(vent)
        assertTrue(p.state.phase == "ventilation" && p.state.mode == "ventilation")
        assertFrames(emptyList(), p.cmdMode("ventilation"))   // A4 is a toggle: don't send it again
        p.parse(S2)                                           // standby
        assertFrames(listOf(buildAbba(0xBB, 0xA4)), p.cmdMode("ventilation"))
    }

    @Test
    fun `test_temperature_mode_and_set`() {
        val p = AbbaProtocol()
        p.parse(S1)  // level mode
        assertFrames(listOf(buildAbba(0xBB, 0xAD), buildAbba(0xDB, 22)), p.cmdTemp(22.0))
        assertEquals(buildAbba(0xDB, 40).hex(), p.cmdTemp(99.0).last().hex())
    }

    @Test
    fun `test_setting_toggles`() {
        val p = AbbaProtocol()
        p.parse(S1)
        assertFrames(listOf(buildAbba(0xBB, 0xA8)), p.cmdSetting("temp_unit", 1))
        assertFrames(emptyList(), p.cmdSetting("auto_start_stop", 1))   // already on
        assertFrames(listOf(buildAbba(0xBB, 0xA5)), p.cmdSetting("high_altitude", 0))
    }

    @Test
    fun `test_parse_garbage_returns_false`() {
        val p = AbbaProtocol()
        val rnd = Random(1)
        val rand = ByteArray(21).also { rnd.nextBytes(it) }
        rand[0] = 0x00  // a random head must never look like a status frame
        for (junk in listOf(ByteArray(0), H("abba11cc"), rand, H("abba24ec") + ByteArray(36))) {
            assertFalse(p.parse(junk))
        }
    }

    @Test
    fun `frame_length_is_21_for_status_heads`() {
        val p = AbbaProtocol()
        assertEquals(21, p.frameLength(H("abba11cc")))
        assertEquals(21, p.frameLength(H("abba11")))
        assertNull(p.frameLength(H("abba")))
        assertNull(p.frameLength(H("baab04cc")))
        assertEquals(40, p.frameLength(H("abba24ec")))        // timers
        assertEquals(8, p.frameLength(H("abba04dc")))         // start and stop differences
    }

    @Test
    fun `extra vectors from the research note`() {
        assertEquals("baab04cc00000035", buildAbba(0xCC, 0).hex())      // poll
        assertEquals("baab04bba20000c6", buildAbba(0xBB, 0xA2).hex())   // gear up
        assertEquals("baab04bba30000c7", buildAbba(0xBB, 0xA3).hex())   // gear down
        assertEquals("baab04bba10000c5", buildAbba(0xBB, 0xA1).hex())   // power
        assertEquals("baab04bba40000c8", buildAbba(0xBB, 0xA4).hex())   // ventilation / off
        val p = AbbaProtocol()
        p.parse(S1)
        p.state.setLevel = 3
        assertEquals(listOf("baab04bba20000c6"), p.cmdLevel(4).map { it.hex() })
        assertEquals(listOf("baab04bba30000c7"), p.cmdLevel(2).map { it.hex() })
    }

    @Test
    fun `corrupt_high_set_level_is_clamped_before_step_generation`() {
        val p = AbbaProtocol()
        p.parse(S1)
        p.state.mode = "level"
        p.state.setLevel = 255
        assertEquals(9, p.cmdLevel(1).size)
    }
}
