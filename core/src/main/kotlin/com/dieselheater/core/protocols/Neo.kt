package com.dieselheater.core.protocols

import com.dieselheater.core.model.*
import java.time.LocalDateTime
import java.time.ZoneOffset

/*
 * Sunster Neo / DZ06 (HTB1, TB10 Pink with S-DZ06 switch + A322 board).
 * FFF0 service, WRITE = FFF1, NOTIFY = FFF2. Frames: HEAD LEN ... CRC16/MODBUS (BE).
 * Only partly documented: unmapped status bytes are left for the diagnostics log.
 */

const val OP_POLL = 0x00
const val OP_SET = 0x51
const val OP_ON = 0x5A
const val OP_OFF = 0x5C
private val RUN_TYPES = mapOf(1 to "level", 2 to "temperature")
private val RUN_CODES = mapOf("level" to 1, "temperature" to 2)
private val NEO_PHASES = mapOf(0 to "off", 1 to "self_test", 2 to "ignition", 3 to "ignition", 4 to "ignition", 5 to "running",
    6 to "cooldown", 7 to "cooldown", 8 to "cooldown", 160 to "standby", 170 to "cleaning", 171 to "ventilation")
private val NEO_ON_STATES = setOf(1, 2, 3, 4, 5, 170, 171)
private val NEO_OFF_STATES = setOf(0, 6, 7, 8, 160)
private val NEO_HEADS = setOf(0x5A, 0x5C, 0xA5, 0x5D)
private val NEO_LEVEL_TARGETS = listOf(8, 11, 14, 17, 20, 23, 26, 29, 32, 35)
private val NEO_TANKS = listOf(5, 7, 9, 10, 15, 20)      // litres, by the number the heater reports
private val NEO_PUMPS = listOf(16, 22, 28, 32)           // ml

/** The target (°C) that a manual level 1..10 stands for on this board (levels outside the range are clamped). */
fun neoLevelTarget(level: Int): Int = NEO_LEVEL_TARGETS[clamp(level, 1, 10) - 1]

/** The manual level a reported target stands for; null below the first. */
fun neoLevel(target: Int): Int? = if (target >= 8) minOf(10, 1 + (target - 8) / 3) else null

private fun choice(raw: Int, options: List<Int>, unit: String): String =
    options.getOrNull(raw)?.let { "$it $unit" } ?: "Unknown ($raw)"

private fun ByteArray.u(i: Int): Int = this[i].toInt() and 0xFF

fun crc16Modbus(data: ByteArray): Int {
    var crc = 0xFFFF
    for (b in data) {
        crc = crc xor (b.toInt() and 0xFF)
        repeat(8) {
            crc = if (crc and 1 != 0) (crc shr 1) xor 0xA001 else crc shr 1
        }
    }
    return crc
}

private fun withCrc(body: ByteArray): ByteArray {
    val crc = crc16Modbus(body)
    return body + byteArrayOf((crc shr 8).toByte(), (crc and 0xFF).toByte())
}

