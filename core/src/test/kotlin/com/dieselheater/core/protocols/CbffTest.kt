package com.dieselheater.core.protocols

import com.dieselheater.core.model.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.util.Random

private fun H(s: String) = s.unhex()
private fun assertFrames(exp: List<ByteArray>, act: List<ByteArray>) {
    assertEquals(exp.map { it.hex() }, act.map { it.hex() })
}

private const val MAC = "DC32623528D3"
private val CAPTURED = H("feaa00002f00800001000100000000000000130001e40c7f00000000006e010000000000" +
    "ffff0a020201000094816d")

private fun fixChecksum(f: ByteArray): ByteArray {
    var sum = 0
    for (i in 0 until f.size - 1) sum += f[i].toInt() and 0xFF
    f[f.size - 1] = (sum and 0xFF).toByte()
    return f
}

private class FakeMono(var t: Double = 1000.0) : Mono {
    override fun now(): Double = t
}

class CbffTest {
    @Test
    fun `test_normalize_mac`() {
        assertEquals(MAC, normalizeMac("dc:32:62:35:28:d3"))
        assertEquals(MAC, normalizeMac("DC-32-62-35-28-D3"))
    }

    @Test
    fun `test_crypt_vectors`() {
        assertEquals("ca884041485d4151c2", crypt(H("feaa000009000000b1"), MAC).hex())
        assertEquals("ca8840414c5d405072008ffcbd", crypt(H("feaa00000d000101010affffc0"), MAC).hex())
        assertEquals(CAPTURED.hex(), crypt(crypt(CAPTURED, MAC), MAC).hex())
    }

    @Test
    fun `test_status_request_encrypted_with_mac`() {
        assertEquals("ca884041485d4151c2", CbffProtocol(mac = "dc:32:62:35:28:d3").statusRequest().hex())
    }

    @Test
    fun `test_handshake_and_power_frames`() {
        val p = CbffProtocol(pin = 1234)
        assertFrames(listOf(H("feaa00000b000600220ce7")), p.handshake())
        p.state.mode = "temperature"; p.state.setTemp = 26.0; p.state.powerOn = true
        assertFrames(listOf(H("feaa00000d000100021affffd0")), p.cmdPower(false))
        p.state.powerOn = false
        assertFrames(listOf(H("feaa00000d000101021affffd1")), p.cmdPower(true))
    }

    @Test
    fun `test_set_level_encrypted_vector`() {
        val p = CbffProtocol(mac = MAC)
        p.state.powerOn = true; p.state.mode = "level"
        assertFrames(listOf(H("ca8840414c5d405072008ffcbd")), p.cmdLevel(10))
    }

    @Test
    fun `test_set_level_while_off_keeps_heater_off`() {
        val p = CbffProtocol()
        p.state.powerOn = false
        val frame = p.cmdLevel(4)[0]
        assertEquals("0100", frame.copyOfRange(6, 8).hex())
        assertEquals("0104", frame.copyOfRange(8, 10).hex())
    }

    @Test
    fun `test_parse_captured_status`() {
        val p = CbffProtocol()
        assertTrue(p.parse(CAPTURED))
        val s = p.state
        assertEquals(19.0, s.cabinTemp)
        assertEquals(330, s.altitude)
        assertEquals("ft", s.altitudeUnit)
        assertEquals(12.7, s.voltage!!, 1e-6)
        assertEquals(false, s.powerOn)
        assertEquals("C", s.tempUnit)
        assertEquals(10, s.settings["backlight"])
        assertEquals(2, s.settings["startup_temp_diff"])
        assertEquals(2, s.settings["shutdown_temp_diff"])
        assertFalse("tank_volume" in s.settings)  // reported as 255 = unsupported
        assertNull(s.remainingMin)
        assertTrue(s.errorCode == 0 && s.errorText == "")
    }

