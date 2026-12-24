package com.dieselheater.core.protocols

import com.dieselheater.core.model.*

/*
 * Hcalory "MVP1" (legacy, W1 and similar). FFF0 service, WRITE = FFF2, NOTIFY = FFF1.
 * Frame: 00 02 00 01 00 01 00 | dpID (0E 04) | 00 00 | LEN | payload | CHK.
 */

private const val OP_QUERY = 0x00
private const val OP_STOP = 0x01
private const val OP_START = 0x02
private const val OP_UP = 0x03
private const val OP_DOWN = 0x04
private const val OP_MODE_TEMP = 0x06
private const val OP_MODE_LEVEL = 0x07
private val HCALORY_PREFIX = byteArrayOf(0, 2, 0, 1, 0, 1, 0)
private const val STATUS_MIN = 32               // the last field read is bytes 30-31

private fun ByteArray.u(i: Int): Int = this[i].toInt() and 0xFF

private fun ByteArray.hasHcaloryPrefix(): Boolean =
    size >= HCALORY_PREFIX.size && HCALORY_PREFIX.indices.all { this[it] == HCALORY_PREFIX[it] }

/** One 22-byte dpID 0E04 command; the checksum covers bytes 8 through the end of the payload. */
fun buildHcalory(arg: Int): ByteArray {
    val f = ByteArray(22)
    HCALORY_PREFIX.copyInto(f)
    f[7] = 0x0E; f[8] = 0x04
    f[11] = 0x09
    f[20] = arg.toByte()
    var sum = 0
    for (i in 8..20) sum += f.u(i)
    f[21] = (sum and 0xFF).toByte()
    return f
}

class HcaloryProtocol : Protocol() {
    override val serviceUuid: String = uuid16(0xFFF0)

    init {
        family = "HCALORY"
        writeUuid = uuid16(0xFFF2)
        notifyUuid = uuid16(0xFFF1)
    }

    override fun statusRequest(): ByteArray = buildHcalory(OP_QUERY)

    override val minHeadLength: Int = 12

    override fun isPartialHead(head: ByteArray): Boolean {
        if (head.isEmpty() || head.size >= minHeadLength) return false
        val prefixLen = minOf(head.size, HCALORY_PREFIX.size)
        return (0 until prefixLen).all { head[it] == HCALORY_PREFIX[it] }
    }

    /** 12-byte header (length in byte 11), payload, checksum. Null until the header is in, or if it isn't ours. */
    override fun frameLength(head: ByteArray): Int? {
        if (head.size < 12 || !head.hasHcaloryPrefix()) return null
        return 12 + head.u(11) + 1
    }

    // -- control -----------------------------------------------------------------
    override fun cmdPower(on: Boolean): List<ByteArray> {
        if (!on) return listOf(buildHcalory(OP_STOP))            // a stop never waits for state
        val s = state
        val cur = s.powerOn ?: throw IllegalArgumentException("The heater's power state is unknown.")
        return if (cur) emptyList() else listOf(buildHcalory(OP_START))
    }

    override fun cmdMode(mode: String): List<ByteArray> {
        val op = when (mode) {
            "level" -> OP_MODE_LEVEL
            "temperature" -> OP_MODE_TEMP
            else -> throw IllegalArgumentException("Unsupported mode $mode")
        }
        return if (state.mode == mode) emptyList() else listOf(buildHcalory(op))
    }

    private fun steps(current: Int, target: Int): List<ByteArray> {
        val op = if (target > current) OP_UP else OP_DOWN
        val count = maxOf(0, minOf(kotlin.math.abs(target - current), 50))
        return List(count) { buildHcalory(op) }
    }

    override fun cmdLevel(n: Int): List<ByteArray> {
        val (lo, hi) = levelRange()
        val current = state.setLevel?.takeIf { state.mode == "level" }
            ?: throw IllegalArgumentException("Switch to level mode and wait for the heater to report its level first.")
        return steps(current, clamp(n, lo, hi))
    }

    override fun cmdTemp(c: Double): List<ByteArray> {
        val (lo, hi) = tempRange()
        val current = state.setTemp?.takeIf { state.mode == "temperature" }
            ?: throw IllegalArgumentException("Switch to temperature mode and wait for the heater to report its target first.")
        val native: (Double) -> Int = { if (state.tempUnit == "F") cToF(it) else pyRound(it) }
        return steps(native(current), native(clamp(c, lo, hi)))
    }

    override fun cmdSetting(key: String, value: Int): List<ByteArray> = super.cmdSetting(key, value)

    override fun capabilities(): Capabilities = Capabilities(
        modes = listOf("level", "temperature"), levelRange = 1 to 6, absoluteLevel = false, settings = emptyList())

    // -- parsing -----------------------------------------------------------------
    override fun parse(frame: ByteArray): Boolean {
        if (frame.size < STATUS_MIN || !frame.hasHcaloryPrefix()) return false
        decode(frame)
        return true
    }

    /** A sign byte (1 = below zero), then the size in tenths of a degree. */
    private fun signed(f: ByteArray, at: Int): Double {
        val v = i16(f, at + 1) / 10.0
        return if (f.u(at) == 1) -kotlin.math.abs(v) else v
    }

    private fun i16(f: ByteArray, at: Int): Int = ((f.u(at) shl 8) or f.u(at + 1)).toShort().toInt()

    private fun decode(f: ByteArray) {
        val s = state
        val raw = f.u(20)
        val hi = raw shr 4
        val lo = raw and 0x0F
        s.phaseRaw = raw
        val unitF = f.size > 38 && f.u(37) == 1                // every temperature in the message is in this unit
        s.tempUnit = if (unitF) "F" else "C"
        when (hi) {
            0x8 -> {
                s.phase = when (lo) { 1 -> "self_test"; 3 -> "ignition"; 5 -> "running"; else -> "unknown" }
                s.powerOn = true
            }
            0xC -> { s.phase = "ventilation"; s.powerOn = true }
            0x4 -> { s.phase = "shutting_down"; s.powerOn = false }
            0x0 -> { s.phase = if (lo == 7) "standby" else "off"; s.powerOn = false }
            0xF -> { s.phase = "fault"; s.powerOn = false }
            else -> s.phase = "unknown"
        }
        if (hi == 0xF) {
            s.errorCode = f.u(22)
            s.errorText = FaultText.of("HCALORY", f.u(22))     // no published table: shows the raw code
        } else {
            s.errorCode = 0
            s.errorText = ""
            when (f.u(21)) {
                1 -> { s.mode = "temperature"; s.setTemp = if (unitF) fToC(f.u(22).toDouble()) else f.u(22).toDouble() }
                2 -> { s.mode = "level"; s.setLevel = f.u(22) }
                3 -> s.mode = "ventilation"
            }
        }
        s.voltage = (((f.u(24) shl 8) or f.u(25)) / 10.0)
        s.caseTemp = signed(f, 26).let { if (unitF) fToC(it) else it }
        s.cabinTemp = signed(f, 29).let { if (unitF) fToC(it) else it }
    }
}
