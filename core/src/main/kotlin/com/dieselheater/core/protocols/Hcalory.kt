package com.dieselheater.core.protocols

import com.dieselheater.core.model.*

/*
 * Hcalory "MVP1" (legacy, W1 and similar; FFF0 service) and "MVP2" (BD39 service).
 * Frame: 00 02 00 01 00 01 00 | dpID (0E 04) | 00 00 | LEN | payload | CHK.
 * Replies start 00 01 or 00 03 on the heaters captured so far; status replies have dpID 23 03.
 */

private const val OP_QUERY = 0x00
private const val OP_STOP = 0x01
private const val OP_START = 0x02
private const val OP_UP = 0x03
private const val OP_DOWN = 0x04
private const val OP_AUTO = 0x05          // toggles auto start / stop
private const val OP_MODE_TEMP = 0x06
private const val OP_MODE_LEVEL = 0x07
private const val OP_UNIT_C = 0x0A
private const val OP_UNIT_F = 0x0B
private val HCALORY_PREFIX = byteArrayOf(0, 2, 0, 1, 0, 1, 0)
private const val STATUS_MIN = 32               // the last field read is bytes 30-31

private fun ByteArray.u(i: Int): Int = this[i].toInt() and 0xFF

private fun ByteArray.startsLikeHcalory(): Boolean =
    (0 until minOf(size, HCALORY_PREFIX.size)).all { if (it == 1) this[it] in 1..3 else this[it] == HCALORY_PREFIX[it] }

fun ByteArray.hasHcaloryPrefix(): Boolean = size >= HCALORY_PREFIX.size && startsLikeHcalory()

private fun ByteArray.isSound(): Boolean =
    size >= 13 && hasHcaloryPrefix() && size == 13 + u(11) &&
        ((8 until size - 1).sumOf { u(it) } and 0xFF) == u(size - 1)

/** One 22-byte dpID 0E04 command. */
fun buildHcalory(arg: Int): ByteArray = buildHcaloryFrame(0x0E04, ByteArray(8) + byteArrayOf(arg.toByte()))

/** The checksum covers bytes 8 through the end of the payload. */
fun buildHcaloryFrame(dp: Int, payload: ByteArray): ByteArray {
    val f = HCALORY_PREFIX + byteArrayOf((dp shr 8).toByte(), dp.toByte(), 0, 0, payload.size.toByte()) + payload
    return f + byteArrayOf((8 until f.size).sumOf { f.u(it) }.toByte())
}

open class HcaloryProtocol : Protocol() {
    override val serviceUuid: String = uuid16(0xFFF0)
    override val stepped: Set<String> get() = setOf("level", "temperature")

    init {
        family = "HCALORY"
        writeUuid = uuid16(0xFFF2)
        notifyUuid = uuid16(0xFFF1)
    }

    override fun statusRequest(): ByteArray = buildHcalory(OP_QUERY)

    override val minHeadLength: Int = 12

