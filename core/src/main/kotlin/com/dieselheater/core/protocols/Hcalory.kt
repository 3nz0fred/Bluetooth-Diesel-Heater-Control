package com.dieselheater.core.protocols

import com.dieselheater.core.model.*

/*
 * Hcalory "MVP1" (legacy, W1 and similar; FFF0 service) and "MVP2" (BD39 service).
 * Frame: 00 02 00 01 00 01 | length from byte 8 (2) | type | 00 | payload length (2) | payload | CHK.
 * Lengths stay under 256, so a command is named here by its length and type together: 0E 04.
 * Replies start 00 01 or 00 03 on the heaters captured so far; status replies are type 03.
 */

private const val OP_QUERY = 0x00
private const val OP_STOP = 0x01
private const val OP_START = 0x02
private const val OP_UP = 0x03
private const val OP_DOWN = 0x04
private const val OP_AUTO = 0x05          // toggles auto start / stop
private const val OP_MODE_TEMP = 0x06
private const val OP_MODE_LEVEL = 0x07
private const val OP_FAN = 0x08
private const val OP_HIGH_ALT = 0x09      // toggles high-altitude mode
private const val OP_UNIT_C = 0x0A
private const val OP_UNIT_F = 0x0B
private const val OP_ALT_M = 0x0C
private const val OP_ALT_FT = 0x0D
private const val OP_CLEAN = 0x0E
private val EXTRA_MODES = linkedMapOf("ventilation" to (OP_FAN to "Fan only"), "cleaning" to (OP_CLEAN to "Clean-out"))
private const val TIMERS = 0x05                 // message types
private const val FUEL_USED = 0x14
private const val VERSION = 0x39
private const val PLUG_ON = 0x40                // bits of the state byte; the low two say what it is doing
private const val PUMP_ON = 0x20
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

open class HcaloryProtocol(protected val clock: WallClock = SystemWallClock) : Protocol() {
    private var maxTimers = MAX_TIMERS
    private var panelTimers = emptySet<Triple<Int, Int, Int>>()     // timers that carry the heater's own mark, to be kept

    override val serviceUuid: String = uuid16(0xFFF0)
    override val stepped: Set<String> get() = setOf("level", "temperature")

    init {
        family = "HCALORY"
        writeUuid = uuid16(0xFFF2)
        notifyUuid = uuid16(0xFFF1)
    }

    override fun statusRequest(): ByteArray = buildHcalory(OP_QUERY)

    protected open fun time(): ByteArray = epochTime()

    /** Local time as if it were UTC, in seconds. */
    protected fun epochTime(): ByteArray {
        val v = clock.now().toEpochSecond(java.time.ZoneOffset.UTC)
        return byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
    }

    protected open fun dayMask(t: Timer): Int = 0xFE          // these models have no choice of days

    private fun timerFrame(op: Int, body: ByteArray = ByteArray(0)): ByteArray {
        val payload = time() + byteArrayOf(op.toByte()) + body
        val f = byteArrayOf(0, 2, 0, 1, 0, if (op == 0) 1 else 0, 0, (payload.size + 5).toByte(), TIMERS.toByte(), 0,
            0, payload.size.toByte()) + payload
        return f + byteArrayOf((8 until f.size).sumOf { f.u(it) }.toByte())
    }

    override fun readTimers(): ByteArray = timerFrame(0)

    override fun cmdTimers(items: List<Timer>): List<ByteArray> {
        val body = checkTimers(items).flatMap { t ->
            val mask = dayMask(t)
            val mark = if (Triple(t.on, t.off, mask) in panelTimers) 1 else 0
            listOf(t.on / 60, t.on % 60, t.off / 60, t.off % 60, if (t.enabled) 1 else 0, mask or mark)
        }.map { it.toByte() }.toByteArray()
        return listOf(timerFrame(if (items.isEmpty()) 2 else 1, body), readTimers())
    }

