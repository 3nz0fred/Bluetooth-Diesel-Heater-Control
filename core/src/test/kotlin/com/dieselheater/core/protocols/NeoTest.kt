package com.dieselheater.core.protocols

import com.dieselheater.core.model.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.Random

private fun H(s: String) = s.unhex()
private fun assertFrames(exp: List<ByteArray>, act: List<ByteArray>) {
    assertEquals(exp.map { it.hex() }, act.map { it.hex() })
}

/** head, len, body..., crc16 BE: len counts everything after the first two bytes. */
private fun framed(head: Int, body: ByteArray): ByteArray {
    val frame = ByteArray(2 + body.size + 2)
    frame[0] = head.toByte()
    body.copyInto(frame, 2)
    frame[1] = (frame.size - 2).toByte()
    val crc = crc16Modbus(frame.copyOfRange(0, frame.size - 2))
    frame[frame.size - 2] = (crc shr 8).toByte()
    frame[frame.size - 1] = (crc and 0xFF).toByte()
    return frame
}

private fun status5a25(state: Int = 5, volts: Int = 126, target: Int = 22, alt: Int = 1500,
                       runType: Int = 2, cabin: Int = 19): ByteArray {
    val f = ByteArray(39)
    f[0] = 0x5A; f[1] = 0x25
    f[3] = state.toByte(); f[6] = volts.toByte(); f[15] = target.toByte()
    f[32] = (alt shr 8).toByte(); f[33] = (alt and 0xFF).toByte()
    f[34] = runType.toByte(); f[35] = cabin.toByte()
    return f
}

class NeoTest {
    @Test
    fun `test_crc16_modbus_known_value`() {
        assertEquals(0x4B37, crc16Modbus("123456789".toByteArray(Charsets.US_ASCII)))
    }

    @Test
    fun `test_control_vectors`() {
        assertEquals("a50901000108000101fde2", control(0x00, 1, 8, 1).hex())
        assertEquals("a5090151011e00010134eb", control(0x51, 1, 30, 1).hex())
        assertEquals("a509015a021e05dc011ee7", control(0x5A, 2, 30, 1500).hex())
        assertEquals("a509015c021e05dc0178e7", control(0x5C, 2, 30, 1500).hex())
    }

    @Test
    fun `test_startup_frame_layout`() {
        val p = NeoProtocol(password = 100000000, now = { 0x01020304L })
        val frames = p.handshake()
        assertEquals(3, frames.size)
        val first = frames[0]
        assertEquals("290d5c00", first.copyOfRange(0, 4).hex())
        assertEquals("01020304", first.copyOfRange(4, 8).hex())
        assertEquals("05f5e100", first.copyOfRange(8, 12).hex())
        assertEquals(0x01, first[12].toInt())
        val crc = ((first[13].toInt() and 0xFF) shl 8) or (first[14].toInt() and 0xFF)
        assertEquals(crc16Modbus(first.copyOfRange(0, 13)), crc)
        assertEquals("290dff00", frames[1].copyOfRange(0, 4).hex())
        assertEquals("00000000", frames[1].copyOfRange(8, 12).hex())
        assertEquals("290d5d00", frames[2].copyOfRange(0, 4).hex())
    }

    @Test
    fun `test_parse_5a25`() {
        val p = NeoProtocol()
        assertTrue(p.parse(status5a25()))
        val s = p.state
        assertEquals("running", s.phase)
        assertEquals(true, s.powerOn)
        assertEquals(12.6, s.voltage!!, 1e-9)
        assertEquals(22.0, s.setTemp!!, 1e-9)
        assertEquals(1500, s.altitude)
        assertEquals("temperature", s.mode)
        assertEquals(19.0, s.cabinTemp!!, 1e-9)
    }