private fun be32(v: Long): ByteArray = byteArrayOf(
    (v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

fun control(opcode: Int, runType: Int, target: Int, altitude: Int): ByteArray {
    val body = byteArrayOf(
        0xA5.toByte(), 0x09, 0x01, opcode.toByte(), (runType and 0xFF).toByte(), (target and 0xFF).toByte(),
        ((altitude and 0xFFFF) shr 8).toByte(), (altitude and 0xFF).toByte(), 0x01)
    return withCrc(body)
}

/** Seconds of local wall-clock time as if it were UTC (Python calendar.timegm(time.localtime())). */
private fun localEpoch(): Long = LocalDateTime.now().toEpochSecond(ZoneOffset.UTC)

class NeoProtocol(
    password: Long = 100000000,
    private val now: () -> Long = ::localEpoch,
) : Protocol() {
    override val serviceUuid: String = uuid16(0xFFF0)
    val password: Long = password
    private var range: Pair<Int, Int> = 8 to 36
    private var manual: Int? = null                             // the target last reported in level mode
    private var air = false

    init {
        family = "NEO"
        writeUuid = uuid16(0xFFF1)
        notifyUuid = uuid16(0xFFF2)
    }

    // -- framing ------------------------------------------------------------
    private fun startup(op: Int, withPassword: Boolean): ByteArray {
        val pw = if (withPassword) be32(password and 0xFFFFFFFFL) else ByteArray(4)
        val body = byteArrayOf(0x29, 0x0D, op.toByte(), 0x00) + be32(now() and 0xFFFFFFFFL) + pw + byteArrayOf(0x01)
        return withCrc(body)
    }

    override fun handshake(): List<ByteArray> =
        listOf(startup(0x5C, true), startup(0xFF, false), startup(0x5D, true))

    private fun runType(): Int = RUN_CODES[state.mode ?: ""] ?: 1

    private fun target(runType: Int): Int {
        val s = state
        if (runType == 2) return s.setTemp?.let { pyRound(it) } ?: range.first
        manual?.let { if (neoLevel(it) == s.setLevel) return it }
        return levelTarget(s.setLevel?.takeIf { it != 0 } ?: 1)
    }

    private fun levelTarget(level: Int): Int = clamp(neoLevelTarget(level), range.first, range.second)

    private fun noteLevel(target: Int) {
        manual = target
        state.setLevel = neoLevel(target) ?: state.setLevel
    }

    private fun alt(): Int = state.altitude ?: 0

    private fun ctl(opcode: Int, runType: Int? = null, target: Int? = null): ByteArray {
        if (opcode != OP_POLL && opcode != OP_OFF && state.altitude == null) {
            // every control frame restates altitude; never guess it, except to stop,
            // which must always be possible (emergency stop)
            throw IllegalArgumentException("Waiting for the heater to report its altitude setting first.")
        }
        val rt = runType ?: runType()
        val tg = target ?: target(rt)
        return control(opcode, rt, tg, alt())
    }

    override fun statusRequest(): ByteArray = ctl(OP_POLL)

    /**
     * Full frame length from the first two bytes: every Neo frame carries LEN = total - 2 in
     * byte 1 (the parser requires it). Null for unknown heads or an implausible length.
     */
    override fun frameLength(head: ByteArray): Int? {
        if (head.size < 2 || head.u(0) !in NEO_HEADS) return null
        val n = head.u(1) + 2
        return if (n >= 4) n else null
    }

    // -- control ------------------------------------------------------------
    override fun cmdPower(on: Boolean): List<ByteArray> = listOf(ctl(if (on) OP_ON else OP_OFF))

    override fun cmdMode(mode: String): List<ByteArray> {
        val rt = RUN_CODES[mode] ?: throw IllegalArgumentException("Unsupported mode $mode")
        return listOf(ctl(OP_SET, rt, target(rt)))
    }

    override fun cmdLevel(n: Int): List<ByteArray> {
        val (lo, hi) = levelRange()
        return listOf(ctl(OP_SET, 1, levelTarget(clamp(n, lo, hi))))
    }

    override fun cmdTemp(c: Double): List<ByteArray> {
        val (lo, hi) = range
        return listOf(ctl(OP_SET, 2, pyRound(clamp(c, lo, hi))))
    }

    override fun capabilities(): Capabilities =
        Capabilities(modes = listOf("level", "temperature"), tempRange = range, settings = emptyList())

    // -- parsing ------------------------------------------------------------
    override fun parse(frame: ByteArray): Boolean {
        if (frame.size < 4 || frame.u(1) != frame.size - 2) return false
        try {
            val head = frame.u(0)
            if (head == 0x5A && frame.size == 39) {
                parseStatus(frame)
                return true
            }
            if (head == 0x5C && frame.size >= 6) {
                air = frame.u(2) == 1
                val lo = frame.u(4)
                val hi = frame.u(5)
                if (lo in 1 until hi && hi <= 99) range = lo to hi
                if (frame.size >= 17) parseConfig(frame)
            } else if (head == 0xA5 && frame.size >= 8) {
                if (frame.u(4) in RUN_TYPES) {
                    state.mode = RUN_TYPES[frame.u(4)]
                    if (frame.u(4) == 2) state.setTemp = frame.u(5).toDouble() else noteLevel(frame.u(5))
                }
                state.altitude = (frame.u(6) shl 8) or frame.u(7)
            } else if (head == 0x5D) {
                state.info["Board info"] = frame.copyOfRange(2, frame.size - 2).joinToString(" ") {
                    (it.toInt() and 0xFF).toString(16).padStart(2, '0')
                }
            }
        } catch (e: IndexOutOfBoundsException) {
            return false
        }
        return false
    }

    /** Config bytes 13-16 of the 5C 16 reply, for display only: this app never writes the config back. */
    private fun parseConfig(f: ByteArray) {
        if ((13..16).all { f.u(it) == 0 }) return          // an unpopulated reply: nothing to show
        val info = state.info
        info["Work mode"] = when (f.u(13)) { 1 -> "Normal"; 2 -> "Max heat"; else -> "Unknown (${f.u(13)})" }
        info["Auto start/stop"] = when (f.u(14)) { 0 -> "Off"; 1 -> "On"; else -> "Unknown (${f.u(14)})" }
        info["Tank"] = choice(f.u(15), NEO_TANKS, "L")
        info["Pump flow"] = choice(f.u(16), NEO_PUMPS, "ml")
    }

    private fun parseStatus(f: ByteArray) {
        val s = state
        val raw = f.u(3)
        s.phaseRaw = raw
        s.phase = NEO_PHASES[raw] ?: "unknown"
        if (raw in NEO_ON_STATES) s.powerOn = true else if (raw in NEO_OFF_STATES) s.powerOn = false
        val volts = (f.u(5) shl 8) or f.u(6)       // 24 V systems need both bytes; on older units byte 5 is something else
        s.voltage = pyRound1((if (volts <= 320) volts else f.u(6)) / 10.0)
        val runType = f.u(34)
        if (runType in RUN_TYPES) s.mode = RUN_TYPES[runType]
        if (s.mode == "temperature") {
            s.setTemp = f.u(15).toDouble()
        } else {
            noteLevel(f.u(15))
        }
        val lv = s.setLevel
        if (s.mode == "level" && lv != null && lv in 1..10) s.info["Level target"] = "${neoLevelTarget(lv)} °C"
        else s.info.remove("Level target")
        s.altitude = (f.u(32) shl 8) or f.u(33)
        s.cabinTemp = f[35].toInt().toDouble()
        val code = if (f.u(4) > 1) f.u(4) - 1 else f.u(4)
        s.errorCode = code
        s.errorText = when {
            code == 0 -> ""
            air -> FaultText.of("NEO", code)
            else -> "Fault E${code.toString().padStart(2, '0')}"    // same numbers, but no list for these controllers
        }
        s.info["Run state (raw)"] = raw.toString()
    }
}