    @Test
    fun `test_parse_encrypted_status_switches_to_encrypted_tx`() {
        val p = CbffProtocol(mac = MAC)
        p.encrypt = false
        assertTrue(p.parse(crypt(CAPTURED, MAC)))
        assertTrue(p.encrypt)
        assertEquals(19.0, p.state.cabinTemp)
    }

    @Test
    fun `test_settings_write_keeps_unsupported_fields`() {
        val p = CbffProtocol()
        p.parse(CAPTURED)
        val frame = p.cmdSetting("language", 2)[0]
        assertEquals("0301", frame.copyOfRange(6, 8).hex())
        val payload = frame.copyOfRange(8, 21)
        assertEquals(13, payload.size)
        assertEquals(2, payload[5].toInt() and 0xFF)      // language changed
        assertEquals(255, payload[6].toInt() and 0xFF)    // tank untouched (unsupported)
        assertEquals(10, payload[8].toInt() and 0xFF)     // backlight preserved
        assertEquals("0000", payload.copyOfRange(2, 4).hex())   // no clock: the 0x8000 flag would turn this into a clock write
        assertEquals(frame.last().toInt() and 0xFF, frame.dropLast(1).sumOf { it.toInt() and 0xFF } and 0xFF)
    }

    private fun payload(p: CbffProtocol, key: String, value: Int) =
        p.cmdSetting(key, value)[0].copyOfRange(8, 21).map { it.toInt() and 0xFF }

    @Test
    fun `clock sync sends the date in place of four settings`() {
        val p = CbffProtocol(clock = WallClock { LocalDateTime.of(2026, 10, 14, 9, 30) })   // a Wednesday
        p.parse(CAPTURED)
        val before = payload(p, "language", 2)
        val sync = payload(p, "sync_clock", 0)
        assertEquals(0x8000 + 9 * 60 + 30, sync[2] or (sync[3] shl 8))
        assertEquals(listOf(2026 and 0xFF, 10, 14, 3), sync.subList(4, 8))    // year (low byte), month, day, weekday from Sunday 0
        assertEquals(before.drop(8), sync.drop(8))                            // the other settings are echoed
        assertEquals(before, payload(p, "language", 2))                       // and nothing of the date is kept
        val sunday = CbffProtocol(clock = WallClock { LocalDateTime.of(2026, 10, 18, 0, 0) }).also { it.parse(CAPTURED) }
        assertEquals(0, payload(sunday, "sync_clock", 0)[7])
    }

    @Test
    fun `unit markers are dropped when written back`() {
        val status = CAPTURED.copyOf()
        status[17] = 0xF1.toByte(); status[20] = 0xF0.toByte()                // °F and metres, each with the marker
        status[status.size - 1] = status.dropLast(1).sumOf { it.toInt() and 0xFF }.toByte()
        val p = CbffProtocol()
        assertTrue(p.parse(status))
        assertEquals(listOf(0, 1), payload(p, "language", 2).take(2))
        assertEquals(listOf(0, 0), payload(p, "temp_unit", 0).take(2))
        assertEquals(listOf(1, 1), payload(p, "altitude_unit", 1).take(2))
    }

    @Test
    fun `test_clock_sync_refused_before_any_status`() {
        // the settings write is read-modify-write; without a status it would zero pump type etc.
        assertThrows(IllegalArgumentException::class.java) { CbffProtocol().cmdSetting("sync_clock", 0) }
    }

    @Test
    fun `test_unsupported_setting_raises`() {
        val p = CbffProtocol()
        p.parse(CAPTURED)
        assertThrows(IllegalArgumentException::class.java) { p.cmdSetting("tank_volume", 3) }
    }

    @Test
    fun `test_capabilities_hide_unsupported_settings`() {
        val p = CbffProtocol()
        p.parse(CAPTURED)
        val keys = p.capabilities().settings.map { it.key }.toSet()
        assertTrue("backlight" in keys && "language" in keys)
        assertFalse("tank_volume" in keys)
    }