    @Test
    fun `test_commands_use_reported_values`() {
        val p = NeoProtocol()
        p.parse(status5a25(runType = 2, target = 22, alt = 1500))
        assertFrames(listOf(control(0x5C, 2, 22, 1500)), p.cmdPower(false))
        assertFrames(listOf(control(0x51, 2, 30, 1500)), p.cmdTemp(30.0))
        assertFrames(listOf(control(0x51, 1, 17, 1500)), p.cmdLevel(4))
        assertEquals(control(0x00, 2, 22, 1500).hex(), p.statusRequest().hex())
    }

    @Test
    fun `test_target_range_from_5c16`() {
        val body = ByteArray(20)
        body[2] = 5; body[3] = 35          // frame bytes 4 and 5
        val p = NeoProtocol()
        p.parse(framed(0x5C, body))
        assertEquals(5 to 35, p.capabilities().tempRange)
        p.parse(status5a25(alt = 900))
        assertFrames(listOf(control(0x51, 2, 35, 900)), p.cmdTemp(40.0))
    }

    @Test
    fun `test_commands_refused_until_altitude_known`() {
        val p = NeoProtocol()
        for (cmd in listOf({ p.cmdPower(true) }, { p.cmdTemp(20.0) }, { p.cmdLevel(3) })) {
            assertThrows(IllegalArgumentException::class.java) { cmd() }
        }
    }

    @Test
    fun `test_stop_is_always_buildable`() {
        // an emergency stop must never be blocked by missing data; starting still is
        val p = NeoProtocol()
        assertFrames(listOf(control(0x5C, 1, 8, 0)), p.cmdPower(false))
        assertThrows(IllegalArgumentException::class.java) { p.cmdPower(true) }
    }

    @Test
    fun `test_settings_reply_supplies_altitude`() {
        val p = NeoProtocol()
        // run type 2, target 22, alt 1500
        p.parse(framed(0xA5, byteArrayOf(0x01, 0x00, 0x02, 0x16, 0x05, 0xDC.toByte())))
        assertTrue(p.state.altitude == 1500 && p.state.mode == "temperature")
        assertFrames(listOf(control(0x5A, 2, 22, 1500)), p.cmdPower(true))
    }

    @Test
    fun `test_fault_byte`() {
        val p = NeoProtocol()
        p.parse(status5a25().also { it[4] = 6 })
        assertEquals(5 to "Fault E05", p.state.errorCode to p.state.errorText)      // controller type not reported
        p.parse(framed(0x5C, ByteArray(20).also { it[0] = 1; it[2] = 8; it[3] = 36 }))
        p.parse(status5a25().also { it[4] = 6 })
        assertEquals(5 to "Overheating", p.state.errorCode to p.state.errorText)
        p.parse(status5a25())
        assertEquals(0 to "", p.state.errorCode to p.state.errorText)
    }

    @Test
    fun `test_shutdown_states`() {
        val p = NeoProtocol()
        p.parse(status5a25(state = 7))
        assertTrue(p.state.phase == "cooldown" && p.state.powerOn == false)
        p.parse(status5a25(state = 0))
        assertEquals("off", p.state.phase)
    }

    @Test
    fun `test_parse_garbage_returns_false`() {
        val p = NeoProtocol()
        val rnd = Random(1)
        val rand = ByteArray(39).also { rnd.nextBytes(it) }.copyOfRange(0, 5)
        for (junk in listOf(ByteArray(0), byteArrayOf(0x5A), rand, H("5a25") + ByteArray(10))) {
            assertFalse(p.parse(junk))
        }
    }

    @Test
    fun `frame_length_comes_from_the_length_byte`() {
        val p = NeoProtocol()
        assertEquals(39, p.frameLength(H("5a25")))
        assertEquals(22, p.frameLength(H("5c14")))
        assertEquals(11, p.frameLength(H("a509")))
        assertNull(p.frameLength(H("5a")))
        assertNull(p.frameLength(H("0025")))
    }

