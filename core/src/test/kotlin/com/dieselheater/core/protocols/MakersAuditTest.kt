package com.dieselheater.core.protocols

import com.dieselheater.core.controller.redactRxHex
import com.dieselheater.core.model.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

/**
 * Places where the makers' own apps do something ours did not (audit of 2026-12-25). The byte-level cases are
 * replayed from the Windows app's vectors; these are the ones the vectors do not reach.
 */
class MakersAuditTest {
    private fun h(s: String) = s.unhex()

    private fun abba(status: Int, auto: Int): ByteArray {
        val f = h("abba11cc01000405000c002400d2000000000000")
        f[4] = status.toByte()
        f[8] = auto.toByte()
        return f + f.sumOf { it.toInt() and 0xFF }.toByte()
    }

    @Test
    fun `a paused HeaterCC heater is on and can be stopped`() {
        val p = AbbaProtocol()
        p.parse(abba(6, 1))
        assertEquals(true, p.state.powerOn)
        assertEquals("waiting", p.state.phase)
        assertEquals(listOf(buildAbba(0xBB, 0xA1).hex()), p.cmdPower(false).map { it.hex() })
        p.parse(abba(6, 0))
        assertEquals(false, p.state.powerOn)
    }

    @Test
    fun `HeaterCC fan only is ended with its own button, once`() {
        val p = AbbaProtocol()
        p.parse(abba(4, 0))
        val stop = p.cmdPower(false).single()
        assertEquals(buildAbba(0xBB, 0xA4).hex(), stop.hex())
        p.noteSending(stop)
        p.commandsCancelled()                                   // it left: still waiting for the answer
        assertThrows(IllegalArgumentException::class.java) { p.cmdPower(false) }
        p.parse(abba(0, 0))
        assertEquals(buildAbba(0xBB, 0xA1).hex(), p.cmdPower(true).single().hex())
    }

    private val idle = "feaa00002f00800001000100000000000000130001e40c7f00000000006e010000000000ffff0a020201000094816d"

    private fun v21(vararg at: Pair<Int, Int>): CbffProtocol {
        val f = h(idle)
        for ((i, v) in at) f[i] = v.toByte()
        f[f.lastIndex] = f.dropLast(1).sumOf { it.toInt() and 0xFF }.toByte()
        return CbffProtocol().also { assertTrue(it.parse(f)) }
    }

    @Test
    fun `a V2 1 heater that names no mode is started without one`() {
        assertEquals("feaa000009000101b3", v21().cmdPower(true).single().hex())
        assertEquals(buildFeaa(1, 0, byteArrayOf(6, 22, -1, -1)).hex(), v21(10 to 2, 11 to 6, 12 to 22, 14 to 3).cmdPower(false).single().hex())
    }

    @Test
    fun `a new unit takes the offset and differences with it`() {
        val out = v21(17 to 0, 34 to 3, 39 to 5, 40 to 5).cmdSetting("temp_unit", 1).single().copyOfRange(8, 21)
        assertEquals(listOf(1, 5, 9, 9), listOf(1, 4, 9, 10).map { out[it].toInt() })
        val back = v21(17 to 1, 34 to -5, 39 to 9, 40 to 255).cmdSetting("temp_unit", 0).single().copyOfRange(8, 21)
        assertEquals(listOf(0, -3, 5, -1), listOf(1, 4, 9, 10).map { back[it].toInt() })
    }

    @Test
    fun `resting is not called heating`() {
        val s = v21(10 to 5, 11 to 2, 12 to 20).state
        assertEquals(true, s.powerOn)
        assertEquals("waiting", s.phase)
    }

    private fun neo(head: Int, body: ByteArray): ByteArray {
        val f = byteArrayOf(head.toByte(), (body.size + 2).toByte()) + body
        val crc = crc16Modbus(f)
        return f + byteArrayOf((crc shr 8).toByte(), crc.toByte())
    }

    private fun neoSetting(run: Int, target: Int, alt: Int) = neo(0xA5, byteArrayOf(0, 0, run.toByte(), target.toByte(), (alt shr 8).toByte(), alt.toByte()))

    @Test
    fun `Neo keeps the altitude setting and the target`() {
        val p = NeoProtocol()
        p.parse(neoSetting(1, 20, 1))
        val status = ByteArray(37).also { it[3] = 5; it[6] = 126; it[15] = 20; it[32] = 5; it[33] = 0xDC.toByte(); it[34] = 1; it[35] = 19 }
        assertTrue(p.parse(neo(0x5A, status.copyOfRange(2, 37))))
        assertEquals(1500, p.state.altitude)
        assertEquals(control(0x00, 1, 20, 1).hex(), p.statusRequest().hex())
        assertEquals(control(0x51, 2, 20, 1).hex(), p.cmdMode("temperature").single().hex())
    }

    @Test
    fun `Neo shows feet the way its own app does`() {
        val p = NeoProtocol()
        p.parse(neoSetting(1, 20, 1000))
        p.parse(neo(0x5D, ByteArray(15) + byteArrayOf(2, 2, 2, 1, 0)))
        assertEquals("F", p.state.tempUnit)
        assertEquals("ft", p.state.altitudeUnit)
        assertEquals(3280, p.state.altitude)
        assertEquals(1000, p.statusRequest().let { (it[6].toInt() and 0xFF shl 8) or (it[7].toInt() and 0xFF) })
    }

    @Test
    fun `Neo timers are remembered and a foreign password only warns`() {
        val p = NeoProtocol()
        p.parse(neoSetting(1, 20, 1))
        p.cmdTimers(List(7) { Timer(enabled = it == 2, on = 390, off = 450) })
        val again = NeoProtocol()
        again.restoreTimers(p.savedTimers)
        assertEquals(p.state.timers, again.state.timers)
        again.restoreTimers(listOf(Timer()))                    // not a week: ignored
        assertEquals(p.state.timers, again.state.timers)
        val reply = neo(0x5C, ByteArray(15) { (it + 1).toByte() } + byteArrayOf(1, 2, 3, 4, 0))
        p.parse(reply)
        assertEquals(NEO_PASSWORD_PROBLEM, p.problem)
        assertNull(p.controlsLocked)                            // a stop must always go out
        val shown = redactRxHex(reply.joinToString(" ") { "%02x".format(it) }).split(' ')
        assertEquals(List(4) { "**" }, shown.subList(17, 21))
        assertEquals(List(2) { "**" }, shown.takeLast(2))
    }

    @Test
    fun `the later Hcalory models are tried last`() {
        val order = Detect.probeOrder(Detect.candidates(mapOf(uuid16(0xFFF1) to setOf("notify"), uuid16(0xFFF2) to setOf("write"))))
        val round = listOf("ABBA", "HCALORY", "FDIK", "NEO")
        assertEquals(round + round + "HCALORY12", order.map { it.family })
        val p = Hcalory12Protocol(clock = WallClock { LocalDateTime.of(2026, 1, 1, 0, 0) })
        assertEquals(buildHcaloryFrame(0x0A0A, h("6955b90000")).hex(), p.statusRequest().hex())
        assertEquals("00020001000100060700000108" + "10", p.cmdLevel(8).last().hex())
        assertEquals(uuid16(0xFFF2), p.writeUuid)
    }

    @Test
    fun `priming is offered after a flame out or failed ignition`() {
        assertEquals(listOf(128, 512), HeatGenieProtocol().capabilities().primeFaults)
        assertTrue((1..40).map { HeatGenieProtocol().cmdPower(true).single().hex() }.toSet().size > 5)
    }
}
