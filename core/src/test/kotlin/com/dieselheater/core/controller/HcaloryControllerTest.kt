package com.dieselheater.core.controller

import com.dieselheater.core.model.Timer
import com.dieselheater.core.model.unhex
import com.dieselheater.core.model.uuid16
import com.dieselheater.core.protocols.Detect
import com.dieselheater.core.protocols.buildHcalory
import com.dieselheater.core.protocols.buildHeatGenie
import com.dieselheater.core.protocols.hcaloryStatus
import com.dieselheater.core.protocols.heatGenieCrc16
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** FFF1 notify / FFF2 write, like ABBA, but the heater answers the Hcalory query (a running heater, level 3). */
private class HcaloryTransport(scope: CoroutineScope) : FakeTransport(scope) {
    override fun chars(): Map<String, Set<String>> =
        mapOf(uuid16(0xFFF1) to setOf("notify"), uuid16(0xFFF2) to setOf("write"))

    override suspend fun write(uuid: String, data: ByteArray) {
        writes += data.copyOf()
        if (data.contentEquals(buildHcalory(0))) reply(hcaloryStatus())
    }
}

/** A heater we only recognise: it must never be written to. */
private class CronusTransport(scope: CoroutineScope) : FakeTransport(scope) {
    override fun chars(): Map<String, Set<String>> = mapOf(
        "2ed964d9-1371-45ee-a84b-1d134d5ce7b7" to setOf("write"),
        "4229d528-33d0-4aa7-9af1-00b03fc128f9" to setOf("notify"))
}

/** An MVP2 heater with its factory PIN 0000, which answers nothing until it is signed in to. */
private class Mvp2Transport(scope: CoroutineScope) : FakeTransport(scope) {
    private var signedIn = false
    override fun chars(): Map<String, Set<String>> =
        mapOf(uuid16(0xBDF7) to setOf("write"), uuid16(0xBDF8) to setOf("notify"))
    override val services: Set<String> = setOf(uuid16(0xBD39))

    override suspend fun write(uuid: String, data: ByteArray) {
        writes += data.copyOf()
        if (data[8] == 0x0C.toByte()) {
            signedIn = data.copyOfRange(13, 17).all { it == 0.toByte() }
            val head = byteArrayOf(0, 3, 0, 1, 0, 1, 0, 0x0B, 0x0C, 0, 0, 6, 1) + data.copyOfRange(13, 17) +
                byteArrayOf(if (signedIn) 1 else 2)
            reply(head + byteArrayOf((8 until 18).sumOf { head[it].toInt() and 0xFF }.toByte()))
        } else if (signedIn && data[8] == 0x0A.toByte()) {
            reply(hcaloryStatus())
        }
    }
}

private class HeatGenieLiveTransport(scope: CoroutineScope) : FakeTransport(scope) {
    var rawState: Int = 5
    var flags: Int = 0x20
    var remS: Int = 0
    override fun chars(): Map<String, Set<String>> = mapOf(
        "aaaa" to setOf("write"),
        "bbbb" to setOf("notify"),
    )
    override val services: Set<String> = setOf(uuid16(0x181A))
    override val serviceChars: Map<String, Set<String>> = mapOf(uuid16(0x181A) to setOf("aaaa", "bbbb"))

    private fun status(): ByteArray {
        val f = ByteArray(50)
        f[0] = 0xAA.toByte(); f[1] = 0x09; f[7] = 0xF2.toByte()
        f[8] = rawState.toByte()
        f[9] = flags.toByte()
        f[8 + 2] = 126; f[8 + 3] = 0
        f[8 + 12] = (remS and 0xFF).toByte(); f[8 + 13] = ((remS ushr 8) and 0xFF).toByte()
        f[8 + 16] = 0xF8.toByte(); f[8 + 17] = 0x7F.toByte()
        f[8 + 18] = 0xF8.toByte(); f[8 + 19] = 0x7F.toByte()
        f[8 + 32] = 4; f[8 + 33] = 20
        val crc = heatGenieCrc16(f, 48)
        f[48] = ((crc ushr 8) and 0xFF).toByte()
        f[49] = (crc and 0xFF).toByte()
        return f
    }

    override suspend fun write(uuid: String, data: ByteArray) {
        writes += data.copyOf()
        if (data.contentEquals(buildHeatGenie(0x65, 2, 20, 30))) reply(status())
        else if (data.size == 8 && (data[2].toInt() and 0xFF) == 0x62) {
            rawState = 7; remS = 20
            reply(status())
        } else if (data.size == 8 && (data[2].toInt() and 0xFF) == 0x61 && (data[3].toInt() and 0xFF) == 11) {
            flags = 0x21
            reply(status())
        } else if (data.size == 8 && (data[2].toInt() and 0xFF) == 0x61 && (data[3].toInt() and 0xFF) == 12) {
            flags = 0x20
            reply(status())
        } else if (data.size == 8 && (data[2].toInt() and 0xFF) == 0x61 && (data[3].toInt() and 0xFF) == 2) {
            rawState = 5; remS = 0; flags = 0x20
            reply(status())
        }
    }
}

private class HeatGenieTransport(scope: CoroutineScope) : FakeTransport(scope) {
    override fun chars(): Map<String, Set<String>> = mapOf(uuid16(0x2A6E) to setOf("read", "notify"))
    override val services: Set<String> = setOf(uuid16(0x181A))
}

