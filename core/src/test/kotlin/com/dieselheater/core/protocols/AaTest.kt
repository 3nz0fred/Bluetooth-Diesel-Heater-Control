package com.dieselheater.core.protocols

import com.dieselheater.core.model.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.util.Random

private fun H(s: String) = s.unhex()
private fun near(exp: Double, act: Double?, tol: Double = 1e-6) {
    assertNotNull(act); assertEquals(exp, act!!, tol)
}
private fun assertFrames(exp: List<ByteArray>, act: List<ByteArray>) {
    assertEquals(exp.map { it.hex() }, act.map { it.hex() })
}

private val FIVE_PAST_ONE = WallClock { java.time.LocalDateTime.of(2026, 12, 25, 13, 5) }
private const val PLAIN55 = "aa5500010303e8030108007e00c800190000"

private val ENC66 = com.dieselheater.core.controller.ENC66_SAMPLE

class AaTest {
    @Test
    fun `test_command_vectors`() {
        assertEquals("aa550c220100002f", build(1, 0, 1234).hex())
        assertEquals("aa550c2203010032", build(3, 1, 1234).hex())
        assertEquals("aa550c2203000031", build(3, 0, 1234).hex())
        assertEquals("aa550c2202010031", build(2, 1, 1234).hex())
        assertEquals("aa550c2202020032", build(2, 2, 1234).hex())
        assertEquals("aa550c220419004b", build(4, 25, 1234).hex())
        assertEquals("aa550c220afe0137", build(10, 510, 1234).hex())
    }

    @Test
    fun `test_status_request_uses_pin`() {
        assertEquals("aa550c220100002f", AaProtocol(pin = 1234).statusRequest().hex())
    }

    @Test
    fun `test_parse_aa55_plain`() {
        val p = AaProtocol()
        assertTrue(p.parse(H(PLAIN55)))
        val s = p.state
        assertEquals("AA55", p.family)
        assertEquals(true, s.powerOn)
        assertEquals(3, s.errorCode)
        assertEquals("Supply voltage overrun", s.errorText)
        assertEquals("running", s.phase)
        assertEquals(1000, s.altitude)
        assertEquals("level", s.mode)
        assertEquals(8, s.setLevel)
        near(12.6, s.voltage)
        assertEquals(200.0, s.caseTemp)
        assertEquals(25.0, s.cabinTemp)
    }

    @Test
    fun `test_parse_aa66_plain`() {
        val p = AaProtocol()
        assertTrue(p.parse(H("aa6600010003e8030108007e00c8001900030000")))
        assertEquals("AA66", p.family)
        assertEquals(3, p.state.errorCode)
        assertEquals("Ignition unit fault", p.state.errorText)
        assertEquals(25.0, p.state.cabinTemp)
    }

    private fun encPlainFrame(header: Int = 0x66): ByteArray {
        val f = ByteArray(48)
        f[0] = 0xAA.toByte(); f[1] = header.toByte()
        f[3] = 1          // running
        f[5] = 2          // ignition
        putBE(f, 6, 15000)   // altitude /10 -> 1500
        f[8] = 2          // temperature mode
        f[9] = 22         // set temp
        f[10] = 6         // set level
        putBE(f, 11, 124)   // 12.4 V
        putBE(f, 13, 85)    // case 85
        putBE(f, 19, 510)   // clock 08:30
        f[26] = 2         // language German
        f[27] = 0         // celsius
        f[28] = 4         // tank 20 L
        f[29] = 1         // pump 22 ul
        f[30] = 1         // feet
        f[31] = 1         // auto start/stop on
        putBE(f, 32, 187)   // cabin 18.7
        f[34] = (-2).toByte()    // offset -2
        f[35] = 0         // AA66-enc error
        f[36] = 5         // backlight
        f[37] = 1         // CO sensor present
        putBE(f, 38, 3)     // CO 3 ppm
        f[44] = 1         // mb version
        return f
    }

    private fun putBE(f: ByteArray, i: Int, v: Int) {
        f[i] = (v shr 8).toByte(); f[i + 1] = v.toByte()
    }

