package com.dieselheater.core.protocols

import com.dieselheater.core.model.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

private fun H(s: String) = s.unhex()

/** A 39-byte status notification: 12-byte header, 26 payload bytes (offsets as the note's status table), checksum. */
internal fun hcaloryStatus(
    state: Int = 0x85, mode: Int = 2, setting: Int = 3, volts: Int = 126,
    caseT: Int = 1234, cabinT: Int = 215,
): ByteArray {
    val f = ByteArray(39)
    H("00020001000100").copyInto(f)
    f[7] = 0x0E; f[8] = 0x04; f[11] = 26
    f[20] = state.toByte(); f[21] = mode.toByte(); f[22] = setting.toByte()
    f[24] = (volts shr 8).toByte(); f[25] = volts.toByte()
    f[27] = (caseT shr 8).toByte(); f[28] = caseT.toByte()
    f[30] = (cabinT shr 8).toByte(); f[31] = cabinT.toByte()
    return f
}

class HcaloryTest {
    private fun enabled() = HcaloryProtocol().also { it.controlsEnabled = true }

    @Test
    fun `command vectors from the research note`() {
        assertEquals("000200010001000e040000090000000000000000010e", buildHcalory(0x01).hex())   // stop
        assertEquals("000200010001000e040000090000000000000000020f", buildHcalory(0x02).hex())   // start
        assertEquals("000200010001000e0400000900000000000000000310", buildHcalory(0x03).hex())   // up
        assertEquals("000200010001000e0400000900000000000000000411", buildHcalory(0x04).hex())   // down
        assertEquals("000200010001000e0400000900000000000000000613", buildHcalory(0x06).hex())   // thermostat mode
        assertEquals("000200010001000e0400000900000000000000000714", buildHcalory(0x07).hex())   // gear mode
        assertEquals(22, buildHcalory(0).size)
    }

    @Test
    fun `status request is the read-only query and needs no opt-in`() {
        val p = HcaloryProtocol()
        assertEquals("000200010001000e04000009000000000000000000" + "0d", p.statusRequest().hex())
        assertEquals("HCALORY", p.family)
        assertEquals(uuid16(0xFFF2), p.writeUuid)
        assertEquals(uuid16(0xFFF1), p.notifyUuid)
    }

    @Test
    fun `status decoding`() {
        val p = HcaloryProtocol()
        assertTrue(p.parse(hcaloryStatus()))                 // 0x85: heating, running; level mode, gear 3
        val s = p.state
        assertEquals("running", s.phase)
        assertEquals(true, s.powerOn)
        assertEquals("level", s.mode)
        assertEquals(3, s.setLevel)
        assertEquals(12.6, s.voltage!!, 1e-9)
        assertEquals(123.4, s.caseTemp!!, 1e-9)
        assertEquals(21.5, s.cabinTemp!!, 1e-9)
        assertEquals(0, s.errorCode)
    }

    @Test
    fun `temperature mode and state nibbles`() {
        val p = HcaloryProtocol()
        p.parse(hcaloryStatus(state = 0x83, mode = 1, setting = 22))
        assertEquals("ignition", p.state.phase)
        assertEquals("temperature", p.state.mode)
        assertEquals(22.0, p.state.setTemp!!, 1e-9)
        p.parse(hcaloryStatus(state = 0x81, mode = 1, setting = 22))
        assertEquals("self_test", p.state.phase)
        p.parse(hcaloryStatus(state = 0x47))
        assertEquals("shutting_down", p.state.phase)
        assertEquals(false, p.state.powerOn)
        p.parse(hcaloryStatus(state = 0x07, mode = 0))
        assertEquals("standby", p.state.phase)
        assertEquals(false, p.state.powerOn)
        p.parse(hcaloryStatus(state = 0x00, mode = 0))
        assertEquals("off", p.state.phase)
        p.parse(hcaloryStatus(state = 0xC1, mode = 3))
        assertEquals("ventilation", p.state.phase)
    }

    @Test
    fun `fault state reports the raw code without inventing a table`() {
        val p = HcaloryProtocol()
        p.parse(hcaloryStatus(state = 0xF0, mode = 2, setting = 8))
        assertEquals("fault", p.state.phase)
        assertEquals(false, p.state.powerOn)
        assertEquals(8, p.state.errorCode)
        assertEquals("Unknown fault (code 8)", p.state.errorText)
    }

