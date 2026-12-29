package com.dieselheater.core.controller

import com.dieselheater.core.model.Shown
import com.dieselheater.core.config.AppConfig
import com.dieselheater.core.model.unhex
import com.dieselheater.core.protocols.build
import com.dieselheater.core.protocols.buildFeaa
import com.dieselheater.core.protocols.hcaloryVersion
import com.dieselheater.core.protocols.Detect
import com.dieselheater.core.protocols.FdikProtocol
import com.dieselheater.core.model.uuid16
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** An AirHeaterBLE or V2.1 heater with a PIN that can only be changed in pairing mode. */
private class PinTransport(scope: CoroutineScope, private val v21: Boolean) : FakeTransport(scope) {
    var pin = 1234
    var pairing = false
    var reset = false
    var sample66 = OFF66
    var modeMask: Int? = null
    var maxCode = 0
    var withdrawLevel = false
    var then: Int? = null             // answers left once it has taken a new PIN
    private var answers: Int? = null
    var idle = "feaa00002f00800001000100000000000000130001e40c7f00000000006e010000000000ffff0a020201000094816d".unhex()

    private fun offered(value: Int): Boolean {
        if (pairing) {
            pin = value
            pairing = false
            answers = then
        }
        return value == pin
    }

    private fun say(frame: ByteArray) {
        answers?.let { if (it <= 0) return else answers = it - 1 }
        reply(frame)
    }

    override suspend fun write(uuid: String, data: ByteArray) {
        writes += data.copyOf()
        val d = data.map { it.toInt() and 0xFF }
        if (v21) {
            if (d[0] != 0xFE) return
            when (d[6] to d[7]) {
                6 to 0 -> say(buildFeaa(0x86, 0, byteArrayOf(if (offered(d[8] + 100 * d[9])) 1 else 0)))
                0 to 0 -> say(idle)
                1 to 0 -> if (withdrawLevel) {
                    withdrawLevel = false
                    say(buildFeaa(0x80, 3, ByteArray(21).also { it[18] = 0x82.toByte() }))
                }
                0 to 3 -> modeMask?.let { mask ->
                    say(buildFeaa(0x80, 3, ByteArray(21).also { it[18] = (0x80 or mask).toByte(); it[19] = maxCode.toByte() }))
                }
                3 to 3 -> { pin = 1234; reset = true }
            }
        } else if (d[0] == 0xAA && offered(d[2] * 100 + d[3])) {
            say(sample66)
        }
    }
}

private val OFF66 = "da077273776f726471787673f56faa6415617077f56e386470617073766e8d6470a97373136f726470617373776f7264".unhex()

private fun HeaterController.snap() = snapshot.value

/** What is offered depends on the heater, and a PIN change or reset is checked, not assumed. */
class SupportedOnlyTest {
    @Test
    fun stepped_heater_requires_a_reported_level_for_automatic_burn() {
        val p = FdikProtocol()
        assertTrue(p.parse("aa55bd01320cfb".unhex()))
        assertTrue(p.parse("aa55dd011604f7".unhex()))
        assertTrue(p.supportsProgrammes())
        assertFalse(p.canAutoBurn())
        assertTrue(p.parse("aa55dd000303e2".unhex()))
        assertTrue(p.canAutoBurn())
    }

    @Test
    fun late_v21_details_enable_only_a_new_request() = ctest { r ->
        val t = PinTransport(backgroundScope, true)
        val c = r.controller({ t })
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        val before = t.writes.size
        fun runs() = t.writes.drop(before).filter { it.size > 9 && it[0] == 0xfe.toByte() && it[6] == 1.toByte() }
        assertFalse(c.snap().programmesSupported)
        assertFalse(c.turbo(5.0).ok)
        t.deliver(buildFeaa(0x80, 3, ByteArray(21).also { it[18] = 0x81.toByte(); it[19] = 1 }))
        assertTrue(waitFor { c.snap().programmesSupported })
        assertTrue(runs().isEmpty())
        assertTrue(c.turbo(5.0).ok)
        assertEquals(listOf(0 to 4, 1 to 4), runs().map { it[7].toInt() to it[9].toInt() })
    }