    @Test
    fun `test_encrypted_roundtrip`() {
        val raw = xorPassword(encPlainFrame())
        assertEquals(0x07, raw[1].toInt())
        val p = AaProtocol()
        assertTrue(p.parse(raw))
        val s = p.state
        assertEquals("AA66-enc", p.family)
        assertEquals(true, s.powerOn)
        assertEquals("ignition", s.phase)
        assertEquals(1500, s.altitude)
        assertEquals("temperature", s.mode)
        assertEquals(22.0, s.setTemp)
        assertEquals(6, s.setLevel)
        near(12.4, s.voltage)
        assertEquals(85.0, s.caseTemp)
        near(18.7, s.cabinTemp)
        assertEquals(3.0, s.coPpm)
        assertEquals("ft", s.altitudeUnit)
        assertEquals("C", s.tempUnit)
        assertEquals(2, s.settings["language"])
        assertEquals(4, s.settings["tank_volume"])
        assertEquals(1, s.settings["pump_type"])
        assertEquals(1, s.settings["auto_start_stop"])
        assertEquals(-2, s.settings["temp_offset"])
        assertEquals(5, s.settings["backlight"])
        assertEquals(0, s.errorCode)
        assertEquals("", s.errorText)
    }

    @Test
    fun `test_encrypted_fahrenheit_set_temp_converted`() {
        val f = encPlainFrame()
        f[27] = 1
        f[9] = 72  // 72 F -> 22.2 C
        val p = AaProtocol()
        p.parse(xorPassword(f))
        assertEquals("F", p.state.tempUnit)
        near(22.2, p.state.setTemp, 0.1)
    }

    @Test
    fun `test_xor_is_symmetric`() {
        val data = ByteArray(48).also { Random(7).nextBytes(it) }
        assertArrayEquals(data, xorPassword(xorPassword(data)))
    }

    @Test
    fun `test_clamps_out_of_range`() {
        val p = AaProtocol()
        p.parse(H(PLAIN55))  // level mode
        assertEquals(build(4, 10, 1234).hex(), p.cmdLevel(11).last().hex())
        assertEquals(build(4, 1, 1234).hex(), p.cmdLevel(0).last().hex())
        val frames = p.cmdTemp(50.0)
        assertEquals(build(2, 2, 1234).hex(), frames[0].hex())  // switches to temperature mode first
        assertEquals(build(4, 36, 1234).hex(), frames.last().hex())
    }

    @Test
    fun `test_value_commands_always_restate_the_mode`() {
        val p = AaProtocol()
        p.parse(H(PLAIN55))  // level mode
        assertFrames(listOf(build(2, 1, 1234), build(4, 5, 1234)), p.cmdLevel(5))
        assertFrames(listOf(build(2, 2, 1234), build(4, 22, 1234)), p.cmdTemp(22.0))
    }

    @Test
    fun `test_setting_commands`() {
        val p = AaProtocol()
        assertFrames(listOf(build(15, 1, 1234)), p.cmdSetting("temp_unit", 1))
        assertFrames(listOf(build(20, -3, 1234)), p.cmdSetting("temp_offset", -3))
        assertFrames(listOf(build(3, 1, 1234)), p.cmdPower(true))
        assertFrames(listOf(build(2, 2, 1234)), p.cmdMode("temperature"))
    }

    // Captured 2026-11-18 from a real heater while running at level 5.
    private val REAL_AA66_ENC = H("da077272776c726471787673f56faa6415617077f56e386470617073766e8d6470a9737313" +
        "6f726470617373776f7264")

    @Test
    fun `test_real_heater_capture`() {
        val p = AaProtocol()
        assertTrue(p.parse(REAL_AA66_ENC))
        val s = p.state
        assertEquals("AA66-enc", p.family)
        assertTrue(s.powerOn == true && s.phase == "running")
        assertTrue(s.mode == "level" && s.setLevel == 5)
        near(20.0, s.cabinTemp)
        assertEquals(216.0, s.caseTemp)
        near(13.0, s.voltage)
        assertTrue(s.errorCode == 0 && s.coPpm == null)
        assertEquals("19:14", s.info["Heater clock"])
        assertEquals(100, s.settings["backlight"])
        assertEquals(330, s.settings["timer_start"])
    }

    private fun captureWith(vararg changes: Pair<Int, Int>): AaProtocol {
        val f = xorPassword(REAL_AA66_ENC)
        for ((at, value) in changes) f[at] = value.toByte()
        return AaProtocol().also { assertTrue(it.parse(xorPassword(f))) }
    }

