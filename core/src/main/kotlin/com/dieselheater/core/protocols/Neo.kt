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
private const val OP_FUEL_RESET = 0x50
private const val OP_CLEAN = 0xA1
private const val OP_FAN = 0xAB
private val NEO_EXTRA_MODES = mapOf("ventilation" to (OP_FAN to "Fan only"), "cleaning" to (OP_CLEAN to "Clean-out"))
private const val FACTORY_PASSWORD = 100000000L
const val NEO_PASSWORD_PROBLEM = "This heater has its own password. Enter it in Settings, then reconnect."
private fun otherKind(type: Int) = "This isn't an air heater (type $type). Only its readings and Stop can be used here."
/** Where in the 5C reply, and how many bytes. */
private val INSTALLER = mapOf("neo_fuel" to (3 to 1), "neo_pump_min" to (6 to 1), "neo_pump_max" to (7 to 1),
    "neo_fan_min" to (8 to 2), "neo_fan_max" to (10 to 2), "neo_glow" to (12 to 1))
private val NEO_FUELS = mapOf(1 to "Diesel", 2 to "Petrol", 3 to "Methanol")
/** Bytes of the 5C (configuration) and 5D (board) replies. */
private val CONFIG_SLOTS = mapOf("max_heat" to 13, "auto_start_stop" to 14, "neo_tank" to 15, "pump_flow" to 16)
private val BOARD_SLOTS = mapOf("temp_unit" to 17, "altitude_unit" to 18, "sound" to 20)
private val RUN_TYPES = mapOf(1 to "level", 2 to "temperature")
private val RUN_CODES = mapOf("level" to 1, "temperature" to 2)
private val NEO_PHASES = mapOf(0 to "off", 1 to "self_test", 2 to "ignition", 3 to "ignition", 4 to "ignition", 5 to "running",
    6 to "cooldown", 7 to "cooldown", 8 to "cooldown", 160 to "standby", 170 to "cleaning", 171 to "ventilation")
private val NEO_ON_STATES = setOf(1, 2, 3, 4, 5, 170, 171)
private val NEO_OFF_STATES = setOf(0, 6, 7, 8, 160)
private val NEO_HEADS = setOf(0x5A, 0x5C, 0xA5, 0x5D)
private val NEO_LEVEL_TARGETS = listOf(8, 11, 14, 17, 20, 23, 26, 29, 32, 35)
private val NEO_PUMPS = listOf(16, 22, 28, 32)           // ml

/** The target (°C) that a manual level 1..10 stands for on this board (levels outside the range are clamped). */
fun neoLevelTarget(level: Int): Int = NEO_LEVEL_TARGETS[clamp(level, 1, 10) - 1]

/** The manual level a reported target stands for; null below the first. */
fun neoLevel(target: Int): Int? = if (target >= 8) minOf(10, 1 + (target - 8) / 3) else null

private fun choice(raw: Int, options: List<Int>, unit: String): String =
    options.getOrNull(raw)?.let { "$it $unit" } ?: "Unknown ($raw)"