    @Test
    fun `test_locked_beacon_queues_handshake`() {
        val p = CbffProtocol(pin = 1234)
        assertFalse(p.parse(H("aa77") + ByteArray(8)))
        assertFrames(listOf(H("feaa00000b000600220ce7")), p.takePending())
        assertFrames(emptyList(), p.takePending())
    }

    @Test
    fun `test_locked_beacons_do_not_flood_handshakes`() {
        val p = CbffProtocol(pin = 1234, mono = FakeMono())
        val beacon = H("aa77") + ByteArray(8)
        val sent = mutableListOf<ByteArray>()
        repeat(5) { p.parse(beacon); sent += p.takePending() }
        assertEquals(1, sent.size)                        // rate limited, not one per beacon
        assertTrue("PIN" in (p.problem ?: ""))            // gives up and explains after repeated refusals
        p.parse(CAPTURED)
        assertNull(p.problem)                             // a real status clears it
    }

    @Test
    fun `test_rejected_pin_reply_sets_problem`() {
        val body = H("feaa00000b0086000000")
        val reply = body + byteArrayOf((body.sumOf { it.toInt() and 0xFF } and 0xFF).toByte())
        val p = CbffProtocol()
        p.parse(reply)
        assertEquals(false, p.authenticated)
        assertTrue("PIN" in p.problem!!)
    }

    @Test
    fun `test_fault_families`() {
        for ((family, raw, expected) in listOf(
            Triple(129, 2, "Out of fuel"),
            Triple(128, 8, "Out of fuel"),
            Triple(130, 14, "Flame-out"),
            Triple(130, 33, "Combustion sensor open"),
        )) {
            val f = CAPTURED.copyOf()
            f[15] = raw.toByte(); f[16] = family.toByte()
            val p = CbffProtocol()
            assertTrue(p.parse(fixChecksum(f)))
            assertEquals(expected, p.state.errorText, "family=$family raw=$raw")
        }
    }

    @Test
    fun `a low byte16 is no fault without a family`() {
        val f = CAPTURED.copyOf()
        f[15] = 0; f[16] = 7
        val p = CbffProtocol()
        p.parse(fixChecksum(f))
        assertEquals(0, p.state.errorCode)
        assertEquals("", p.state.errorText)
    }

    @Test
    fun `test_parse_garbage_returns_false`() {
        val p = CbffProtocol(mac = MAC)
        val badChecksum = CAPTURED.copyOf()
        badChecksum[badChecksum.size - 1] = (badChecksum.last().toInt() xor 0xFF).toByte()
        val rnd = ByteArray(47).also { Random().nextBytes(it) }
        for (junk in listOf(ByteArray(0), ByteArray(9), rnd, badChecksum)) {
            assertFalse(p.parse(junk))
        }
    }

    @Test
    fun `test_cooldown_and_shutdown_steps_are_not_heating`() {
        for ((step, phase) in listOf(4 to "cooldown", 5 to "shutting_down")) {
            val f = CAPTURED.copyOf()
            f[10] = 2; f[14] = step.toByte()              // run state still 'on', step says cooling
            val p = CbffProtocol()
            p.parse(fixChecksum(f))
            assertTrue(p.state.phase == phase && p.state.powerOn == false)
        }
    }

    @Test
    fun `frame_length_is_47_for_cb_ff_status_heads`() {
        assertEquals(47, CbffProtocol().frameLength(H("cbff")))
        assertEquals(47, CbffProtocol(mac = MAC).frameLength(H("cbff")))
        val enc = crypt(H("cbff0000"), MAC)
        assertEquals(47, CbffProtocol(mac = MAC).frameLength(enc))
        assertNull(CbffProtocol().frameLength(H("cb")))
    }

    @Test
    fun `test_setpoint_frames_after_a_stop_never_say_power_on`() {
        val f = CAPTURED.copyOf()
        f[10] = 2; f[11] = 1; f[12] = 5                   // running, level 5
        val p = CbffProtocol()
        p.parse(fixChecksum(f))
        fun st(fr: ByteArray) = fr.copyOfRange(6, 8).hex()
        assertEquals("0100", st(p.cmdPower(false)[0]))
        assertEquals("0100", st(p.cmdLevel(4)[0]))        // state still says 'on' until the next status
        assertEquals("0101", st(p.cmdPower(true)[0]))
        assertEquals("0101", st(p.cmdLevel(4)[0]))
    }