    @Test
    fun `a timer value of 255 minutes is not mistaken for unsupported`() {
        val p = captureWith(21 to 0, 22 to 255, 23 to 0, 24 to 255, 25 to 1)   // 04:15, for 4 h 15 min
        assertEquals(255, p.state.settings["timer_start"])
        assertEquals(255, p.state.settings["timer_duration"])
        assertTrue(p.capabilities().settings.map { it.key }.containsAll(listOf("timer_start", "timer_duration", "timer_enabled")))
    }

    private fun sent(frames: List<ByteArray>) = frames.map { (it[4].toInt() and 0xFF) to ((it[5].toInt() and 0xFF) or ((it[6].toInt() and 0xFF) shl 8)) }

    /** 13:05 by the clock, with a timer for 06:06, 90 minutes, off. */
    private var at = 100.0
    private fun timerHeater() = AaProtocol(clock = FIVE_PAST_ONE, mono = Mono { at }).also {
        val f = xorPassword(REAL_AA66_ENC)
        for ((i, v) in listOf(21 to 1, 22 to 110, 23 to 0, 24 to 90, 25 to 0)) f[i] = v.toByte()
        assertTrue(it.parse(xorPassword(f)))
    }

    @Test
    fun `a timer change sends the clock, the start and the run time together`() {
        assertEquals(listOf(10 to 785, 11 to 420, 12 to 90), sent(timerHeater().cmdSetting("timer_start", 420)))
        assertEquals(listOf(10 to 785, 11 to 366, 12 to 0), sent(timerHeater().cmdSetting("timer_duration", 0)))
    }

    @Test
    fun `two quick timer changes do not undo each other`() {
        val p = timerHeater()
        p.cmdSetting("timer_start", 420)
        assertEquals(listOf(10 to 785, 11 to 420, 12 to 30), sent(p.cmdSetting("timer_duration", 30)))
        at += 60
        assertEquals(listOf(10 to 785, 11 to 366, 12 to 60), sent(p.cmdSetting("timer_duration", 60)))
    }

    @Test
    fun `switching the timer on sets the clock first`() {
        assertEquals(listOf(10 to 785, 13 to 1), sent(timerHeater().cmdSetting("timer_enabled", 1)))
        assertEquals(listOf(13 to 0), sent(timerHeater().cmdSetting("timer_enabled", 0)))
    }

    @Test
    fun `a timer value the heater never told us is not made up`() {
        val p = AaProtocol(clock = FIVE_PAST_ONE)
        assertTrue(p.parse(H(PLAIN55)))
        assertEquals(listOf(10 to 785, 11 to 420), sent(p.cmdSetting("timer_start", 420)))
        assertEquals(listOf(10 to 785, 11 to 420, 12 to 60), sent(p.cmdSetting("timer_duration", 60)))
    }

    @Test
    fun `switched on but resting is not shown as off`() {
        for (step in listOf(0, 3, 4)) {
            val s = captureWith(3 to 3, 5 to step).state
            assertEquals(true, s.powerOn)
            assertEquals("waiting", s.phase)
        }
    }

    @Test
    fun `a heater without a timer shows no timer rows`() {
        assertTrue(captureWith(25 to 255).state.settings.keys.none { it.startsWith("timer_") })
    }

    @Test
    fun `unset timer and clock fields`() {
        val s = captureWith(19 to 255, 20 to 255, 21 to 255, 22 to 255, 23 to 255, 24 to 255, 25 to 0).state
        assertFalse("timer_start" in s.settings)
        assertFalse("Heater clock" in s.info)
        assertEquals(65535, s.settings["timer_duration"])                       // runs with no time limit
        assertEquals(0, s.settings["timer_enabled"])
    }

    // From a public report: this board sends the same clock value for as long as it runs,
    // 208 for its brightest backlight, and 21 ("Bluetooth on") in place of a tank size.
    private val FROZEN_CLOCK = H("da077172776c7e08712c7073e16ff964456171739d6e1c6470607372627a8d648f978c73a76f" +
        "72647361516277627264")

    private fun clockFrame(minutes: Int): ByteArray {
        val f = xorPassword(FROZEN_CLOCK)
        f[19] = (minutes shr 8).toByte(); f[20] = minutes.toByte()
        return xorPassword(f)
    }

    private fun syncHelp(p: AaProtocol) = p.capabilities().settings.first { it.key == "sync_clock" }.help