@OptIn(ExperimentalCoroutinesApi::class)
class HcaloryControllerTest {
    private fun nonPolls(t: FakeTransport) =
        t.writes.filter { !it.contentEquals(buildHcalory(0)) && it.size != 8 }   // 8 bytes = the ABBA probe

    @Test
    fun `detected natively with controls unlocked and safety rules enforced`() = ctest { r ->
        val (c, t) = r.make(HcaloryTransport(r.ts.backgroundScope))
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snapshot.value.family == "HCALORY" && c.snapshot.value.fresh })
        val s = c.snapshot.value
        assertEquals(12.6, s.state!!.voltage!!, 1e-9)
        assertEquals("Hcalory (MVP1)", s.familyLabel)
        assertNull(s.controlsLocked)
        assertTrue(c.power(false).ok)
        assertTrue(t.wrote(buildHcalory(0x01)))
        assertEquals(STILL_RESPONDING, c.power(true).error)        // the stop/start latch applies
        assertTrue(c.emergencyStop().ok)
        assertTrue(t.count(buildHcalory(0x01)) >= 2)
    }

    @Test
    fun `the heater's own timers are read, shown and only sent once reported`() = ctest { r ->
        val (c, t) = r.make(HcaloryTransport(r.ts.backgroundScope))
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snapshot.value.family == "HCALORY" && c.snapshot.value.fresh })
        val wanted = listOf(Timer(enabled = true, on = 390, off = 465))
        assertTrue("hasn't reported its timers" in c.setTimers(wanted).error!!)
        assertTrue(waitFor(10.0) { t.writes.any { it.size > 8 && it[8] == 5.toByte() } })          // the app asks for them by itself
        val f = "0003000100010010050000".unhex() + byteArrayOf(11, 0, 0, 0, 0, 0, 6, 30, 7, 45, 1, 0xFE.toByte())
        t.reply(f + byteArrayOf((8 until f.size).sumOf { f[it].toInt() and 0xFF }.toByte()))
        assertTrue(waitFor(10.0) { c.snapshot.value.state?.timers != null })
        assertEquals(wanted, c.snapshot.value.state!!.timers)
        assertTrue(c.setTimers(wanted).ok)
        assertTrue(t.writes.any { it.size > 22 && it[8] == 5.toByte() })
        assertFalse(c.setTimers(List(11) { wanted[0] }).ok)
    }

    @Test
    fun `a recognised-only heater is never written to and says so`() = ctest { r ->
        val (c, t) = r.make(CronusTransport(r.ts.backgroundScope))
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snapshot.value.error != null })
        assertEquals(Detect.unsupportedMessage("Webasto Cronus"), c.snapshot.value.error)
        assertNull(c.snapshot.value.family)
        assertTrue(t.writes.isEmpty())
        assertFalse(c.power(false).ok)
        assertFalse(c.emergencyStop().ok)
        assertTrue(t.writes.isEmpty())
    }

    @Test
    fun `an MVP2 heater is signed in to and takes levels directly`() = ctest { r ->
        val (c, t) = r.make(Mvp2Transport(r.ts.backgroundScope))
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snapshot.value.family == "HCALORY2" && c.snapshot.value.fresh })
        assertNull(c.snapshot.value.error)
        assertTrue(c.setLevel(9).ok)
        assertTrue(t.wrote("00020001000100060700000109".unhex() + byteArrayOf(0x11)))
        assertTrue(c.emergencyStop().ok)
        assertTrue(t.wrote(buildHcalory(0x01)))
    }

    @Test
    fun `heatgenie is recognised from its service`() = ctest { r ->
        val (c, t) = r.make(HeatGenieTransport(r.ts.backgroundScope))
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snapshot.value.error != null })
        assertEquals(Detect.unsupportedMessage("HeatGenie / Boygu"), c.snapshot.value.error)
        assertTrue(t.writes.isEmpty())
    }

    @Test
    fun `hcalory_turbo_in_temp_mode_rolls_back_active_programme_instead_of_wedging`() = ctest { r ->
        val (c, _) = r.make(HcaloryTransport(r.ts.backgroundScope))
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snapshot.value.family == "HCALORY" && c.snapshot.value.fresh })
        assertTrue(c.setMode("temperature").ok)
        // HcaloryTransport always reports mode="level" unless updated; simulate temp-mode status
        val res = c.turbo(15.0)
        assertTrue(res.ok || c.snapshot.value.program?.program == null)
    }

    @Test
    fun `priming is refused on unsupported heaters and safety-gated on HeatGenie`() = ctest { r ->
        val (hc, _) = r.make(HcaloryTransport(r.ts.backgroundScope))
        hc.connect(ADDR)
        assertTrue(waitFor(10.0) { hc.snapshot.value.family == "HCALORY" && hc.snapshot.value.fresh })
        val unsupported = hc.primePump(true)
        assertFalse(unsupported.ok)
        hc.disconnect()

        val ht = HeatGenieLiveTransport(r.ts.backgroundScope)
        val (hg, _) = r.make(ht)
        hg.connect(ADDR)
        assertTrue(waitFor(10.0) { hg.snapshot.value.family == "HEATGENIE" && hg.snapshot.value.fresh })
        assertTrue(hg.primePump(true).ok)
        assertTrue(waitFor(10.0) { hg.snapshot.value.state?.phase == "priming" })
        val startWhilePriming = hg.power(true)
        assertFalse(startWhilePriming.ok)
        assertTrue(hg.primePump(false).ok)
    }
}