private fun ByteArray.u(i: Int): Int = this[i].toInt() and 0xFF
private fun ByteArray.u16(i: Int): Int = (u(i) shl 8) or u(i + 1)
private fun Byte.hex2(): String = (toInt() and 0xFF).toString(16).padStart(2, '0')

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
    private var lastRun = 1                                     // the run type last reported
    private var config: ByteArray? = null
    private var boardInfo: ByteArray? = null
    internal var altSetting: Int? = null         // the altitude setting, from the A5 reply; the status holds the measured one
    private var measured: Int? = null           // metres
    private var lastTarget: Int? = null
    private var pumpReported = false           // it has sent a pump speed on this connection
    private var asked = 0
    private var onlyStop: String? = null
    override val stopOnly: String? get() = onlyStop
    override val countsIn: String get() = "C"                   // °F is only what its screen shows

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

    private fun runType(): Int = RUN_CODES[state.mode ?: ""] ?: lastRun

    private fun target(runType: Int): Int {
        val s = state
        if (runType == 2) return s.setTemp?.let { pyRound(it) } ?: range.first
        manual?.let { if (neoLevel(it) == s.setLevel) return it }
        return levelTarget(s.setLevel?.takeIf { it != 0 } ?: 1)
    }

    private fun levelTarget(level: Int): Int {
        val (lo, hi) = range
        val top = neoLevel(hi)            // the highest level of a heater that stops early is its maximum
        return if (hi < NEO_LEVEL_TARGETS.last() && top != null && level >= top) hi else clamp(neoLevelTarget(level), lo, hi)
    }

    private fun noteLevel(target: Int) {
        manual = target
        state.setLevel = neoLevel(target) ?: state.setLevel
    }

    private fun alt(): Int = altSetting ?: measured ?: 0

    private fun noteAltitude(metres: Int) {
        measured = metres
        state.altitude = if (state.altitudeUnit == "ft") (metres * 3.28084).toInt() else metres
    }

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
        NEO_EXTRA_MODES[mode]?.let { (opcode, name) ->
            if (state.mode == mode) return emptyList()
            needStandby(name)                 // its own app starts them in state 0 only, never in 160
            return listOf(ctl(opcode))
        }
        val rt = RUN_CODES[mode] ?: throw IllegalArgumentException("Unsupported mode $mode")
        needStop()
        return listOf(ctl(OP_SET, rt, lastTarget ?: target(rt)))        // the target stays, as in the maker's app
    }

    override fun cmdLevel(n: Int): List<ByteArray> {
        val (lo, hi) = levelRange()
        return listOf(ctl(OP_SET, 1, levelTarget(clamp(n, lo, hi))))
    }

    override fun cmdTemp(c: Double): List<ByteArray> {
        val (lo, hi) = range
        return listOf(ctl(OP_SET, 2, pyRound(clamp(c, lo, hi))))
    }

    override fun cmdSetting(key: String, value: Int): List<ByteArray> {
        if (key == "reset_fuel") return listOf(ctl(OP_FUEL_RESET))
        CONFIG_SLOTS[key]?.let { at ->
            val c = (config ?: throw IllegalArgumentException("Waiting for the heater to report its settings first."))
                .copyOfRange(2, 17)
            c[at - 2] = (if (key == "max_heat") value + 1 else value).toByte()
            return listOf(withCrc(byteArrayOf(0x26, 0x12) + c + byteArrayOf(1)), startup(0x5C, true))
        }
        INSTALLER[key]?.let { (at, size) ->
            val whole = config ?: throw IllegalArgumentException("Waiting for the heater to report its settings first.")
            val now = state.settings + (key to value)
            require(!key.startsWith("neo_pump") || now.getValue("neo_pump_max") >= now.getValue("neo_pump_min") + 10) {
                "The highest pump speed must be at least 1 Hz above the lowest."
            }
            val c = whole.copyOfRange(2, 17)
            if (size == 2) c[at - 2] = (value shr 8).toByte()
            c[at - 3 + size] = value.toByte()
            return listOf(withCrc(byteArrayOf(0x26, 0x12) + c + byteArrayOf(1)), startup(0x5C, true))
        }
        if (key in BOARD_SLOTS) {
            val b = boardInfo ?: throw IllegalArgumentException("Waiting for the heater to report its settings first.")
            fun now(k: String): Byte = when {
                k != key -> b[BOARD_SLOTS.getValue(k)]
                k == "sound" -> if (value != 0) 1 else 0
                else -> if (value != 0) 2 else 1
            }
            return listOf(withCrc(byteArrayOf(0x28, 0x0C, 0x01, now("temp_unit"), now("altitude_unit"), 0xFF.toByte(),
                now("sound"), 0, 0, 0, 0, 1)), startup(0x5D, true))
        }
        return super.cmdSetting(key, value)
    }

    override fun cmdTimers(items: List<Timer>): List<ByteArray> {
        val wanted = checkTimers(items)
        state.timers = wanted
        savedTimers = wanted
        val words = wanted.flatMap { t ->
            val flags = (if (t.enabled) 0x8000 else 0) or (if (t.repeat) 0x4000 else 0)
            listOf(flags or t.on, flags or t.off)
        }
        return listOf(withCrc(byteArrayOf(0x25, 0x1F) +
            words.flatMap { listOf((it shr 8).toByte(), it.toByte()) }.toByteArray() + byteArrayOf(1)))
    }

    override fun capabilities(): Capabilities {
        val specs = listOf(
            SettingSpec("temp_unit", "Temperature unit", "choice", TEMP_UNITS),
            SettingSpec("altitude_unit", "Altitude unit", "choice", ALT_UNITS),
            SettingSpec("sound", "Voice prompts", "bool"),
            SettingSpec("auto_start_stop", "Auto start / stop", "bool",
                help = "In Thermostat mode the heater stops when the room is warm and restarts when it cools."),
            SettingSpec("max_heat", "Maximum heat", "bool", help = "Lets the heater run at its highest output."),
            SettingSpec("neo_tank", "Fuel tank volume", "choice", NEO_TANKS.mapIndexed { i, n -> i to "$n L" }),
            SettingSpec("pump_flow", "Fuel pump size", "choice", NEO_PUMPS.mapIndexed { i, n -> i to "$n ml" },
                help = "Must match the pump that is fitted.", group = "installer", confirm = FITTED),
            SettingSpec("neo_fuel", "Fuel", "choice", listOf(1, 2).map { it to NEO_FUELS.getValue(it) }, group = "installer", confirm = FITTED),
            SettingSpec("neo_glow", "Glow plug power", "choice", (1..6).map { it to "${65 + 5 * it} W" }, group = "installer", confirm = FITTED),
            SettingSpec("neo_pump_min", "Lowest pump speed (Hz)", "int", min = 8, max = 35, scale = 10, group = "installer", confirm = FITTED),
            SettingSpec("neo_pump_max", "Highest pump speed (Hz)", "int", min = 20, max = 90, scale = 10, group = "installer", confirm = FITTED),
            SettingSpec("neo_fan_min", "Lowest fan speed (rpm)", "int", min = 1300, max = 3200, step = 50, group = "installer", confirm = FITTED),
            SettingSpec("neo_fan_max", "Highest fan speed (rpm)", "int", min = 3200, max = 5000, step = 50, group = "installer", confirm = FITTED),
        ).filter { it.key in state.settings }
        val refuel = SettingSpec("reset_fuel", "Heater's fuel level", "action", button = "Set to full",
            help = "Tells the heater its tank has just been filled.")
        val levels = (1..10).filter { neoLevelTarget(it) in range.first..range.second }.ifEmpty { listOf(1) }
        return Capabilities(modes = listOf("level", "temperature", "ventilation", "cleaning"), tempRange = range,
            levelRange = levels.first() to levels.last(), credential = "password",
            settings = if (state.altitude == null) specs else specs + refuel,
            timers = TimerSpec(7, perDay = true, once = true, reported = false))
    }

    // -- parsing ------------------------------------------------------------
    override fun parse(frame: ByteArray): Boolean {
        if (frame.size < 4 || frame.u(1) != frame.size - 2) return false
        try {
            val head = frame.u(0)
            if (head == 0x5A && frame.size == 39) {
                parseStatus(frame)
                asked += 1
                if (asked % REFRESH_EVERY == 0) {           // buttons on the heater change these too
                    queue(startup(0x5C, true))
                    queue(startup(0x5D, true))
                }
                return true
            }
            if (head == 0x5C && frame.size >= 6) {
                air = frame.u(2) == 1
                val lo = frame.u(4)
                val hi = frame.u(5)
                if (lo in 1 until hi && hi <= 99) range = lo to hi
                if (frame.size >= 17) parseConfig(frame)
                if (frame.size >= 23) {                      // a warning only: a stop must always go out
                    val own = (frame.u16(17).toLong() shl 16) or frame.u16(19).toLong()
                    onlyStop = when {
                        !air -> otherKind(frame.u(2))
                        own == 0L || own == FACTORY_PASSWORD || own == (password and 0xFFFFFFFFL) -> null
                        else -> NEO_PASSWORD_PROBLEM
                    }
                    problem = onlyStop
                }
            } else if (head == 0xA5 && frame.size >= 8) {
                if (frame.u(4) in RUN_TYPES) {
                    state.mode = RUN_TYPES[frame.u(4)]
                    if (frame.u(4) == 2) state.setTemp = frame.u(5).toDouble() else noteLevel(frame.u(5))
                }
                lastTarget = frame.u(5)
                altSetting = frame.u16(6)
                noteAltitude(measured ?: frame.u16(6))
            } else if (head == 0x5D) {
                parseBoard(frame)
            }
        } catch (e: IndexOutOfBoundsException) {
            return false
        }
        return false
    }

    private fun parseConfig(f: ByteArray) {
        if ((13..16).all { f.u(it) == 0 }) return          // an unpopulated reply: nothing to show
        val info = state.info
        info["Work mode"] = when (f.u(13)) { 1 -> "Normal"; 2 -> "Max heat"; else -> "Unknown (${f.u(13)})" }
        info["Auto start/stop"] = when (f.u(14)) { 0 -> "Off"; 1 -> "On"; else -> "Unknown (${f.u(14)})" }
        info["Tank"] = choice(f.u(15), NEO_TANKS, "L")
        info["Pump flow"] = choice(f.u(16), NEO_PUMPS, "ml")
        info["Fuel type"] = NEO_FUELS[f.u(3)] ?: "Unknown (${f.u(3)})"
        info["Pump range"] = "${f.u(6) / 10.0} to ${f.u(7) / 10.0} Hz"
        info["Fan range"] = "${f.u16(8)} to ${f.u16(10)} rpm"
        info["Glow plug power"] = if (f.u(12) in 1..6) "${65 + 5 * f.u(12)} W" else "Unknown (${f.u(12)})"
        config = f.copyOf()
        val st = state.settings
        st["max_heat"] = if (f.u(13) == 2) 1 else 0
        st["auto_start_stop"] = if (f.u(14) == 1) 1 else 0
        for ((key, slot) in INSTALLER) st[key] = if (slot.second == 2) f.u16(slot.first) else f.u(slot.first)
        for ((key, options) in listOf("neo_tank" to NEO_TANKS, "pump_flow" to NEO_PUMPS)) {
            val v = f.u(CONFIG_SLOTS.getValue(key))
            if (v < options.size) st[key] = v else st.remove(key)
        }
    }

    private fun parseBoard(f: ByteArray) {
        val s = state
        if (f.size < 23) {
            s.info["Board info"] = f.copyOfRange(2, f.size - 2).joinToString(" ") { it.hex2() }
            return
        }
        boardInfo = f.copyOf()
        val minutes = (f.u16(11).toLong() shl 16) or f.u16(13).toLong()
        s.info["Serial number"] = f.copyOfRange(3, 11).joinToString("") { it.hex2() }
        s.info["Heater run time"] = "${minutes / 60} h ${minutes % 60} min"
        s.info["Ignitions"] = f.u16(15).toString()
        s.tempUnit = if (f.u(17) == 1) "C" else "F"      // only what is shown: its messages are in degrees C and metres
        s.altitudeUnit = if (f.u(18) == 1) "m" else "ft"
        measured?.let { noteAltitude(it) }
        s.settings["temp_unit"] = if (f.u(17) != 1) 1 else 0
        s.settings["altitude_unit"] = if (f.u(18) != 1) 1 else 0
        s.settings["sound"] = if (f.u(20) == 1) 1 else 0
    }

    private fun parseStatus(f: ByteArray) {
        val s = state
        val raw = f.u(3)
        s.phaseRaw = raw
        s.phase = NEO_PHASES[raw] ?: "unknown"
        if (raw in NEO_ON_STATES) s.powerOn = true else if (raw in NEO_OFF_STATES) s.powerOn = false
        if (raw == 160) {                          // "standby": on but resting. Its own app offers only Off here.
            s.powerOn = true
            s.phase = "waiting"
        }
        val volts = (f.u(5) shl 8) or f.u(6)       // 24 V systems need both bytes; on older units byte 5 is something else
        s.voltage = pyRound1((if (volts <= 320) volts else f.u(6)) / 10.0)
        val runType = f.u(34)
        if (runType in RUN_TYPES) lastRun = runType
        if (runType in RUN_TYPES || s.mode in NEO_EXTRA_MODES) s.mode = RUN_TYPES[lastRun]
        if (s.mode == "temperature") {
            s.setTemp = f.u(15).toDouble()
        } else {
            noteLevel(f.u(15))
        }
        val lv = s.setLevel
        if (s.mode == "level" && lv != null && lv in 1..10) s.info["Level target"] = "${neoLevelTarget(lv)} °C"
        else s.info.remove("Level target")
        lastTarget = f.u(15)
        noteAltitude(f.u16(32))
        s.cabinTemp = f[35].toInt().toDouble()
        val code = if (f.u(4) > 1) f.u(4) - 1 else f.u(4)
        s.errorCode = code
        s.errorText = when {
            code == 0 -> ""
            air -> FaultText.of("NEO", code)
            else -> "Fault E${code.toString().padStart(2, '0')}"    // same numbers, but no list for these controllers
        }
        if (s.phase in NEO_EXTRA_MODES) s.mode = s.phase
        s.caseTemp = f.u16(18).toShort().toDouble()
        s.info["Fan speed"] = "${f.u16(7)} rpm"
        s.info["Fuel pump"] = "${f.u(16) / 10.0} Hz"
        s.pumpOn = f.u(16) > 0
        if (f.u(16) > 0) pumpReported = true
        if (!pumpReported && (raw == 5 || raw == 170)) {      // some boards send 0 for a whole burn
            s.info["Fuel pump"] = "Not reported"
            s.pumpOn = null
        }
        s.info["Fuel level"] = "${f.u(17)} %"
        s.info["Glow plug (raw)"] = "${f.u16(11)} / ${f.u16(13)}"      // scale not known
        s.info["Run state (raw)"] = raw.toString()
    }
}