    @Test
    fun `a clock that never moves is not shown as the time`() {
        var now = 1000.0
        val p = AaProtocol(mono = { now })
        assertTrue(p.parse(FROZEN_CLOCK))
        assertEquals("03:54", p.state.info["Heater clock"])
        now += 75
        p.parse(FROZEN_CLOCK)
        assertEquals("03:54", p.state.info["Heater clock"])          // a minute can pass between two readings
        now += 20
        p.parse(FROZEN_CLOCK)
        assertNull(p.state.info["Heater clock"]); assertEquals("03:54", p.state.info["Clock last set"])
        assertTrue("last set" in syncHelp(p))
        p.parse(clockFrame(8 * 60))                                   // a sync moves it once: still not a clock
        assertNull(p.state.info["Heater clock"]); assertEquals("08:00", p.state.info["Clock last set"])
        now += 60
        p.parse(clockFrame(8 * 60 + 1))                               // ticking on by a minute is a clock
        assertEquals("08:01", p.state.info["Heater clock"]); assertNull(p.state.info["Clock last set"])
        assertFalse("last set" in syncHelp(p))
    }

    /** A heater, its clock (seconds) and the phone's time of day, all set by the test. */
    private inner class Timed {
        var now = 1000.0
        var time: java.time.LocalDateTime = java.time.LocalDateTime.of(2026, 10, 14, 22, 26)
        val p = AaProtocol(clock = { time }, mono = { now }, wall = { 5e8 + now })
        fun reads(minutes: Int): Map<String, String> { p.parse(clockFrame(minutes)); return p.state.info.filterKeys { "clock" in it.lowercase() } }
        fun sync() { p.cmdSetting("sync_clock", 0) }
    }

    @Test
    fun `a heater that hides its time is counted on from our sync`() {
        val h = Timed()
        h.reads(600)
        h.sync()
        h.reads(600)                                                  // not taken yet: nothing to count from
        assertNull(h.p.clockSet)
        assertEquals(mapOf("Heater clock" to "22:26"), h.reads(1346)) // it may still turn out to run
        h.now += 125
        assertEquals(mapOf("Heater clock (est.)" to "22:28"), h.reads(1346))
        assertTrue("last set" in syncHelp(h.p))
        h.now += 7200
        assertEquals(mapOf("Heater clock (est.)" to "00:28"), h.reads(1346))
        assertEquals(mapOf("Clock last set" to "08:00"), h.reads(480)) // set by something else: we can't know its time
    }

    @Test
    fun `a failed sync keeps the estimate and a second one is not a tick`() {
        val h = Timed()
        h.sync()
        h.reads(1346)
        h.now += 3600
        h.time = h.time.withHour(23)
        h.sync()                                                      // never arrives
        assertEquals(mapOf("Heater clock (est.)" to "23:26"), h.reads(1346))
        h.time = h.time.withHour(22).withMinute(27)
        h.sync()                                                      // one minute on from the last sync
        assertEquals(mapOf("Heater clock (est.)" to "22:27"), h.reads(1347))
    }

    @Test
    fun `a remembered sync counts at once and a running clock never does`() {
        val h = Timed()
        h.p.clockSet = 1346 to 5e8 + 1000 - 7200                      // kept from an earlier connection
        assertEquals(mapOf("Heater clock (est.)" to "00:26"), h.reads(1346))
        h.now += 60
        assertEquals(mapOf("Heater clock" to "22:27"), h.reads(1347)) // it ticked: believe the heater
        assertNull(h.p.clockSet)
        h.p.clockSet = 1347 to 5e8 + 1e6                              // the phone's clock went backwards
        assertEquals(mapOf("Heater clock" to "22:27"), h.reads(1347))
    }

    private fun powerFrame(volts10: Int, case: Int): ByteArray {
        val f = xorPassword(FROZEN_CLOCK)
        f[11] = (volts10 shr 8).toByte(); f[12] = volts10.toByte()
        f[13] = (case shr 8).toByte(); f[14] = case.toByte()
        return xorPassword(f)
    }

    @Test
    fun `exchanger is blank when a resting heater measures nothing`() {
        val p = AaProtocol()
        p.parse(powerFrame(0, 0))              // standby on some boards: supply and exchanger both 0
        assertNull(p.state.caseTemp)
        p.parse(powerFrame(124, 0))            // measuring: a real 0 degrees
        assertEquals(0.0, p.state.caseTemp)
        p.parse(powerFrame(0, 40))
        assertEquals(40.0, p.state.caseTemp)
    }

