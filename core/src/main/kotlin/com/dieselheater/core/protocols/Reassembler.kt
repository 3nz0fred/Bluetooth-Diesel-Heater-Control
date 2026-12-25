package com.dieselheater.core.protocols

import com.dieselheater.core.model.Mono

/**
 * Stitches BLE notifications back into whole heater frames. Android may keep the 23-byte MTU, so a
 * 47/48-byte frame can arrive split across 20-byte notifications. [lengthOf] gives a frame's full
 * length from its head (null when unknown).
 */
class Reassembler(
    private val lengthOf: (ByteArray) -> Int?,
    private val mono: Mono,
    private val staleAfterS: Double = 0.3,
    private val minHead: Int = MIN_HEAD,
    private val startsFrame: (ByteArray) -> Boolean = { false },
    private val isPartialHead: (ByteArray) -> Boolean = { false },
    private val isCompleteOnStale: (ByteArray) -> Boolean = { false },
) {
    private var buf = ByteArray(0)
    private var startedAt = 0.0

    /** Feeds one notification; returns the whole frames it completes, in order. */
    fun push(chunk: ByteArray): List<ByteArray> {
        val now = mono.now()
        val out = mutableListOf<ByteArray>()
        if (buf.isNotEmpty() && now - startedAt > staleAfterS) {
            if (isCompleteOnStale(buf)) out += buf
            buf = ByteArray(0)
        }
        if (buf.isNotEmpty() && startsFrame(chunk)) buf = ByteArray(0)   // the rest of the old frame was lost
        val fresh = buf.isEmpty()
        if (fresh) startedAt = now
        buf += chunk
        var first = true
        while (buf.isNotEmpty()) {
            val n = lengthOf(buf)?.takeIf { it in 1..MAX_FRAME }
            if (n == null) {
                // A fresh chunk with an unknown head is passed through whole, unless it is a
                // recognised partial header (e.g. 4-byte FEAA or 7-byte Hcalory) awaiting its length.
                if (isPartialHead(buf) || (!(first && fresh) && buf.size < minHead)) break
                out += buf
                buf = ByteArray(0)
                break
            }
            if (buf.size < n) break
            out += buf.copyOfRange(0, n)
            buf = buf.copyOfRange(n, buf.size)
            startedAt = now
            first = false
        }
        return out
    }

    private companion object {
        /** Bytes needed before every family can tell its frame length from the head. */
        const val MIN_HEAD = 6

        /** A V2.1 heater's list of 15 timers is 130 bytes; a much larger declared length is a garbage head. */
        const val MAX_FRAME = 160
    }
}