    @Test
    fun `state 170 is cleaning, a running phase`() {
        val p = NeoProtocol()
        p.parse(status5a25(state = 170))
        assertEquals("cleaning", p.state.phase)
        assertEquals(170, p.state.phaseRaw)
        assertEquals(true, p.state.powerOn)
        p.parse(status5a25(state = 160))
        assertEquals("waiting", p.state.phase)          // on, resting
        assertEquals(true, p.state.powerOn)
    }

    @Test
    fun `level to target ladder`() {
        assertEquals(listOf(8, 11, 14, 17, 20, 23, 26, 29, 32, 35), (1..10).map { neoLevelTarget(it) })
        assertEquals(8, neoLevelTarget(0))
        assertEquals(35, neoLevelTarget(11))
        val p = NeoProtocol()
        p.parse(status5a25(runType = 1, target = 17))
        assertEquals("level", p.state.mode)
        assertEquals(4, p.state.setLevel)
        assertEquals("17 °C", p.state.info["Level target"])
        p.parse(status5a25(runType = 2, target = 22))
        assertNull(p.state.info["Level target"])
    }

    @Test
    fun `config bytes 13 to 16 are shown and offered as settings`() {
        val body = ByteArray(20)
        body[2] = 5; body[3] = 35
        val p = NeoProtocol()
        val frame = framed(0x5C, body)
        frame[13] = 2; frame[14] = 1; frame[15] = 3; frame[16] = 1     // the CRC is not checked on this reply
        assertFalse(p.parse(frame))
        assertEquals("Max heat", p.state.info["Work mode"])
        assertEquals("On", p.state.info["Auto start/stop"])
        assertEquals("10 L", p.state.info["Tank"])
        assertEquals("22 ml", p.state.info["Pump flow"])
        frame[13] = 1; frame[14] = 0; frame[15] = 1; frame[16] = 99
        p.parse(frame)
        assertEquals("Normal", p.state.info["Work mode"])
        assertEquals("Off", p.state.info["Auto start/stop"])
        assertEquals("7 L", p.state.info["Tank"])
        assertEquals("Unknown (99)", p.state.info["Pump flow"])
        frame[13] = 9; frame[15] = 6
        p.parse(frame)
        assertEquals("Unknown (9)", p.state.info["Work mode"])
        assertEquals("Unknown (6)", p.state.info["Tank"])
        // a value outside the maker's lists is shown but not offered
        assertEquals(listOf("auto_start_stop", "max_heat"), p.capabilities().settings.filter { it.group.isEmpty() }.map { it.key })
    }

    @Test
    fun `a short config reply leaves the config readings alone`() {
        val p = NeoProtocol()
        p.parse(framed(0x5C, ByteArray(6).also { it[2] = 5; it[3] = 35 }))
        assertNull(p.state.info["Tank"])
        p.parse(framed(0x5C, ByteArray(20).also { it[2] = 5; it[3] = 35 }))     // all four bytes zero
        assertNull(p.state.info["Tank"])
        assertEquals(5 to 35, p.capabilities().tempRange)
    }

    private fun NeoProtocol.pump(state: Int, tenths: Int): Pair<String?, Boolean?> {
        assertTrue(parse(status5a25(state = state).also { it[16] = tenths.toByte() }))
        return this.state.info["Fuel pump"] to this.state.pumpOn
    }

    @Test
    fun `a board that never reports its pump is not called off`() {
        val p = NeoProtocol()
        assertEquals("0.0 Hz" to false, p.pump(0, 0))
        assertEquals("0.0 Hz" to false, p.pump(3, 0))            // ignition: the glow plug goes first
        assertEquals("Not reported" to null, p.pump(5, 0))       // a Sunster HTB1 sends 0 for the whole burn
        assertEquals("0.0 Hz" to false, p.pump(6, 0))
    }

    @Test
    fun `a board that reports its pump is believed at zero too`() {
        val p = NeoProtocol()
        assertEquals("2.3 Hz" to true, p.pump(5, 23))
        assertEquals("0.0 Hz" to false, p.pump(5, 0))
    }
}