    @Test
    fun `a ticking clock stays shown past midnight`() {
        var now = 0.0
        val p = AaProtocol(mono = { now })
        for (i in 0 until 10) {
            val m = (1435 + i) % 1440
            p.parse(clockFrame(m))
            assertEquals("%02d:%02d".format(m / 60, m % 60), p.state.info["Heater clock"])
            now += 60
        }
    }

    @Test
    fun `the backlight has two scales and Bluetooth is not a tank size`() {
        val p = AaProtocol()
        p.parse(FROZEN_CLOCK)
        assertFalse("tank_volume" in p.state.settings)
        assertTrue(p.capabilities().settings.none { it.key == "tank_volume" })
        assertEquals(208, p.state.settings["backlight"])
        val options = p.capabilities().settings.first { it.key == "backlight" }.options!!
        assertEquals((200..208).toList(), options.map { it.first })
        val ok = captureWith(28 to 10, 36 to 100).state.settings
        assertEquals(10, ok["tank_volume"]); assertEquals(100, ok["backlight"])
    }

    @Test
    fun `test_unsupported_255_settings_are_hidden`() {
        val p = AaProtocol()
        p.parse(REAL_AA66_ENC)  // altitude unit byte is 0xFF on this heater
        assertFalse("altitude_unit" in p.state.settings)
        assertNull(p.state.altitudeUnit)
        val keys = p.capabilities().settings.map { it.key }.toSet()
        assertFalse("altitude_unit" in keys)
    }

    @Test
    fun `test_timer_warns_it_starts_unattended`() {
        val timed = xorPassword(xorPassword(ENC66).also { it[23] = 0; it[24] = 90 })       // a run time of 90 min
        val spec = AaProtocol().also { it.parse(timed) }.capabilities().settings.associateBy { it.key }
        assertTrue("by itself" in spec.getValue("timer_enabled").help)
    }

    @Test
    fun `test_fan_only_needs_opt_in_or_a_supporting_board`() {
        val p = AaProtocol()
        assertFalse("ventilation" in p.capabilities().modes)
        assertThrows(IllegalArgumentException::class.java) { p.cmdMode("ventilation") }
        p.allowVentilation = true                        // user opted in
        assertTrue("ventilation" in p.capabilities().modes)
        assertFrames(listOf(build(2, 3, 1234)), p.cmdMode("ventilation"))
        val f = encPlainFrame()
        f[44] = 4                                         // mainboard v4 supports it
        val q = AaProtocol()
        q.parse(xorPassword(f))
        assertTrue("ventilation" in q.capabilities().modes)
    }

    @Test
    fun `test_fan_only_status_is_decoded`() {
        val f = encPlainFrame()
        f[5] = 6; f[8] = 3                                 // step 6, mode 3
        val p = AaProtocol()
        p.parse(xorPassword(f))
        assertTrue(p.state.phase == "ventilation" && p.state.mode == "ventilation")
        assertTrue("ventilation" in p.capabilities().modes)
    }

    @Test
    fun `the backlight goes up to 100 until the heater says otherwise`() {
        val spec = AaProtocol().also { it.parse(ENC66) }.capabilities().settings.associateBy { it.key }
        assertEquals(100 to "100", spec.getValue("backlight").options!!.last())
    }

    @Test
    fun `test_parse_garbage_returns_false`() {
        val p = AaProtocol()
        val rnd = ByteArray(30).also { Random(11).nextBytes(it) }
        rnd[0] = 0x01  // keep it from accidentally being an AA header
        for (junk in listOf(ByteArray(0), ByteArray(5), rnd, H("aa55"), H("aa66001122"))) {
            assertFalse(p.parse(junk))
        }
    }

    @Test
    fun `frame_length_is_48_for_encrypted_and_null_for_plain`() {
        val p = AaProtocol()
        assertEquals(48, p.frameLength(REAL_AA66_ENC.copyOf(2)))
        assertNull(p.frameLength(H("aa55")))
        assertNull(p.frameLength(H("aa66")))
        assertNull(p.frameLength(H("aa")))
    }

    @Test
    fun `test_capabilities_lists_settings`() {
        assertTrue(AaProtocol().capabilities().settings.isEmpty())          // the older heaters report none
        val caps = AaProtocol().also { it.parse(ENC66) }.capabilities()
        val keys = caps.settings.map { it.key }.toSet()
        assertTrue(setOf("language", "temp_unit", "tank_volume", "pump_type", "temp_offset", "sync_clock").all { it in keys })
        assertEquals(listOf("level", "temperature"), caps.modes)
    }
}
