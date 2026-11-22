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
) {
    private var buf = ByteArray(0)
    private var startedAt = 0.0

    /** Feeds one notification; returns the whole frames it completes, in order. */
    fun push(chunk: ByteArray): List<ByteArray> {
        val now = mono.now()
        if (buf.isNotEmpty() && now - startedAt > staleAfterS) buf = ByteArray(0)
        val fresh = buf.isEmpty()
        if (fresh) startedAt = now
        buf += chunk
        val out = mutableListOf<ByteArray>()
        var first = true
        while (buf.isNotEmpty()) {
            val n = lengthOf(buf)?.takeIf { it in 1..MAX_FRAME }
            if (n == null) {
                // A fresh chunk with an unknown head is passed through whole, so detection still sees it.
                // A too-short remainder (or fragment) might just be the start of a known frame: wait.
                if (!(first && fresh) && buf.size < MIN_HEAD) break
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

        /** Longest legitimate frame is 48 bytes; a larger declared length is a garbage head. */
        const val MAX_FRAME = 64
    }
}
