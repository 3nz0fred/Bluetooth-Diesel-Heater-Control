package com.dieselheater.core.protocols

import com.dieselheater.core.model.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.Random

private fun H(s: String) = s.unhex()
private const val MAC = "DC32623528D3"
private val CBFF_STATUS = H("feaa00002f00800001000100000000000000130001e40c7f00000000006e010000000000" +
    "ffff0a020201000094816d")
private val NEO_STATUS = byteArrayOf(0x5A, 0x25) + ByteArray(37)

class DetectTest {
    @Test
    fun `test_classify_each_sample`() {
        assertEquals("AA", Detect.classify(H("aa5500010303e8030108007e00c800190000"), null))
        assertEquals("AA", Detect.classify(H("aa6600010003e8030108007e00c8001900030000"), null))
        val enc = ByteArray(48)
        enc[0] = 0xAA.toByte(); enc[1] = 0x55
        assertEquals("AA", Detect.classify(xorPassword(enc), null))
        assertEquals("CBFF", Detect.classify(CBFF_STATUS, null))
        assertEquals("CBFF", Detect.classify(crypt(CBFF_STATUS, MAC), MAC))
        var hs = H("feaa00000b0086000100")
        hs += byteArrayOf((hs.sumOf { it.toInt() and 0xFF } and 0xFF).toByte())
        assertEquals("CBFF", Detect.classify(hs, null))
        assertEquals("CBFF-locked", Detect.classify(H("aa77") + ByteArray(8), null))
        assertEquals("NEO", Detect.classify(NEO_STATUS, null))
        assertEquals("ABBA", Detect.classify(H("abba11cc01000700010c002e02bc000104d2000000"), null))
        assertNull(Detect.classify(ByteArray(0), null))
        assertNull(Detect.classify(H("0102030405"), null))
    }

    @Test
    fun `test_gatt_layouts`() {
        val ffe1 = mapOf(uuid16(0xFFE1) to setOf("read", "write", "notify"))
        assertEquals(listOf("AA", "CBFF", "ABBA"), Detect.familiesForGatt(ffe1).map { it.family })

        val neo = mapOf(uuid16(0xFFF1) to setOf("write", "write-without-response"), uuid16(0xFFF2) to setOf("notify"))
        assertEquals(listOf(Candidate("NEO", uuid16(0xFFF1), uuid16(0xFFF2))), Detect.familiesForGatt(neo))

        val abba = mapOf(uuid16(0xFFF1) to setOf("notify"), uuid16(0xFFF2) to setOf("write"))
        assertEquals(listOf(Candidate("ABBA", uuid16(0xFFF2), uuid16(0xFFF1))), Detect.familiesForGatt(abba))

        assertEquals(emptyList<Candidate>(), Detect.familiesForGatt(mapOf(uuid16(0x2A00) to setOf("read"))))
    }

    @Test
    fun `test_make_uses_config`() {
        assertEquals(4321, (Detect.make("AA", 4321, 5L, false, null) as AaProtocol).pin)
        assertEquals(MAC, (Detect.make("CBFF", 4321, 5L, false, "dc:32:62:35:28:d3") as CbffProtocol).mac)
        assertEquals(5L, (Detect.make("NEO", 4321, 5L, false, null) as NeoProtocol).password)
        val p = Detect.make("CBFF", 4321, 5L, false, null, uuids = uuid16(0xFFF1) to uuid16(0xFFF1))
        assertEquals(uuid16(0xFFF1), p.writeUuid)
    }

    @Test
    fun `test_probe_frames_cover_plain_and_encrypted_cbff`() {
        val frames = Detect.probeFrames("CBFF", 1234, 100000000L, false, MAC).map { it.hex() }
        assertTrue("ca884041485d4151c2" in frames)   // encrypted status
        assertTrue("feaa000009000000b1" in frames)   // plain status
        assertEquals(listOf("aa550c220100002f"),
            Detect.probeFrames("AA", 1234, 100000000L, false, null).map { it.hex() })
        val neo = Detect.probeFrames("NEO", 1234, 100000000L, false, null, now = { 1795132800L })
        assertTrue(neo.size == 3 && neo.all { (it[0].toInt() and 0xFF) == 0x29 })  // handshake only
    }

    @Test
    fun `test_classify_random_noise_is_none`() {
        val rnd = Random()
        repeat(50) {
            val junk = ByteArray(7).also { rnd.nextBytes(it) }
            val head = junk.copyOf(2).hex()
            if (head in listOf("abba", "aa55", "aa66", "feaa")) return@repeat
            assertTrue(Detect.classify(junk, null) in listOf(null, "NEO"))
        }
    }

