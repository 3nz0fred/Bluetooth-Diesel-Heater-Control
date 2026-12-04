package com.dieselheater.core.protocols

import com.dieselheater.core.loadVectors
import com.dieselheater.core.model.*
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

private class ClockMono(var t: Double = 1000.0) : Mono { override fun now(): Double = t }

private class Sample(val file: String, val name: String, val frame: ByteArray, val mac: String?)

private fun samples(): List<Sample> {
    val out = mutableListOf<Sample>()
    for (file in listOf("codec_AA", "codec_CBFF", "codec_NEO", "codec_ABBA")) {
        for (c in loadVectors(file).getValue("cases").jsonArray) {
            val case = c.jsonObject
            val mac = case["ctor"]?.jsonObject?.get("mac")?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
            for (s in case.getValue("steps").jsonArray) {
                val st = s.jsonObject
                if (st["op"]?.jsonPrimitive?.content != "parse") continue
                if (st["ok"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.booleanOrNull != true) continue
                val hex = (st["frame"] ?: st.getValue("args").jsonArray[0]).jsonPrimitive.content
                out += Sample(file, case.getValue("name").jsonPrimitive.content, hex.unhex(), mac)
            }
        }
    }
    return out
}

private fun chunks(b: ByteArray, n: Int = 20): List<ByteArray> =
    if (b.isEmpty()) emptyList() else (b.indices step n).map { b.copyOfRange(it, minOf(it + n, b.size)) }

private fun hexes(l: List<ByteArray>) = l.map { it.hex() }

private fun reassembler(mac: String?, mono: Mono = ClockMono()) =
    Reassembler({ Detect.frameLength(it, mac) }, mono)

class ReassemblerTest {
    @Test
    fun `splits_and_concatenations_parse_like_whole_frames`() {
        val all = samples()
        assertTrue(all.size > 100)
        // distinct (frame, mac) pairs keep the offset sweep affordable
        val uniq = all.distinctBy { it.frame.hex() + "|" + it.mac }
        var known = 0
        for ((idx, s) in uniq.withIndex()) {
            val len = Detect.frameLength(s.frame.copyOf(minOf(20, s.frame.size)), s.mac)
            if (len == null) {
                assertTrue(s.frame.size <= 20, "${s.name}: unknown-length frame longer than 20 bytes")
                assertEquals(listOf(s.frame.hex()), hexes(reassembler(s.mac).push(s.frame)), s.name)
                continue
            }
            known++
            assertEquals(len, s.frame.size, "${s.name}: frameLength vs frame size")
            // 20-byte chunks
            val r = reassembler(s.mac)
            assertEquals(listOf(s.frame.hex()), hexes(chunks(s.frame).flatMap { r.push(it) }), "${s.name}: chunked")
            // concatenated with the next frame, re-chunked at every offset
            val next = uniq[(idx + 1) % uniq.size]
            val nextLen = Detect.frameLength(next.frame.copyOf(minOf(20, next.frame.size)), next.mac)
            if (nextLen == null || next.mac != s.mac) continue
            val stream = s.frame + next.frame
            for (k in minOf(6, len)..len) {
                val r2 = reassembler(s.mac)
                val pieces = chunks(stream.copyOfRange(0, k)) + chunks(stream.copyOfRange(k, stream.size))
                val got = pieces.flatMap { r2.push(it) }
                assertEquals(listOf(s.frame.hex(), next.frame.hex()), hexes(got), "${s.name}: offset $k")
            }
        }
        assertTrue(known > 10, "known=$known of ${uniq.size}")
    }

    @Test
    fun `stale_partial_frame_is_dropped`() {
        val frame = "abba11cc01000700010c002e02bc000104d2000000".unhex()
        val full = ("feaa00002f00800001000100000000000000130001e40c7f00000000006e010000000000" +
            "ffff0a020201000094816d").unhex()
        val mono = ClockMono()
        val r = reassembler(null, mono)
        assertTrue(r.push(full.copyOf(20)).isEmpty())
        mono.t += 0.31
        assertEquals(listOf(frame.hex()), hexes(r.push(frame)))
    }

    @Test
    fun `unknown_header_passes_through`() {
        val r = reassembler(null)
        val junk = "0102030405060708090a".unhex()
        assertEquals(listOf(junk.hex()), hexes(r.push(junk)))
    }

    @Test
    fun `garbage_head_with_huge_length_does_not_swallow_following_frames`() {
        val mono = ClockMono()
        val r = reassembler(null, mono)
        val garbage = "feaa0000ffff0102030405060708".unhex()
        val real = listOf(
            "abba11cc01000700010c002e02bc000104d2000000".unhex(),
            ("feaa00002f00800001000100000000000000130001e40c7f00000000006e010000000000" +
                "ffff0a020201000094816d").unhex(),
            "abba11cc06ff2a00010c002d012c00010000000000".unhex(),
        )
        val got = mutableListOf<ByteArray>()
        got += r.push(garbage)
        for (f in real) for (c in chunks(f)) { mono.t += 0.05; got += r.push(c) }
        assertEquals(listOf(garbage.hex()) + real.map { it.hex() }, hexes(got))
    }

    @Test
    fun `staleness_counts_from_the_first_buffered_chunk`() {
        val full = ("feaa00002f00800001000100000000000000130001e40c7f00000000006e010000000000" +
            "ffff0a020201000094816d").unhex()
        val mono = ClockMono()
        val r = reassembler(null, mono)
        assertTrue(r.push(full.copyOfRange(0, 20)).isEmpty())
        mono.t += 0.2
        assertTrue(r.push(full.copyOfRange(20, 40)).isEmpty())
        mono.t += 0.2   // 0.4 s since the partial started: it must be dropped, not completed
        val out = r.push(full.copyOfRange(40, 47))
        assertFalse(out.any { it.hex() == full.hex() })
    }

    @Test
    fun `cbff_46_byte_frame_flushes_on_stale_and_short_headers_buffer`() {
        val mono = ClockMono()
        val r = Reassembler(
            lengthOf = { Detect.frameLength(it, null) },
            mono = mono,
            minHead = 12,
            isPartialHead = { Detect.isPartialHead(it, null) },
            isCompleteOnStale = { it.size == 46 && (it[0].toInt() and 0xFF) == 0xCB && (it[1].toInt() and 0xFF) == 0xFF },
        )
        // 46-byte CB FF frame split 20 + 20 + 6, then next poll arrives 1.0s later
        val cbff46 = ByteArray(46).apply { this[0] = 0xCB.toByte(); this[1] = 0xFF.toByte() }
        assertTrue(r.push(cbff46.copyOfRange(0, 20)).isEmpty())
        assertTrue(r.push(cbff46.copyOfRange(20, 40)).isEmpty())
        assertTrue(r.push(cbff46.copyOfRange(40, 46)).isEmpty())
        mono.t += 1.0
        val next = ByteArray(46).apply { this[0] = 0xCB.toByte(); this[1] = 0xFF.toByte(); this[2] = 1 }
        assertEquals(listOf(cbff46.hex()), hexes(r.push(next.copyOfRange(0, 20))))

        // Fresh 4-byte FEAA header and 7-byte Hcalory header buffer instead of flushing prematurely
        val r2 = Reassembler(
            lengthOf = { Detect.frameLength(it, null) },
            mono = mono,
            minHead = 12,
            isPartialHead = { Detect.isPartialHead(it, null) },
        )
        val feaa = ("feaa00002f00800001000100000000000000130001e40c7f00000000006e010000000000" +
            "ffff0a020201000094816d").unhex()
        assertTrue(r2.push(feaa.copyOfRange(0, 4)).isEmpty())
        assertEquals(listOf(feaa.hex()), hexes(r2.push(feaa.copyOfRange(4, feaa.size))))

        val hcal = ByteArray(33).apply {
            byteArrayOf(0, 2, 0, 1, 0, 1, 0, 0x0E, 0x04, 0, 0, 20).copyInto(this)
        }
        assertTrue(r2.push(hcal.copyOfRange(0, 7)).isEmpty())
        assertTrue(r2.push(hcal.copyOfRange(7, 11)).isEmpty())
        assertEquals(listOf(hcal.hex()), hexes(r2.push(hcal.copyOfRange(11, hcal.size))))
    }
}