package com.dieselheater.core.protocols

import com.dieselheater.core.model.Mono
import com.dieselheater.core.model.WallClock
import com.dieselheater.core.model.hex
import com.dieselheater.core.model.uuid16
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class HeatGenieTest {
    private fun statusFrame(
        size: Int = 52,
        rawState: Int = 2,
        flags: Int = 0x20,       // level mode (1 << 5), C
        voltage: Int = 126,
        altitude: Int = 450,
        cabin: Int = -125,       // -12.5 C
        case: Int = 1850,        // 185.0 C
        intake: Int = 32760,
        outlet: Int = 425,       // 42.5 C
        errMask: Int = 0,
        setLevel: Int = 5,
        setTemp: Int = 22,
    ): ByteArray {
        val f = ByteArray(size)
        f[0] = 0xAA.toByte()
        f[1] = 9
        f[7] = 0xF2.toByte()
        val reg = 8
        f[reg + 0] = rawState.toByte()
        f[reg + 1] = flags.toByte()
        fun put16le(at: Int, v: Int) {
            f[reg + at] = (v and 0xFF).toByte()
            f[reg + at + 1] = ((v ushr 8) and 0xFF).toByte()
        }
        put16le(2, voltage)
        put16le(4, altitude)
        put16le(6, cabin)
        put16le(8, case)
        put16le(16, intake)
        put16le(18, outlet)
        put16le(20, errMask)
        f[reg + 23] = 0x80.toByte()          // an altitude sensor is fitted
        f[reg + 32] = setLevel.toByte()
        f[reg + 33] = setTemp.toByte()
        val crc = heatGenieCrc16(f, size - 2)
        f[size - 2] = ((crc ushr 8) and 0xFF).toByte()
        f[size - 1] = (crc and 0xFF).toByte()
        return f
    }

    @Test
    fun `crc16 verifies both 50 and 52 byte status frames and rejects corruption`() {
        for (len in listOf(50, 52)) {
            val f = statusFrame(size = len)
            assertEquals(0, heatGenieCrc16(f))
            val p = HeatGenieProtocol()
            assertTrue(p.parse(f), "length $len should parse")
            val bad = f.copyOf().also { it[10] = (it[10].toInt() xor 0xFF).toByte() }
            assertFalse(p.parse(bad), "corrupted CRC must be rejected")
        }
    }

    @Test
    fun `decodes sub-zero temps, fahrenheit target, unsupported probe sentinel and E08 lowest-bit fault`() {
        val p = HeatGenieProtocol()
        // unitF = 1 (0x10), auto temp mode (0), errMask = 0x0180 (E08 + E09 -> lowest bit 0x0080 = E08)
        val f = statusFrame(
            flags = 0x10,
            setTemp = 72,
            errMask = 0x0180,
            intake = 32760,
            outlet = 425,
        )
        assertTrue(p.parse(f))
        val s = p.state
        assertEquals(true, s.powerOn)
        assertEquals("running", s.phase)
        assertEquals("temperature", s.mode)
        assertEquals("F", s.tempUnit)
        assertEquals(22.2, s.setTemp!!, 1e-6)
        assertEquals(-12.5, s.cabinTemp!!, 1e-6)
        assertEquals(185.0, s.caseTemp!!, 1e-6)
        assertEquals(12.6, s.voltage!!, 1e-6)
        assertEquals(450, s.altitude)
        assertEquals(128, s.errorCode)
        assertEquals("E08 - Flame extinction fault", s.errorText)
        assertFalse("Intake temp" in s.info)
        assertEquals("42.5 °C", s.info["Outlet temp"])
    }

    @Test
    fun `clock sync weekdays`() {
        val hours = (12..18).map { day ->                                 // Monday to Sunday
            val p = HeatGenieProtocol(clock = WallClock { LocalDateTime.of(2026, 10, day, 23, 59) })
            p.cmdSetting("sync_clock", 0).single()[4].toInt() and 0xFF
        }
        assertEquals((0..6).map { it to 23 }, hours.map { (it shr 5) to (it and 31) })
    }

    @Test
    fun `commands build natively without opt-in`() {
        val p = HeatGenieProtocol(clock = WallClock { LocalDateTime.of(2026, 10, 14, 14, 35) }, nextNonce = { 7 })
        assertNull(p.controlsLocked)
        val powerOn = p.cmdPower(true).single()
        assertEquals(0, heatGenieCrc16(powerOn))
        assertEquals("aa0061010700", powerOn.copyOf(6).hex())
        assertEquals(2, p.cmdLevel(99).size)
        assertEquals(2, p.cmdTemp(50.0).size)
        val sync = p.cmdSetting("sync_clock", 0).single()
        assertEquals("aa0066034e23", sync.copyOf(6).hex())                  // Wednesday (2, from Monday 0) << 5 | 14 h, 35 min
        assertEquals(0, heatGenieCrc16(sync))
    }

    @Test
    fun `reassembler stitches 50 and 52 byte HeatGenie frames across 20 byte chunks`() {
        var t = 100.0
        val p = HeatGenieProtocol()
        val r = Reassembler(
            lengthOf = { p.frameLength(it) },
            mono = Mono { t },
            minHead = p.minHeadLength,
            isPartialHead = { p.isPartialHead(it) },
        )
        for (len in listOf(50, 52)) {
            val f = statusFrame(size = len)
            val chunks = listOf(f.copyOfRange(0, 6), f.copyOfRange(6, 20), f.copyOfRange(20, 40), f.copyOfRange(40, len))
            val out = chunks.flatMap { c -> t += 0.02; r.push(c) }
            assertEquals(listOf(f.hex()), out.map { it.hex() }, "length $len")
        }
    }

    @Test
    fun `detect candidates includes HEATGENIE only when 181A has write and notify characteristics`() {
        val svc = setOf(uuid16(0x181A))
        val passiveSensor = mapOf(uuid16(0x2A6E) to setOf("read", "notify"))
        assertTrue(Detect.candidates(passiveSensor, svc).isEmpty())
        assertEquals("HeatGenie / Boygu", Detect.recognisedOnly(passiveSensor, svc))

        val cands = Detect.candidates(mapOf("1234" to setOf("write"), "5678" to setOf("indicate")), svc)
        assertEquals(listOf(Candidate("HEATGENIE", "1234", "5678")), cands)
        assertEquals("HEATGENIE", Detect.classify(statusFrame(52), null))

        // Service-scoped discovery ignores 0x1801/0x2A05 and picks 0x181A's own write+notify chars
        val mixedChars = mapOf(
            uuid16(0x2A05) to setOf("indicate"),
            uuid16(0x2A00) to setOf("write"),
            "aaaa" to setOf("write-without-response"),
            "bbbb" to setOf("notify"),
        )
        val svcChars = mapOf(
            uuid16(0x1801) to setOf(uuid16(0x2A05)),
            uuid16(0x1800) to setOf(uuid16(0x2A00)),
            uuid16(0x181A) to setOf("aaaa", "bbbb"),
        )
        assertEquals(listOf(Candidate("HEATGENIE", "aaaa", "bbbb")), Detect.candidates(mixedChars, svc, svcChars))
    }

    @Test
    fun `ventilation sets powerOn true and reassembler splits 8B ack followed by 52B status`() {
        val p = HeatGenieProtocol()
        assertTrue(p.parse(statusFrame(rawState = 8)))
        assertEquals("ventilation", p.state.phase)
        assertEquals(true, p.state.powerOn)

        var t = 100.0
        val r = Reassembler(
            lengthOf = { p.frameLength(it) },
            mono = Mono { t },
            minHead = p.minHeadLength,
            isPartialHead = { p.isPartialHead(it) },
        )
        val ack = buildHeatGenie(0x41, 0, 7, 0)
        val ack46 = buildHeatGenie(0x46, 2, 0, 4)
        val status = statusFrame(size = 52)
        val stream = ack + ack46 + status
        val out = listOf(stream.copyOfRange(0, 20), stream.copyOfRange(20, 40), stream.copyOfRange(40, stream.size))
            .flatMap { c -> t += 0.01; r.push(c) }
        assertEquals(listOf(ack.hex(), ack46.hex(), status.hex()), out.map { it.hex() })
    }

    @Test
    fun `priming commands and remaining seconds telemetry`() {
        val p = HeatGenieProtocol(nextNonce = { 9 })
        assertTrue(p.capabilities().supportsPriming)
        val startFrames = p.cmdPrime(true)
        assertEquals(2, startFrames.size)
        assertEquals("aa0062140900", startFrames[0].copyOf(6).hex())
        assertEquals("aa00610b0900", startFrames[1].copyOf(6).hex())
        startFrames.forEach { assertEquals(0, heatGenieCrc16(it)) }

        val stopFrames = p.cmdPrime(false)
        assertEquals(2, stopFrames.size)
        assertEquals("aa00610c0900", stopFrames[0].copyOf(6).hex())
        assertEquals("aa0061020900", stopFrames[1].copyOf(6).hex())
        stopFrames.forEach { assertEquals(0, heatGenieCrc16(it)) }

        val f = statusFrame(size = 50, rawState = 7)
        f[8 + 12] = 18; f[8 + 13] = 0
        val crc = heatGenieCrc16(f, 48)
        f[48] = ((crc ushr 8) and 0xFF).toByte()
        f[49] = (crc and 0xFF).toByte()
        assertTrue(p.parse(f))
        assertEquals("priming", p.state.phase)
        assertEquals(false, p.state.powerOn)
        assertEquals(18, p.state.primingRemainingS)

        assertTrue(p.parse(statusFrame(rawState = 0)))
        assertNull(p.state.primingRemainingS)
    }

    @Test
    fun `accepts 0x42 manual pump ack and decodes component flags`() {
        val p = HeatGenieProtocol(nextNonce = { 3 })
        val ack42 = byteArrayOf(0xAA.toByte(), 0x00, 0x42, 0x14, 0x03, 0x00, 0x2E, 0x2E)
        assertEquals(8, p.frameLength(ack42))

        val f = statusFrame(size = 52, rawState = 7)
        f[9] = 0x21.toByte()
        val crc = heatGenieCrc16(f, 50)
        f[50] = ((crc ushr 8) and 0xFF).toByte()
        f[51] = (crc and 0xFF).toByte()
        assertTrue(p.parse(f))
        assertTrue(p.pumpActive)
        assertFalse(p.fanActive)
        assertFalse(p.glowPlugActive)
    }

    @Test
    fun `aa and cbff cmdLevel preserve ventilation mode`() {
        val aa = AaProtocol(allowVentilation = true)
        val aaFrame = ByteArray(48)
        aaFrame[0] = 0xAA.toByte(); aaFrame[1] = 0x66; aaFrame[3] = 1; aaFrame[5] = 6; aaFrame[8] = 3; aaFrame[9] = 5
        assertTrue(aa.parse(xorPassword(aaFrame)))
        val aaCmds = aa.cmdLevel(7)
        assertEquals(2, aaCmds.size)
        assertEquals(aa.cmdMode("ventilation").single().hex(), aaCmds[0].hex())
        assertEquals(CMD_VALUE, aaCmds[1][4].toInt() and 0xFF)
        assertEquals(7, aaCmds[1][5].toInt() and 0xFF)

        val cbff = CbffProtocol(allowVentilation = true)
        val cbffFrame = ByteArray(47)
        cbffFrame[0] = 0xCB.toByte(); cbffFrame[1] = 0xFF.toByte()
        cbffFrame[10] = 2; cbffFrame[11] = 3; cbffFrame[12] = 5
        val sum = cbffFrame.take(46).sumOf { it.toInt() and 0xFF } and 0xFF
        cbffFrame[46] = sum.toByte()
        assertTrue(cbff.parse(cbffFrame))
        val cbffCmd = cbff.cmdLevel(8).single()
        assertEquals(3, cbffCmd[8].toInt() and 0xFF)
        assertEquals(8, cbffCmd[9].toInt() and 0xFF)

        // Switching to ventilation from standby must send power-on (CMD2 = 1)
        val cbffStandby = cbffFrame.copyOf()
        cbffStandby[10] = 0
        cbffStandby[46] = (cbffStandby.take(46).sumOf { it.toInt() and 0xFF } and 0xFF).toByte()
        assertTrue(cbff.parse(cbffStandby))
        val ventFromStandby = cbff.cmdMode("ventilation").single()
        assertEquals(1, ventFromStandby[7].toInt() and 0xFF)
        assertEquals(3, ventFromStandby[8].toInt() and 0xFF)
    }

    @Test
    fun `accepts 0x45 ack and prefers notify over indicate in 181a`() {
        val p = HeatGenieProtocol()
        val ack45 = buildHeatGenie(0x45, 2, 20, 30)
        assertEquals(8, p.frameLength(ack45))

        val env = uuid16(0x181A)
        val chars = mapOf(
            "00002a6e-0000-1000-8000-00805f9b34fb" to setOf("indicate"),
            "0000fff2-0000-1000-8000-00805f9b34fb" to setOf("write-without-response"),
            "0000fff1-0000-1000-8000-00805f9b34fb" to setOf("notify"),
        )
        val svcChars = mapOf(env to chars.keys)
        val hg = Detect.candidates(chars, services = setOf(env), serviceChars = svcChars).filter { it.family == "HEATGENIE" }
        assertEquals(2, hg.size)
        assertEquals("0000fff1-0000-1000-8000-00805f9b34fb", hg[0].notifyUuid)
    }
}
