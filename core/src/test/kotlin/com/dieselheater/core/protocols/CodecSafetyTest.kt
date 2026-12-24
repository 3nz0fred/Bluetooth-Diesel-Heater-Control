package com.dieselheater.core.protocols

import com.dieselheater.core.config.MapConfigView
import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.model.Mono
import com.dieselheater.core.model.unhex
import com.dieselheater.core.programs.Action
import com.dieselheater.core.programs.ProgramEngine
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** Commands and readings that were wrong at the edges (twin of tests/test_codec_safety.py). */
class CodecSafetyTest {
    private val running = "abba11cc01000700010c002e02bc000104d2000000".unhex()
    private val toggle = buildAbba(0xBB, 0xA1)

    private fun aa66(voltage: Int = 125, level: Int = 5): ByteArray {
        val f = ByteArray(48)
        f[0] = 0xAA.toByte(); f[1] = 0x66; f[3] = 1; f[5] = 3; f[8] = 1; f[9] = 20; f[10] = level.toByte()
        f[11] = (voltage shr 8).toByte(); f[12] = voltage.toByte(); f[14] = 180.toByte()
        return xorPassword(f)
    }

    @Test
    fun `cancelled toggle that never went out does not block the next`() {
        val p = AbbaProtocol()
        p.parse(running)
        assertArrayEquals(toggle, p.cmdPower(false).single())
        p.commandsCancelled()
        assertArrayEquals(toggle, p.cmdPower(false).single())
    }

    @Test
    fun `toggle on the wire is never doubled by a cancel`() {
        val p = AbbaProtocol()
        p.parse(running)
        p.noteSending(p.cmdPower(false).single())
        p.commandsCancelled()
        assertThrows(IllegalArgumentException::class.java) { p.cmdPower(false) }
    }

    @Test
    fun `level right after start does not switch off`() {
        val p = CbffProtocol(mono = Mono { 100.0 })
        p.state.powerOn = false; p.state.mode = "level"; p.state.setLevel = 3
        p.cmdPower(true)
        assertEquals(1, p.cmdLevel(7)[0][7].toInt())
        p.cmdPower(false)
        assertEquals(0, p.cmdLevel(7)[0][7].toInt())
    }

    @Test
    fun `blank encrypted frame is not a reading but still names the family`() {
        val p = AaProtocol()
        assertTrue(p.parse(aa66()))
        val blank = xorPassword(ByteArray(48).also { it[0] = 0xAA.toByte(); it[1] = 0x66 })
        assertFalse(p.parse(blank))
        assertEquals(true, p.state.powerOn)
        assertEquals("AA", Detect.classify(blank, null))
        assertTrue(p.parse(aa66(voltage = 0)))
    }

    @Test
    fun `new reply is not stitched to a broken one`() {
        val p = AaProtocol()
        var now = 0.0
        val r = Reassembler(lengthOf = p::frameLength, mono = Mono { now }, startsFrame = p::startsFrame)
        val a = aa66(level = 3)
        val b = aa66(level = 8)
        assertTrue(r.push(a.copyOfRange(0, 20)).isEmpty())
        assertTrue(r.push(a.copyOfRange(40, 48)).isEmpty())        // the middle packet was lost
        now = 0.1
        assertTrue(r.push(b.copyOfRange(0, 20)).isEmpty())
        assertTrue(r.push(b.copyOfRange(20, 40)).isEmpty())
        assertArrayEquals(b, r.push(b.copyOfRange(40, 48)).single())
    }

    @Test
    fun `hcalory below zero`() {
        val f = hcaloryStatus(caseT = 20, cabinT = 50)
        f[26] = 1; f[29] = 1
        f[38] = (8..37).sumOf { f[it].toInt() and 0xFF }.toByte()
        val p = HcaloryProtocol()
        p.parse(f)
        assertEquals(-5.0, p.state.cabinTemp)
        assertEquals(-2.0, p.state.caseTemp)
    }

    @Test
    fun `heatgenie accepts a reply whose registers check out`() {
        val f = ByteArray(52)
        f[0] = 0xAA.toByte(); f[1] = 9; f[3] = 7; f[8] = 3; f[10] = 125; f[40] = 6
        f[7] = 0xF2.toByte()
        val crc = heatGenieCrc16(f.copyOfRange(8, 48))
        f[48] = (crc shr 8).toByte(); f[49] = crc.toByte()
        f[50] = 0x5A; f[51] = 0x5A                                  // the outer check does not match
        assertNotEquals(0, heatGenieCrc16(f))
        val p = HeatGenieProtocol()
        assertTrue(p.parse(f))
        assertEquals("running", p.state.phase)
        f[12] = 1
        assertFalse(p.parse(f))
    }

    @Test
    fun `an unconfirmed ending is repeated on the way out`() {
        val e = ProgramEngine { MapConfigView(emptyMap()) }
        val s = HeaterState().apply { powerOn = true; phase = "running"; mode = "level"; setLevel = 3 }
        e.requestStop(s, 1.0)
        assertEquals(listOf(Action.Power(false)), e.onExit(s, 2.0))
    }
}