    @Test
    fun `garbage is not a status`() {
        val p = HcaloryProtocol()
        assertFalse(p.parse(ByteArray(0)))
        assertFalse(p.parse(H("000200010001000e04")))
        assertFalse(p.parse(ByteArray(39)))                  // right size, wrong header
        val bad = hcaloryStatus(); bad[0] = 0x55
        assertFalse(p.parse(bad))
        assertFalse(p.parse(H("abba11cc01000700010c002e02bc000104d2000000")))
    }

    @Test
    fun `frame length comes from the header and its length byte`() {
        val p = HcaloryProtocol()
        assertEquals(39, p.frameLength(hcaloryStatus().copyOfRange(0, 12)))
        assertEquals(22, p.frameLength(buildHcalory(0).copyOfRange(0, 12)))
        assertNull(p.frameLength(hcaloryStatus().copyOfRange(0, 11)))
        assertNull(p.frameLength(H("abba11cc01000700010c002e")))
    }

    @Test
    fun `controls are refused until the user opts in`() {
        val p = HcaloryProtocol()
        p.parse(hcaloryStatus())
        assertEquals(HCALORY_READ_ONLY, p.controlsLocked)
        for (cmd in listOf<() -> Any>(
            { p.cmdPower(true) }, { p.cmdPower(false) }, { p.cmdMode("level") },
            { p.cmdLevel(4) }, { p.cmdTemp(20.0) }, { p.cmdSetting("x", 1) },
        )) {
            val e = assertThrows(IllegalArgumentException::class.java) { cmd() }
            assertEquals(HCALORY_READ_ONLY, e.message)
        }
        p.controlsEnabled = true
        assertNull(p.controlsLocked)
        assertEquals(listOf(buildHcalory(0x01).hex()), p.cmdPower(false).map { it.hex() })
    }

    @Test
    fun `power with the opt-in on`() {
        val p = enabled()
        p.parse(hcaloryStatus(state = 0x00, mode = 0))       // off
        assertEquals(listOf(buildHcalory(0x02).hex()), p.cmdPower(true).map { it.hex() })
        assertEquals(listOf(buildHcalory(0x01).hex()), p.cmdPower(false).map { it.hex() })   // stop always goes out
        p.parse(hcaloryStatus())                             // running
        assertTrue(p.cmdPower(true).isEmpty())               // already on
    }

    @Test
    fun `start refuses unknown state`() {
        assertThrows(IllegalArgumentException::class.java) { enabled().cmdPower(true) }
        assertEquals(1, enabled().cmdPower(false).size)      // emergency stop never needs state
    }

    @Test
    fun `level steps relative to the reported gear`() {
        val p = enabled()
        p.parse(hcaloryStatus(mode = 2, setting = 3))
        assertEquals(List(2) { buildHcalory(0x03).hex() }, p.cmdLevel(5).map { it.hex() })
        assertEquals(List(2) { buildHcalory(0x04).hex() }, p.cmdLevel(1).map { it.hex() })
        assertEquals(List(3) { buildHcalory(0x03).hex() }, p.cmdLevel(99).map { it.hex() })   // clamped to 6
        assertTrue(p.cmdLevel(3).isEmpty())
    }

    @Test
    fun `mode switch is one frame and steps need the reported setting`() {
        val p = enabled()
        p.parse(hcaloryStatus(mode = 1, setting = 20))
        assertEquals(listOf(buildHcalory(0x07).hex()), p.cmdMode("level").map { it.hex() })
        assertTrue(p.cmdMode("temperature").isEmpty())       // already in it
        assertThrows(IllegalArgumentException::class.java) { p.cmdLevel(2) }   // gear unknown until it reports
        assertThrows(IllegalArgumentException::class.java) { p.cmdMode("boost") }
    }

    @Test
    fun `temperature steps from the reported target`() {
        val p = enabled()
        p.parse(hcaloryStatus(mode = 1, setting = 20))
        assertEquals(List(2) { buildHcalory(0x03).hex() }, p.cmdTemp(22.0).map { it.hex() })
        assertEquals(List(3) { buildHcalory(0x04).hex() }, p.cmdTemp(17.0).map { it.hex() })
        p.parse(hcaloryStatus(mode = 2, setting = 3))
        assertThrows(IllegalArgumentException::class.java) { p.cmdTemp(22.0) }  // target unknown in gear mode
    }

    @Test
    fun `capabilities`() {
        val c = HcaloryProtocol().capabilities()
        assertEquals(listOf("level", "temperature"), c.modes)
        assertEquals(1 to 6, c.levelRange)
        assertFalse(c.absoluteLevel)
    }
}