    @Test
    fun programme_rechecks_support_before_power_on() = ctest { r ->
        val t = PinTransport(backgroundScope, true).apply { modeMask = 1 }
        val c = r.controller({ t })
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh && c.snap().caps?.modes == listOf("level") })
        t.withdrawLevel = true
        val before = t.writes.size
        assertFalse(c.turbo(5.0).ok)
        val runs = t.writes.drop(before).filter { it.size > 7 && it[0] == 0xfe.toByte() && it[6] == 1.toByte() }
        assertEquals(listOf(0), runs.map { it[7].toInt() })
    }

    @Test
    fun emergency_after_level_cancels_pending_power_on() = ctest { r ->
        val t = PinTransport(backgroundScope, true).apply { modeMask = 1 }
        val c = r.controller({ t })
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh && c.snap().caps?.modes == listOf("level") })
        val before = t.writes.size
        fun powers() = t.writes.drop(before).filter {
            it.size > 7 && it[0] == 0xfe.toByte() && it[6] == 1.toByte()
        }.map { it[7].toInt() }
        val start = async { c.turbo(5.0) }
        assertTrue(waitFor { powers().isNotEmpty() })
        assertEquals(listOf(0), powers())
        assertTrue(c.emergencyStop().ok)
        assertFalse(start.await().ok)
        delay(600)
        assertTrue(powers().size >= 2 && powers().all { it == 0 })
    }

    @Test
    fun auto_burn_rechecks_mask_before_dispatch() = checkAutoBurnMask(false)

    @Test
    fun auto_burn_rechecks_mask_after_dispatch() = checkAutoBurnMask(true)

    private fun checkAutoBurnMask(afterSend: Boolean) = ctest { r ->
        val t = PinTransport(backgroundScope, true).apply { modeMask = 1 }
        val c = r.controller({ t }, cfg = mapOf("burn_off_on_start" to true))
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh && c.snap().programmesSupported })
        val before = t.writes.size
        t.idle = t.idle.copyOf().also {
            it[10] = 2
            it[11] = 1
            it[12] = 3
            it[it.lastIndex] = it.dropLast(1).sumOf { b -> b.toInt() }.toByte()
        }
        fun powers() = t.writes.drop(before).filter {
            it.size > 7 && it[0] == 0xfe.toByte() && it[6] == 1.toByte()
        }.map { it[7].toInt() }
        t.deliver(t.idle)
        if (afterSend) assertTrue(waitFor { powers() == listOf(1) })
        t.deliver(buildFeaa(0x80, 3, ByteArray(21).also { it[18] = 0x82.toByte() }))
        assertTrue(waitFor { c.snap().state?.phase == "running" && !c.snap().programmesSupported })
        delay(600)
        assertEquals(if (afterSend) listOf(1) else emptyList(), powers())
        assertEquals(afterSend, c.snap().program?.program != null)
        assertTrue(c.stopHeater(true).ok)
        assertEquals(if (afterSend) listOf(1, 0) else listOf(0), powers())
    }

    @Test
    fun restricted_automatic_burns_do_not_replace_stop() = ctest { r ->
        val t = PinTransport(backgroundScope, true).apply { modeMask = 6 }
        val c = r.controller({ t }, cfg = mapOf("burn_off_on_start" to true, "burn_off_on_stop" to true))
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh && c.snap().caps?.modes == listOf("temperature", "ventilation") })
        val before = t.writes.size
        t.idle = t.idle.copyOf().also {
            it[10] = 2
            it[11] = 2
            it[12] = 21
            it[it.lastIndex] = it.dropLast(1).sumOf { b -> b.toInt() }.toByte()
        }
        assertTrue(waitFor { c.snap().state?.phase == "running" })
        assertTrue(c.stopHeater().ok)
        val runs = t.writes.drop(before).filter { it.size > 7 && it[0] == 0xfe.toByte() && it[6] == 1.toByte() }
        assertEquals(listOf(0), runs.map { it[7].toInt() })
    }

    @Test
    fun v21_both_start_frames_respect_the_advertised_maximum() = ctest { r ->
        for ((code, maximum) in listOf(1 to 4, 2 to 5, 0 to 10)) {
            val t = PinTransport(backgroundScope, true).apply { modeMask = 1; maxCode = code }
            val c = r.controller({ t })
            c.connect(ADDR)
            assertTrue(waitFor { c.snap().fresh && c.snap().caps?.modes == listOf("level") })
            assertTrue(c.snap().programmesSupported)
            val before = t.writes.size
            assertTrue(c.turbo(5.0).ok)
            val runs = t.writes.drop(before).filter { it.size > 7 && it[0] == 0xfe.toByte() && it[6] == 1.toByte() }
            assertEquals(listOf(0, 1), runs.map { it[7].toInt() })
            assertEquals(listOf(maximum, maximum), runs.map { it[9].toInt() })
        }
    }

    @Test
    fun restricted_v21_refuses_programmes_without_run_frames() = ctest { r ->
        val t = PinTransport(backgroundScope, true).apply { modeMask = 6 }
        val c = r.controller({ t })
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh && c.snap().caps?.modes == listOf("temperature", "ventilation") })
        val before = t.writes.size
        assertFalse(c.snap().programmesSupported)
        assertFalse(c.turbo(5.0).ok)
        assertFalse(c.burnOffNow(5.0).ok)
        assertFalse(t.writes.drop(before).any { it.size > 7 && it[0] == 0xfe.toByte() && it[6] == 1.toByte() })
    }

    @Test
    fun `the PIN changes only when the heater takes it`() = ctest { r ->
        for (v21 in listOf(false, true)) {
            val t = PinTransport(backgroundScope, v21)
            val saved = mutableListOf<Int>()
            val c = r.controller({ t }, saveConfig = { saved += it.pin })
            c.connect(ADDR)
            assertTrue(waitFor { c.snap().fresh })
            val res = c.changePin("4321")
            assertFalse(res.ok)
            assertTrue("pairing" in res.error!!, res.error)
            assertFalse(4321 in saved)
            delay(5_000)
            assertTrue(c.snap().fresh && c.snap().error == null)               // still talking with the old one
            t.pairing = true
            assertEquals(CmdResult(true), c.changePin("4321"))
            assertEquals(4321, t.pin)
            assertEquals(4321, saved.last())
            val age = t.writes.size
            delay(5_000)
            assertTrue(t.writes.size > age && c.snap().statusAge!! < 3)        // and polling goes on with it
            assertEquals(1, t.connects)
        }
    }

    @Test
    fun `a new PIN the heater answered to is kept when the next answer is lost`() = ctest { r ->
        for (v21 in listOf(false, true)) {
            val t = PinTransport(backgroundScope, v21)
            val saved = mutableListOf<Int>()
            val c = r.controller({ t }, saveConfig = { saved += it.pin })
            c.connect(ADDR)
            assertTrue(waitFor { c.snap().fresh })
            t.pairing = true
            t.then = 1
            val res = c.changePin("4321")
            assertFalse(res.ok)
            assertTrue("stopped answering" in res.error!!, res.error)
            assertEquals(4321, saved.last())
        }
    }

    @Test
    fun `the PIN is not changed or reset while the heater is on`() = ctest { r ->
        val t = PinTransport(backgroundScope, false).also { it.sample66 = ENC66_SAMPLE }
        val c = r.controller({ t })
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        t.pairing = true
        assertTrue("Stop the heater first" in c.changePin("4321").error!!)
        assertFalse(c.factoryReset().ok)
        assertEquals(1234, t.pin)
        assertTrue(t.writes.none { it[0] == 0xAA.toByte() && (it[2].toInt() != 12 || it[3].toInt() != 34) })
    }

    @Test
    fun `a bad PIN is never sent`() = ctest { r ->
        val t = PinTransport(backgroundScope, false)
        val c = r.controller({ t })
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        for (bad in listOf("12", "abcd", "", "12345", "١٢٣٤")) assertFalse(c.changePin(bad).ok)
        assertTrue(t.writes.all { it[0] != 0xAA.toByte() || (it[2].toInt() == 12 && it[3].toInt() == 34) })
    }

    @Test
    fun `factory reset goes back to the factory PIN`() = ctest { r ->
        val t = PinTransport(backgroundScope, true).also { it.pin = 4321 }
        val saved = mutableListOf<Int>()
        val c = r.controller({ t }, cfg = mapOf("pin" to 4321), saveConfig = { saved += it.pin })
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        assertTrue(c.factoryReset().ok)
        assertTrue(t.reset)
        assertEquals(1234, saved.last())
        val old = r.controller({ PinTransport(backgroundScope, false) })
        old.connect(ADDR)
        assertTrue(waitFor { old.snap().fresh })
        assertFalse(old.factoryReset().ok)
    }

    @Test
    fun `an older heater is shown in the chosen units and never sent a clock or setting`() = ctest { r ->
        val t = r.fake()
        t.sample = "aa6601010003640002180089006900170000008b".unhex()
        val c = r.controller({ t }, cfg = mapOf("auto_sync_clock" to true), saveConfig = {})
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        assertEquals(Shown(altitude = 100), c.snap().shown)
        c.setConfig(buildJsonObject { put("units", "imperial"); put("clock_12h", true); put("label_soot", false) })
        val s = c.snap()
        assertEquals("F" to "C", s.shown.tempUnit to s.shown.stepUnit)
        assertEquals(328 to "ft", s.shown.altitude to s.shown.altitudeUnit)
        assertEquals("gal_uk", s.shown.volumeUnit)
        assertEquals(listOf(true, true, false), listOf(s.shown.clock12h, s.shown.labelFuel, s.shown.labelSoot))
        assertEquals(listOf("level", "temperature"), s.openModes)
        delay(3_000)
        assertTrue(t.writes.none { it[4].toInt() == 10 })
        val n = t.writes.count { !it.contentEquals(build(1, 0)) }
        assertTrue("not supported" in c.setSetting("sync_clock", 0).error!!)
        assertEquals(n, t.writes.count { !it.contentEquals(build(1, 0)) })
    }

    @Test
    fun `the advertised model is kept for reconnecting`() = ctest { r ->
        val maker = "0102" + "010300" + "00" + "05AA" + "BD02" + "AABBCCDDEEFF"
        assertEquals("MVP1_3", hcaloryVersion(maker))
        val c = Detect.candidates(mapOf(uuid16(0xFFF1) to setOf("notify"), uuid16(0xFFF2) to setOf("write")))
        assertEquals("HCALORY12", Detect.probeOrder(c, maker).first().family)
        assertEquals("HCALORY", Detect.probeOrder(c, "ECB012345678").first().family)
        assertEquals("ABBA", Detect.probeOrder(c).first().family)
        val t = r.fake().also { it.advert = maker }
        var stored: AppConfig? = null
        val k = r.controller({ t }, saveConfig = { stored = it })
        k.connect(ADDR)
        assertTrue(waitFor { stored != null })
        assertEquals(maker, stored!!.lastDeviceAdvert)
    }

    @Test
    fun `units and clock apply with no heater connected`() = ctest { r ->
        val c = r.controller({ r.fake() }, saveConfig = {})
        c.setConfig(buildJsonObject { put("units", "us"); put("clock_12h", true) })
        assertEquals(Shown("F", altitudeUnit = "ft", volumeUnit = "gal_us", clock12h = true), c.snap().shown)
    }

    @Test
    fun `the exported log keeps 24-hour times`() = ctest { r ->
        val c = r.controller({ r.fake() }, saveConfig = {})
        val before = c.exportLogText(version = "x", revision = "1", zone = java.time.ZoneOffset.UTC)
        c.setConfig(buildJsonObject { put("clock_12h", true) })
        val after = c.exportLogText(version = "x", revision = "1", zone = java.time.ZoneOffset.UTC)
        assertFalse(Regex("[AP]M").containsMatchIn(after + before))
    }
}