    @Test
    fun `test_temp_offset_minus_one_does_not_lock_out_setting`() {
        val f = CAPTURED.copyOf()
        f[34] = 0xFF.toByte()   // -1 °C offset
        val p = CbffProtocol()
        assertTrue(p.parse(fixChecksum(f)))
        assertEquals(-1, p.state.settings["temp_offset"])
        assertTrue(p.capabilities().settings.any { it.key == "temp_offset" })
        val frame = p.cmdSetting("temp_offset", 0)[0]
        assertEquals(0, frame[8 + 4].toInt() and 0xFF)
    }

    @Test
    fun `test_non_12_hex_mac_identifier_does_not_enable_corrupt_xor_key`() {
        val p = CbffProtocol(mac = "device-uuid-1234-5678")
        assertNull(p.mac)
        assertFalse(p.encrypt)
    }

    private fun with(vararg at: Pair<Int, Int>): CbffProtocol {
        val f = CAPTURED.copyOf()
        for ((i, v) in at) f[i] = v.toByte()
        return CbffProtocol().also { assertTrue(it.parse(fixChecksum(f))) }
    }

    @Test
    fun `a dangerous CO reading is never hidden`() {
        for (raw in listOf(500, 6553, 20000, 65529)) {
            assertEquals(raw / 10.0, with(27 to (raw and 0xFF), 28 to (raw shr 8)).state.coPpm!!, 0.01)
        }
        assertNull(with(27 to 0xFF, 28 to 0xFF).state.coPpm)
    }

    @Test
    fun `a Fahrenheit heater reports every temperature in Fahrenheit`() {
        val s = with(17 to 1, 18 to 68, 19 to 0, 25 to (2120 and 0xFF), 26 to (2120 shr 8)).state
        assertEquals(20.0, s.cabinTemp); assertEquals(100.0, s.caseTemp)
    }

    private fun twoSlots(vararg modes: Pair<Int, Int>, allowVentilation: Boolean = false) =
        CbffProtocol(allowVentilation = allowVentilation).also { p ->
            assertTrue(p.parse(CAPTURED))
            val slots = modes.flatMap { (m, v) -> listOf(1, 1, 6, 30, 30, 0, m, v) }
            p.parse(buildFeaa(0x82, 0x00, ByteArray(1 + slots.size) { (if (it == 0) 2 else slots[it - 1]).toByte() }))
        }

    @Test
    fun `trying fan only by hand gives no right to a fan timer`() {
        val tried = twoSlots(1 to 5, 2 to 20, allowVentilation = true)
        assertTrue("ventilation" in tried.capabilities().modes)
        val listed = "ventilation" in twoSlots(1 to 5, 2 to 20).capabilities().modes
        assertEquals(listed, "ventilation" in tried.capabilities().timers!!.modes)
    }

    @Test
    fun `a timer mode only seen in one slot stays there and an unknown one is kept`() {
        for ((code, name) in listOf(6 to "smart", 9 to "other")) {
            val p = twoSlots(code to 21, 1 to 5)
            assertEquals(listOf(name), p.capabilities().timers!!.kept)
            val items = p.state.timers!!
            assertEquals(2, p.cmdTimers(items).size)              // the clock and the read-back: nothing changed
            val off = p.cmdTimers(listOf(items[0].copy(enabled = false), items[1]))
            assertEquals(buildFeaa(0x02, 0x02, byteArrayOf(2, 0, 0, 1, 6, 30, 30, 0, code.toByte(), 21)).hex(), off[1].hex())
            assertThrows(IllegalArgumentException::class.java) { p.cmdTimers(listOf(items[0], items[1].copy(mode = name, value = 21))) }
        }
    }
}