    protected fun timerSpec(chooseDays: Boolean = false): TimerSpec? =
        if (state.timers == null) null else TimerSpec(maxTimers, chooseDays = chooseDays)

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
        EXTRA_MODES[mode]?.let { (code, name) ->
            if (state.mode == mode) return emptyList()
            needStandby(name)
            return listOf(buildHcalory(code))
        }
        val op = when (mode) {
            "level" -> OP_MODE_LEVEL
            "temperature" -> OP_MODE_TEMP
            else -> throw IllegalArgumentException("Unsupported mode $mode")
        }
        needStop()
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
        "auto_start_stop", "high_altitude" -> {
            val auto = key == "auto_start_stop"
            val current = state.settings[key] ?: throw IllegalArgumentException(
                "The heater hasn't reported whether ${if (auto) "auto start / stop" else "high-altitude mode"} is on.")
            if (current == (if (value != 0) 1 else 0)) emptyList() else listOf(buildHcalory(if (auto) OP_AUTO else OP_HIGH_ALT))
        }
        "altitude_unit" -> listOf(buildHcalory(if (value != 0) OP_ALT_FT else OP_ALT_M))
        "altitude_correction" -> {
            val size = kotlin.math.abs(value)
            listOf(buildHcaloryFrame(0x0909, byteArrayOf(if (value < 0) 1 else 0, (size shr 8).toByte(), size.toByte(),
                (state.settings["altitude_unit"] ?: 0).toByte())))
        }
        "co_limit", "co_shutoff" -> {
            val limit = state.settings["co_limit"]
                ?: throw IllegalArgumentException("The heater hasn't reported its CO limit.")
            val ppm = if (key == "co_limit") value else if (value != 0) limit else 0
            listOf(buildHcaloryFrame(0x090D, byteArrayOf(1, (ppm shr 16).toByte(), (ppm shr 8).toByte(), ppm.toByte())))
        }
        else -> super.cmdSetting(key, value)
    }

    protected fun settingSpecs(): List<SettingSpec> {
        val feet = (state.settings["altitude_unit"] ?: 0) != 0
        val (step, top) = if (feet) 300 to 9900 else 100 to 3000
        return listOf(
            SettingSpec("temp_unit", "Temperature unit", "choice", TEMP_UNITS),
            SettingSpec("auto_start_stop", "Auto start / stop", "bool",
                help = "Heater stops when the room is warm and restarts when it cools."),
            SettingSpec("high_altitude", "High-altitude mode", "bool", help = "Adjusts fuel/air mix for thin air."),
            SettingSpec("altitude_unit", "Altitude unit", "choice", ALT_UNITS),
            SettingSpec("altitude_correction", "Altitude correction (${if (feet) "ft" else "m"})", "int",
                min = -top, max = top, step = step),
            SettingSpec("co_shutoff", "Stop when CO is too high", "bool",
                help = "Not a substitute for a separate CO alarm."),
            SettingSpec("co_limit", "CO limit (ppm)", "int", min = 50, max = 900, step = 10),
        ).filter { it.key in state.settings }
    }

    override fun capabilities(): Capabilities = Capabilities(
        modes = listOf("level", "temperature") + EXTRA_MODES.keys, levelRange = 1 to 6, absoluteLevel = false,
        settings = settingSpecs(), timers = timerSpec())

    // -- parsing -----------------------------------------------------------------
    override fun parse(frame: ByteArray): Boolean {
        if (!frame.isSound()) return false
        val type = frame.u(8)
        if (type == TIMERS && frame.size >= 18) {
            parseTimers(frame)
        } else if (type == FUEL_USED && frame.size >= 19) {
            val minutes = (frame.u(12) shl 16) or (frame.u(13) shl 8) or frame.u(14)
            val litres = (frame.u(15) shl 8) or frame.u(16)
            state.info["Fuel used"] = String.format(java.util.Locale.ROOT, "%.2f L", litres + frame.u(17) / 100.0)
            state.info["Heating time (heater)"] = "${minutes / 60} h ${minutes % 60} min"
        } else if (type == VERSION && frame.size >= 16) {
            state.info["Firmware"] = (12..14).joinToString(".") { frame.u(it).toString() }
        }
        if (frame.size < STATUS_MIN || type != 0x03) return false
        decode(frame)
        ask()
        return true
    }

    private fun parseTimers(f: ByteArray) {
        val found = mutableListOf<Timer>()
        val marked = mutableSetOf<Triple<Int, Int, Int>>()
        for (i in 17 until f.size - 6 step 6) {
            val on = (f.u(i) * 60 + f.u(i + 1)) % 1440
            val off = (f.u(i + 2) * 60 + f.u(i + 3)) % 1440
            if (on == 0 && off == 0) continue
            val mask = f.u(i + 5)                                    // Sunday is the top bit, then Monday to Saturday
            val days = (mask shr 7 and 1 shl 6) or (0..5).sumOf { d -> mask shr (6 - d) and 1 shl d }
            if (mask and 1 != 0) marked.add(Triple(on, off, mask and 0xFE))
            found.add(Timer(f.u(i + 4) == 1, days, on, off, repeat = days != 0))
        }
        state.timers = found
        panelTimers = marked
        maxTimers = maxOf(MAX_TIMERS, found.size)
    }

    /** The bytes only the longer status carries: altitude, and on newer models CO. */
    protected open fun decodeMore(f: ByteArray) {
        val s = state
        s.altitude = pyRound(((f.u(32) shl 16) or (f.u(33) shl 8) or f.u(34)) / 10.0)
        s.settings["high_altitude"] = if (f.u(36) == 1) 1 else 0
        if (f.size >= 43) {
            s.settings["altitude_unit"] = if (f.u(38) == 1) 1 else 0
            s.altitudeUnit = if (f.u(38) == 1) "ft" else "m"
            val correction = (f.u(40) shl 8) or f.u(41)
            s.settings["altitude_correction"] = if (f.u(39) == 0) correction else -correction
        }
    }

    companion object {
        private const val MAX_TIMERS = 10        // ours, not the maker's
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
        st["auto_start_stop"] = if (f.u(23) == 1) 1 else 0       // anything else is off in the maker's app
        if (f.size > 38) st["temp_unit"] = if (unitF) 1 else 0
        s.settings = st
        if (f.size > 38) decodeMore(f)
        val doing = raw and 3                    // 0 stopped, 1 heating, 2 cooling the body, 3 fan
        val m = f.u(21)
        val fault = raw == 0xFF || raw == 0xF0
        s.powerOn = !fault && hi != 0 && (m == 4 || f.u(19) == 1 || doing != 2)
        s.phase = when {
            fault -> "fault"
            hi == 0 -> if (lo == 7) "standby" else "off"
            m == 4 || f.u(19) == 1 -> "cleaning"
            doing == 2 -> "shutting_down"
            m == 3 || (hi == 0xC && doing != 1) -> "ventilation"
            doing == 1 -> if (raw and PLUG_ON != 0) "ignition" else if (lo == 5 || raw and PUMP_ON != 0) "running" else "self_test"
            else -> if (doing == 3) "ignition" else "unknown"
        }
        if (fault) {
            val code = if (raw == 0xFF) m else f.u(22)
            s.errorCode = code
            s.errorText = FaultText.of("HCALORY", code)
        } else {
            s.errorCode = 0
            s.errorText = ""
            if (s.phase in EXTRA_MODES) s.mode = s.phase
            else if (raw != 0 && doing != 2) when (m) {    // off or stopping: the set value isn't reported
                1 -> { s.mode = "temperature"; s.setTemp = if (unitF) fToC(f.u(22).toDouble()) else f.u(22).toDouble() }
                2 -> { s.mode = "level"; s.setLevel = f.u(22) }
                else -> if (s.mode in EXTRA_MODES) s.mode = null     // it has ended; the real mode comes with the next start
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
open class Hcalory2Protocol(pin: Int = 1234, clock: WallClock = SystemWallClock) : HcaloryProtocol(clock) {
    override val serviceUuid: String = uuid16(0xBD39)
    override val stepped: Set<String> get() = emptySet()

    // 1234 is only this app's default: these heaters leave the factory with 0000
    private val pins = if (pin == 1234) mutableListOf(0, pin) else mutableListOf(pin)
    private var asked = false
    private var coLimit = 200              // the maker's own starting point, until the heater reports one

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
    override fun statusRequest(): ByteArray = buildHcaloryFrame(0x0A0A, time() + byteArrayOf(0))

    override fun time(): ByteArray {
        val now = clock.now()
        return byteArrayOf(now.hour.toByte(), now.minute.toByte(), now.second.toByte(), now.dayOfWeek.value.toByte())
    }

    /** Fuel used and firmware can be asked for. */
    protected open val extras: Boolean get() = true

    override fun dayMask(t: Timer): Int = (t.days shr 6 and 1 shl 7) or (0..5).sumOf { d -> t.days shr d and 1 shl (6 - d) }

    override fun unanswered(): List<ByteArray> = super.unanswered() +
        (if (!extras || "Fuel used" in state.info) emptyList() else listOf(buildHcaloryFrame(0x0614, ByteArray(1)))) +
        (if (!extras || "Firmware" in state.info) emptyList() else listOf(buildHcaloryFrame(0x0639, ByteArray(1))))

    override fun decodeMore(f: ByteArray) {
        super.decodeMore(f)
        val s = state
        val co = (f.u(12) shl 8) or f.u(13)
        val limit = (f.u(14) shl 8) or f.u(15)
        s.coPpm = null
        if (co != 0xFFFF) {                                   // FFFF: no sensor
            s.coPpm = co.toDouble()
            s.settings["co_shutoff"] = if (f.u(16) == 0) 1 else 0
            if (limit in 50..900) coLimit = limit
            s.settings["co_limit"] = coLimit
        }
        if (f.u(18) != 0) s.info["High-altitude step"] = f.u(18).toString() else s.info.remove("High-altitude step")
    }

    override fun cmdLevel(n: Int): List<ByteArray> {
        val (lo, hi) = levelRange()
        return cmdMode("level") + listOf(buildHcaloryFrame(0x0607, byteArrayOf(clamp(n, lo, hi).toByte())))
    }

    override fun cmdTemp(c: Double): List<ByteArray> = cmdMode("temperature") + listOf(buildHcaloryFrame(0x0706,
        byteArrayOf(stepTarget("temperature", c).toByte(), if (state.tempUnit == "F") 1 else 0)))

    override fun capabilities(): Capabilities =
        Capabilities(modes = listOf("level", "temperature") + EXTRA_MODES.keys, tempRange = 0 to 40, settings = settingSpecs(),
            timers = timerSpec(chooseDays = chooseDays))

    protected open val chooseDays: Boolean get() = true

    override fun parse(frame: ByteArray): Boolean {
        if (super.parse(frame)) {
            if (!asked) queueFirst(handshake())      // the answer to the first sign-in was missed: before anything else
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

/**
 * Later FFF0 models (the maker's MVP1_2 and MVP1_3): MVP2's commands with another form of the time.
 * From the maker's app, not tried on a heater, so it is tried only when nothing else has answered.
 */
class Hcalory12Protocol(pin: Int = 1234, clock: WallClock = SystemWallClock) : Hcalory2Protocol(pin, clock) {
    override val serviceUuid: String = uuid16(0xFFF0)
    override val chooseDays: Boolean get() = false
    override val extras: Boolean get() = false

    init {
        family = "HCALORY12"
        writeUuid = uuid16(0xFFF2)
        notifyUuid = uuid16(0xFFF1)
    }

    override fun time(): ByteArray = epochTime()
    override fun dayMask(t: Timer): Int = 0xFE
}
