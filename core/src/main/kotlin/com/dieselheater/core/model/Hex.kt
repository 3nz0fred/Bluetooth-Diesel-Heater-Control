package com.dieselheater.core.model

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.round

private val HEX = "0123456789abcdef"

/** Lowercase hex, like Python bytes.hex(). */
fun ByteArray.hex(): String {
    val sb = StringBuilder(size * 2)
    for (b in this) {
        val v = b.toInt() and 0xFF
        sb.append(HEX[v shr 4]).append(HEX[v and 15])
    }
    return sb.toString()
}

/** Like Python bytes.fromhex (whitespace between bytes tolerated). */
fun String.unhex(): ByteArray {
    val s = filterNot { it.isWhitespace() }
    require(s.length % 2 == 0) { "odd-length hex string" }
    return ByteArray(s.length / 2) { i ->
        val hi = s[2 * i].digitToIntOrNull(16) ?: -1
        val lo = s[2 * i + 1].digitToIntOrNull(16) ?: -1
        require(hi >= 0 && lo >= 0) { "non-hexadecimal number found in hex string" }
        ((hi shl 4) or lo).toByte()
    }
}

fun uuid16(x: Int): String = "0000" + x.toString(16).padStart(4, '0') + "-0000-1000-8000-00805f9b34fb"

/** Python round(x) (banker's rounding) as an Int. */
fun pyRound(x: Double): Int = round(x).toInt()

/** Python round(x, 1): exact decimal value of the double, rounded half-even. */
fun pyRound1(x: Double): Double {
    if (x.isNaN() || x.isInfinite()) return x
    return BigDecimal(x).setScale(1, RoundingMode.HALF_EVEN).toDouble()
}

fun cToF(c: Double): Int = pyRound(c * 9 / 5 + 32)

fun fToC(f: Double): Double = pyRound1((f - 32) * 5 / 9)

/** Python max(lo, min(hi, v)) for ints. */
fun clamp(v: Int, lo: Int, hi: Int): Int = maxOf(lo, minOf(hi, v))

/** Python max(lo, min(hi, v)) for floats (same NaN behaviour). */
fun clamp(v: Double, lo: Int, hi: Int): Double {
    val m = if (v < hi) v else hi.toDouble()
    return if (m > lo) m else lo.toDouble()
}