    override fun isPartialHead(head: ByteArray): Boolean {
        if (head.isEmpty() || head.size >= minHeadLength) return false
        return head.startsLikeHcalory()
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

    override fun stepValue(kind: String): Int? = when {
        state.mode != kind -> null
        kind == "level" -> state.setLevel
        else -> state.setTemp?.let { if (state.tempUnit == "F") cToF(it) else pyRound(it) }
    }

    override fun cmdStep(kind: String, up: Boolean): ByteArray = buildHcalory(if (up) OP_UP else OP_DOWN)

    override fun cmdSetting(key: String, value: Int): List<ByteArray> = when (key) {
        "temp_unit" -> listOf(buildHcalory(if (value != 0) OP_UNIT_F else OP_UNIT_C))
        "auto_start_stop" -> {
            val current = state.settings[key]
                ?: throw IllegalArgumentException("The heater hasn't reported whether auto start / stop is on.")
            if (current == (if (value != 0) 1 else 0)) emptyList() else listOf(buildHcalory(OP_AUTO))
        }
        else -> super.cmdSetting(key, value)
    }

    protected fun settingSpecs(): List<SettingSpec> = listOf(
        SettingSpec("temp_unit", "Temperature unit", "choice", TEMP_UNITS),
        SettingSpec("auto_start_stop", "Auto start / stop", "bool",
            help = "Heater stops when the room is warm and restarts when it cools."),
    ).filter { it.key in state.settings }

    override fun capabilities(): Capabilities = Capabilities(
        modes = listOf("level", "temperature"), levelRange = 1 to 6, absoluteLevel = false, settings = settingSpecs())

    // -- parsing -----------------------------------------------------------------
    override fun parse(frame: ByteArray): Boolean {
        if (frame.size < STATUS_MIN || !frame.isSound() || frame.u(8) != 0x03) return false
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
        val st = linkedMapOf<String, Int>()
        if (f.u(23) in 1..2) st["auto_start_stop"] = if (f.u(23) == 1) 1 else 0
        if (f.size > 38) st["temp_unit"] = if (unitF) 1 else 0
        s.settings = st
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
            if (raw != 0 && hi != 0x4) when (f.u(21)) {    // off or stopping: the set value isn't reported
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

const val HCALORY_PIN_PROBLEM = "The heater refused the PIN. Check it in Settings (Hcalory's factory PIN is 0000), " +
    "then reconnect."

/** The BD39 models: the same status, but a PIN, a clock and direct level / target commands. */
class Hcalory2Protocol(pin: Int = 1234, private val clock: WallClock = SystemWallClock) : HcaloryProtocol() {
    override val serviceUuid: String = uuid16(0xBD39)
    override val stepped: Set<String> get() = emptySet()

    // 1234 is only this app's default: these heaters leave the factory with 0000
    private val pins = if (pin == 1234) mutableListOf(0, pin) else mutableListOf(pin)
    private var asked = false

    init {
        family = "HCALORY2"
        writeUuid = uuid16(0xBDF7)
        notifyUuid = uuid16(0xBDF8)
    }

    override fun handshake(): List<ByteArray> {
        asked = true
        return listOf(buildHcaloryFrame(0x0A0C, byteArrayOf(1) + digits()))
    }

    private fun digits(): ByteArray =
        pins[0].toString().padStart(4, '0').map { (it - '0').toByte() }.toByteArray()

    /** Every query also sets the heater's clock. */
    override fun statusRequest(): ByteArray {
        val now = clock.now()
        return buildHcaloryFrame(0x0A0A, byteArrayOf(
            now.hour.toByte(), now.minute.toByte(), now.second.toByte(), now.dayOfWeek.value.toByte(), 0))
    }

    override fun cmdLevel(n: Int): List<ByteArray> {
        val (lo, hi) = levelRange()
        return cmdMode("level") + listOf(buildHcaloryFrame(0x0607, byteArrayOf(clamp(n, lo, hi).toByte())))
    }

    override fun cmdTemp(c: Double): List<ByteArray> = cmdMode("temperature") + listOf(buildHcaloryFrame(0x0706,
        byteArrayOf(stepTarget("temperature", c).toByte(), if (state.tempUnit == "F") 1 else 0)))

    override fun capabilities(): Capabilities =
        Capabilities(modes = listOf("level", "temperature"), tempRange = 0 to 40, settings = settingSpecs())

    override fun parse(frame: ByteArray): Boolean {
        if (super.parse(frame)) {
            if (!asked) handshake().forEach { queue(it) }      // the answer to the first sign-in was missed
            return true
        }
        if (frame.size == 19 && frame.isSound() && frame.u(7) == 0x0B && frame.u(8) == 0x0C) {
            if (frame.u(17) == 1) {
                asked = true
                problem = null
            } else if (frame.copyOfRange(13, 17).contentEquals(digits())) {   // a refusal of an earlier PIN is old news
                if (pins.size > 1) {
                    pins.removeAt(0)
                    handshake().forEach { queue(it) }
                } else {
                    problem = HCALORY_PIN_PROBLEM
                }
            }
        }
        return false
    }
}