    @Test
    fun `detect_frame_length_matches_each_family`() {
        assertEquals(48, Detect.frameLength(xorPassword(ByteArray(48).also { it[0] = 0xAA.toByte(); it[1] = 0x55 }), null))
        assertEquals(47, Detect.frameLength(H("cbff") + ByteArray(18), null))
        assertEquals(47, Detect.frameLength(crypt(H("cbff") + ByteArray(18), MAC), MAC))
        assertEquals(10, Detect.frameLength(H("aa77") + ByteArray(8), null))
        assertEquals(39, Detect.frameLength(NEO_STATUS.copyOf(20), null))
        assertEquals(21, Detect.frameLength(H("abba11cc01000700010c002e02bc000104d2000000").copyOf(20), null))
        assertNull(Detect.frameLength(H("0102030405060708"), null))
    }

    @Test
    fun `hcalory shares the abba layout and is probed after it`() {
        val abba = mapOf(uuid16(0xFFF1) to setOf("notify"), uuid16(0xFFF2) to setOf("write"))
        assertEquals(listOf("ABBA", "HCALORY", "FDIK", "NEO", "HCALORY12"), Detect.candidates(abba).map { it.family })
        assertEquals(Candidate("HCALORY", uuid16(0xFFF2), uuid16(0xFFF1)), Detect.candidates(abba)[1])
        assertEquals(listOf("ABBA"), Detect.familiesForGatt(abba).map { it.family })   // the legacy list is unchanged
        val neo = mapOf(uuid16(0xFFF1) to setOf("write"), uuid16(0xFFF2) to setOf("notify"))
        assertEquals(listOf("NEO"), Detect.candidates(neo).map { it.family })
    }

    @Test
    fun `hcalory status is classified and framed`() {
        val st = hcaloryStatus()
        assertEquals("HCALORY", Detect.classify(st, null))
        assertEquals(39, Detect.frameLength(st.copyOf(12), null))
        assertTrue(Detect.make("HCALORY", 1234, 5L, false, null) is HcaloryProtocol)
        assertNull(Detect.make("HCALORY", 1234, 5L, false, null).controlsLocked)
        // the probe is the read-only status query only
        assertEquals(listOf(buildHcalory(0).hex()),
            Detect.probeFrames("HCALORY", 1234, 5L, false, null).map { it.hex() })
    }

    @Test
    fun `recognised-only families`() {
        val bd39 = mapOf("0000bdf7-0000-1000-8000-00805f9b34fb" to setOf("write"),
            "0000bdf8-0000-1000-8000-00805f9b34fb" to setOf("notify"))
        assertNull(Detect.recognisedOnly(bd39, setOf(uuid16(0xBD39))))
        assertEquals(listOf(Candidate("HCALORY2", uuid16(0xBDF7), uuid16(0xBDF8))), Detect.candidates(bd39))
        assertEquals("Hcalory MVP2 (BD39)", Detect.recognisedOnly(emptyMap(), setOf("0000bd39-0000-1000-8000-00805f9b34fb")))
        assertEquals("HeatGenie / Boygu", Detect.recognisedOnly(emptyMap(), setOf(uuid16(0x181A))))
        val cronus = mapOf("4229d528-33d0-4aa7-9af1-00b03fc128f9" to setOf("notify"),
            "2ed964d9-1371-45ee-a84b-1d134d5ce7b7" to setOf("write"))
        assertNull(Detect.recognisedOnly(cronus, emptySet()))
        assertEquals("CRONUS", Detect.candidates(cronus).single().family)
        assertEquals("Webasto Cronus", Detect.recognisedOnly(cronus.filterValues { "notify" in it }, emptySet()))
        assertNull(Detect.recognisedOnly(mapOf(uuid16(0xFFE1) to setOf("write", "notify")), emptySet()))
        assertNull(Detect.recognisedOnly(emptyMap(), emptySet()))
        // a heater we do support is never reported as unsupported
        assertNull(Detect.recognisedOnly(mapOf(uuid16(0xFFE1) to setOf("write", "notify")), setOf(uuid16(0x181A))))
        assertEquals("This heater (Webasto Cronus) is recognised but not supported yet. " +
            "Please send a diagnostics log so support can be added.", Detect.unsupportedMessage("Webasto Cronus"))
    }
}
