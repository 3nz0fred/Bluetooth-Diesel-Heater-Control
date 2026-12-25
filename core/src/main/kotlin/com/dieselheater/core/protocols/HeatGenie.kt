package com.dieselheater.core.protocols

import com.dieselheater.core.model.*

/*
 * HeatGenie / Boygu controller protocol (service 0x181A, register report AA .. F2).
 *
 * Protocol constants, nibble-wise CRC16, register map, and E01-E16 fault mapping adapted from
 * Sebastian Majchrzak's MIT-licensed `diesel-heater-ble` / `homeassistant-diesel-heater`
 * (Copyright (c) 2025 Sebastian Majchrzak).
 */

private const val FRAME_PREFIX = 0xAA
private const val VERSION_TYPE = 0xF1          // report kinds, also their addresses
private const val STATUS_TYPE = 0xF2
private const val PARAM_TYPE = 0xF3
private const val TIMER_TYPE = 0xF5
private val EXTRA_TYPES = setOf(VERSION_TYPE, PARAM_TYPE, TIMER_TYPE)
private const val CMD_BUTTON = 0x61
private const val CMD_MANUAL_PUMP = 0x62
private const val CMD_READ = 0x64
private const val CMD_AUTO_UPDATE = 0x65
private const val CMD_SHORT_PARAM = 0x66

private const val BTN_ON = 1
private const val BTN_OFF = 2
private const val BTN_UNIT_C = 8
private const val BTN_FAN_ON = 9
private const val BTN_UNIT_F = 10
private const val BTN_PUMP_ON = 11
private const val BTN_PUMP_OFF = 12
private const val PRIMING_SECONDS = 20
private const val IDLE = 5        // the only state the maker's app starts priming or the fan, or switches start / stop, in

private const val SHORT_RUN_MODE = 0
private const val SHORT_TARGET_TEMP = 1
private const val SHORT_TARGET_GEAR = 2
private const val SHORT_TIMER_ADJUST = 3
private const val SHORT_TEMP_DIFF = 4

private val RUN_MODES = listOf("temperature", "level", "start_stop")
private const val START_STOP_FITTED = 165
private const val ALTITUDE_FAULT = 8000         // from here up the reading is a fault, not metres
private val POWERS = listOf("2 kW", "5 kW", "8 kW")          // the maker's app never reads "3 kW"
private val PUMP_SIZES = listOf("16 ml", "22 ml", "28 ml")
private val BATTERIES = listOf("12 V", "24 V", "Automatic", "Automatic")
private const val ALTITUDE_FITTED = 0x80        // in the configuration byte
/** Flame-out and failed ignition: what running dry leaves behind. */
private val PRIME_FAULTS = listOf(128, 512)
private val SHORT_OPEN = mapOf(1 to "short circuit", 2 to "open circuit")
private val FAULT_DETAILS = mapOf(4 to SHORT_OPEN, 8 to SHORT_OPEN, 32 to SHORT_OPEN + (3 to "speed not sensed"), 256 to SHORT_OPEN)

private const val UNSUPPORTED_TEMP = 32760

private fun ByteArray.u(i: Int): Int = this[i].toInt() and 0xFF
private fun ByteArray.u16le(i: Int): Int = u(i) or (u(i + 1) shl 8)
private fun ByteArray.s16le(i: Int): Int = u16le(i).toShort().toInt()

/** Nibble-wise CRC16-CCITT (poly 0x1021, init 0x0000) used by HeatGenie / Boygu controllers. */
fun heatGenieCrc16(data: ByteArray, endExclusive: Int = data.size): Int {
    var crc = 0
    for (i in 0 until endExclusive) {
        val value = data[i].toInt() and 0xFF
        for (nibble in intArrayOf(value ushr 4, value and 0x0F)) {
            crc = crc xor (nibble shl 12)
            for (bit in 0 until 4) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x1021) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
        }
    }
    return crc
}

/** One 8-byte HeatGenie command frame with trailing big-endian nibble CRC16. */
fun buildHeatGenie(cmd: Int, first: Int, second: Int, third: Int): ByteArray {
    val p = ByteArray(8)
    p[0] = FRAME_PREFIX.toByte()
    p[1] = 0
    p[2] = cmd.toByte()
    p[3] = first.toByte()
    p[4] = second.toByte()
    p[5] = third.toByte()
    val crc = heatGenieCrc16(p, 6)
    p[6] = ((crc ushr 8) and 0xFF).toByte()
    p[7] = (crc and 0xFF).toByte()
    return p
}

private fun readFrame(kind: Int, count: Int): ByteArray = buildHeatGenie(CMD_READ, kind, 0, count)

private fun defaultNonce(): () -> Int {
    var n = kotlin.random.Random.nextInt(255)      // as the maker's app: the heater ignores a number it has just seen
    return { n = (n + 1) % 255; n }
}

class HeatGenieProtocol(
    private val clock: WallClock = SystemWallClock,
    private val nextNonce: () -> Int = defaultNonce(),
) : Protocol() {
    override val serviceUuid: String = uuid16(0x181A)

    var pumpActive: Boolean = false
        private set
    var fanActive: Boolean = false
        private set
    var glowPlugActive: Boolean = false
        private set
    private var startStop = false                // automatic start / stop is fitted
    private var timerReport: ByteArray? = null
    private var primeS = PRIMING_SECONDS

    init {
        family = "HEATGENIE"
        writeUuid = ""
        notifyUuid = ""
    }

    override val minHeadLength: Int = 8

    override fun isPartialHead(head: ByteArray): Boolean =
        head.size in 1 until minHeadLength && head.u(0) == FRAME_PREFIX &&
            (head.size < 2 || head.u(1) <= 15)

    override fun frameLength(head: ByteArray): Int? {
        if (head.size < 8 || head.u(0) != FRAME_PREFIX) return null
        if (head.u(1) == 0 && head.u(2) in 0x40..0x4F && heatGenieCrc16(head, 8) == 0) return 8
        if (head.u(1) <= 15 && head.u(7) in EXTRA_TYPES) return 16 + 4 * head.u(1)
        if (head.u(1) != 9 || head.u(7) != STATUS_TYPE) return null
        if (head.size >= 50 && heatGenieCrc16(head, 50) == 0) return 50
        return 52
    }

    override fun statusRequest(): ByteArray = buildHeatGenie(CMD_AUTO_UPDATE, 2, 20, 30)

    // -- control -------------------------------------------------------------
    override fun cmdPower(on: Boolean): List<ByteArray> =
        listOf(buildHeatGenie(CMD_BUTTON, if (on) BTN_ON else BTN_OFF, nextNonce().mod(255), 0))

    override fun cmdMode(mode: String): List<ByteArray> {
        if (mode == "ventilation") {
            if (state.phase != "ventilation") needIdle("Fan only")
            return listOf(button(BTN_FAN_ON))
        }
        val code = RUN_MODES.indexOf(mode)
        require(code >= 0 && (mode != "start_stop" || startStop)) { "Unsupported mode $mode" }
        require(state.phase != "priming") { "Stop priming first." }
        if ((mode == "start_stop") != (state.mode == "start_stop")) needIdle("Automatic start / stop", "switched")
        else if (mode != "start_stop") needStop()
        return listOf(buildHeatGenie(CMD_SHORT_PARAM, SHORT_RUN_MODE, 0, code))
    }

    private fun needIdle(what: String, verb: String = "started") {
        require(state.phaseRaw == IDLE) { "$what can only be $verb while the heater is off and has cooled down." }
    }

    override val stopOnly: String?
        get() = if ((state.errorCode ?: 0) in PRIME_FAULTS + 0) null else "Clear the heater's fault first."

    private fun button(code: Int): ByteArray = buildHeatGenie(CMD_BUTTON, code, nextNonce().mod(255), 0)

    override fun cmdLevel(n: Int): List<ByteArray> {
        val (lo, hi) = levelRange()
        if (state.phase == "ventilation") {              // the fan has five steps, numbered in twos
            return listOf(buildHeatGenie(CMD_SHORT_PARAM, SHORT_TARGET_GEAR, 0, clamp(Math.floorDiv(n + 1, 2) * 2, lo, hi)))
        }
        return cmdMode("level") + listOf(buildHeatGenie(CMD_SHORT_PARAM, SHORT_TARGET_GEAR, 0, clamp(n, lo, hi)))
    }

    override fun cmdTemp(c: Double): List<ByteArray> {
        val (lo, hi) = tempRange()
        val cc = clamp(c, lo, hi)
        val unitF = state.tempUnit == "F"
        val value = if (unitF) cToF(cc) else pyRound(cc)
        return (if (state.mode == "start_stop") emptyList() else cmdMode("temperature")) + listOf(
            buildHeatGenie(CMD_SHORT_PARAM, SHORT_TARGET_TEMP, if (unitF) 1 else 0, value),
        )
    }

    override fun cmdSetting(key: String, value: Int): List<ByteArray> {
        return when (key) {
            "temp_unit" -> listOf(
                buildHeatGenie(CMD_BUTTON, if (value != 0) BTN_UNIT_F else BTN_UNIT_C, nextNonce().mod(255), 0),
            )
            "prime_seconds" -> {                         // sent with the next priming
                primeS = clamp(value, PRIMING_SECONDS, 120)
                state.settings[key] = primeS
                emptyList()
            }
            "startup_temp_diff" -> listOf(
                buildHeatGenie(CMD_SHORT_PARAM, SHORT_TEMP_DIFF, if (state.tempUnit == "F") 1 else 0, value))
            "sync_clock" -> {
                val now = clock.now()                    // the hour's top three bits are the weekday, Monday 0
                listOf(buildHeatGenie(CMD_SHORT_PARAM, SHORT_TIMER_ADJUST, ((now.dayOfWeek.value - 1) shl 5) or now.hour, now.minute))
            }
            else -> super.cmdSetting(key, value)
        }
    }

    override fun readTimers(): ByteArray = readFrame(TIMER_TYPE, 10)

    override fun unanswered(): List<ByteArray> {
        val info = state.info
        return (if ("Firmware" in info) emptyList() else listOf(readFrame(VERSION_TYPE, 15))) +
            (if ("Rated power" in info) emptyList() else listOf(readFrame(PARAM_TYPE, 5))) + super.unanswered()
    }

    override fun cmdTimers(items: List<Timer>): List<ByteArray> {
        val wanted = checkTimers(items)
        val report = timerReport ?: throw IllegalArgumentException("The heater hasn't reported its timers yet.")
        val data = report.copyOfRange(8, report.size - 4)
        wanted.forEachIndexed { i, t ->
            val slot = intArrayOf(if (!t.enabled) 0 else if (t.repeat) 4 else 3, t.on / 60, t.on % 60, t.off / 60, t.off % 60)
            slot.forEachIndexed { j, b -> data[5 * i + j] = b.toByte() }
        }
        val head = byteArrayOf(FRAME_PREFIX.toByte(), (data.size / 4 - 1).toByte(), 0xFF.toByte(), nextNonce().mod(255).toByte())
        val inner = withCrc(data)
        return cmdSetting("sync_clock", 0) +
            listOf(withCrc(head + report.copyOfRange(4, 8) + inner), readTimers())
    }

    private fun withCrc(body: ByteArray): ByteArray {
        val crc = heatGenieCrc16(body)
        return body + byteArrayOf((crc ushr 8).toByte(), crc.toByte())
    }

    fun cmdPrimeSetup(): ByteArray =
        buildHeatGenie(CMD_MANUAL_PUMP, primeS, nextNonce().mod(255), 0)

    fun cmdPrimeStart(): ByteArray =
        buildHeatGenie(CMD_BUTTON, BTN_PUMP_ON, nextNonce().mod(255), 0)

    fun cmdPrimeStop(): ByteArray =
        buildHeatGenie(CMD_BUTTON, BTN_PUMP_OFF, nextNonce().mod(255), 0)

    fun cmdPrimeExit(): ByteArray =
        buildHeatGenie(CMD_BUTTON, BTN_OFF, nextNonce().mod(255), 0)

    override fun cmdPrime(start: Boolean): List<ByteArray> = if (start) {
        listOf(cmdPrimeSetup(), cmdPrimeStart())
    } else {
        listOf(cmdPrimeStop(), cmdPrimeExit())
    }

    private fun difference(): List<SettingSpec> {
        if ("startup_temp_diff" !in state.settings || state.mode != "start_stop") return emptyList()
        val inF = state.tempUnit == "F"
        val (lo, top) = if (inF) 5 to 27 else 3 to 15
        return listOf(SettingSpec("startup_temp_diff", "Restart below target by", "int",
            min = lo, max = top, unit = if (inF) "F" else "C", help = "Used by automatic start / stop."))
    }

    override fun capabilities(): Capabilities = Capabilities(
        modes = listOf("level", "temperature") + (if (startStop) listOf("start_stop") else emptyList()) +
            (if (state.mode != "start_stop") listOf("ventilation") else emptyList()),
        levelRange = (if (state.phase == "ventilation") 2 else 1) to 10,
        levelStep = if (state.phase == "ventilation") 2 else 1,
        tempRange = (if (state.mode == "start_stop") 15 else 10) to 40,
        supportsPriming = state.mode != "start_stop" || state.phase == "priming",
        primeFaults = PRIME_FAULTS,
        timers = if (state.timers != null) TimerSpec(7, perDay = true, once = true) else null,
        settings = listOf(
            SettingSpec("temp_unit", "Temperature unit", "choice", listOf(0 to "\u00B0C", 1 to "\u00B0F")),
            *difference().toTypedArray(),
            SettingSpec("prime_seconds", "Priming time (seconds)", "int", min = PRIMING_SECONDS, max = 120, step = 10,
                help = "How long Prime pump runs. Goes back to 20 when you reconnect."),
            SettingSpec("sync_clock", "Sync heater clock to PC", "action"),
        ),
    )

    // -- parsing -------------------------------------------------------------
    private fun decodeExtra(f: ByteArray) {
        if (f.size != 16 + 4 * f.u(1) || heatGenieCrc16(f) != 0) return
        val regs = f.copyOfRange(8, f.size - 4)
        when (f.u(7)) {
            VERSION_TYPE -> {
                val text = regs.takeWhile { it.toInt() != 0 }.filter { it in 32..126 }.map { it.toInt().toChar() }
                    .joinToString("").trim()
                if (text.isNotEmpty()) state.info["Firmware"] = text
            }
            PARAM_TYPE -> if (regs.size > 4) {
                for ((name, table, at) in listOf(Triple("Rated power", POWERS, 2), Triple("Pump type", PUMP_SIZES, 4),
                    Triple("Battery", BATTERIES, 6))) table.getOrNull(regs.u(4) shr at and 3)?.let { state.info[name] = it }
            }
            TIMER_TYPE -> if (regs.size >= 35) {
                timerReport = f.copyOf()
                state.timers = (0..6).map { i ->
                    val at = 5 * i
                    Timer(regs.u(at) != 0, 1 shl i, (regs.u(at + 1) * 60 + regs.u(at + 2)) % 1440,
                        (regs.u(at + 3) * 60 + regs.u(at + 4)) % 1440, repeat = regs.u(at) !in 1..3)
                }
            }
        }
    }

    override fun parse(frame: ByteArray): Boolean {
        if (frame.size >= 16 && frame.u(0) == FRAME_PREFIX && frame.u(1) <= 15 && frame.u(7) in EXTRA_TYPES) {
            decodeExtra(frame)
            return false
        }
        if (frame.size !in listOf(50, 52) || frame.u(0) != FRAME_PREFIX || frame.u(1) != 9) return false
        val baseLen = 8 + 4 * (frame.u(1) + 1) + 2
        if (baseLen != 50 || frame.u(7) != STATUS_TYPE || !intact(frame)) return false
        decode(frame)
        ask()
        return true
    }

    /**
     * The reply to a button press carries a blank byte in its header, which fails the outer check; the
     * registers have a check of their own, and they are all that is read.
     */
    private fun intact(f: ByteArray): Boolean =
        heatGenieCrc16(f) == 0 || heatGenieCrc16(f.copyOfRange(8, 50)) == 0

    private fun decode(f: ByteArray) {
        val regOff = 8
        val s = state
        val rawState = f.u(regOff + 0) and 0x0F
        s.phaseRaw = rawState
        s.phase = when (rawState) {
            0, 5 -> "standby"
            1 -> "ignition"
            2, 3 -> "running"
            4 -> "cooldown"
            6 -> "fault"
            7 -> "priming"
            8 -> "ventilation"
            else -> "unknown"
        }
        s.powerOn = rawState in setOf(1, 2, 3, 8)
        s.primingRemainingS = if (rawState == 7) f.u16le(regOff + 12) else null

        val flags = f.u(regOff + 1)
        pumpActive = (flags and 0x03) != 0
        fanActive = (flags and 0x04) != 0
        glowPlugActive = (flags and 0x08) != 0
        s.pumpOn = pumpActive
        s.glowOn = glowPlugActive
        val unitF = (flags and 0x10) != 0
        s.tempUnit = if (unitF) "F" else "C"
        s.mode = if (rawState == 8) "ventilation" else RUN_MODES.getOrNull((flags shr 5) and 0x03) ?: "manual"
        if (rawState in 9..10) {      // start / stop mode: chosen, or on and waiting for the room to cool
            s.powerOn = flags and 0x80 != 0
            s.phase = if (s.powerOn == true) "waiting" else "standby"
        }

        s.voltage = pyRound1(f.u16le(regOff + 2) / 10.0)
        val fitted = f.u(regOff + 23) and ALTITUDE_FITTED != 0      // without the sensor these bytes hold a fixed 800
        s.altitude = f.u16le(regOff + 4).takeIf { fitted && it < ALTITUDE_FAULT }
        if (fitted && s.altitude == null) s.info["Altitude sensor"] = "Fault" else s.info.remove("Altitude sensor")
        s.altitudeUnit = "m"
        s.info["Fuel pump"] = "${f.u16le(regOff + 10) / 10.0} Hz"
        s.info["Fan speed"] = "${f.u16le(regOff + 14)} rpm"
        if (rawState != 7) s.info["Glow plug"] = "${f.u16le(regOff + 12) / 10.0} W"
        else s.info.remove("Glow plug")                 // while priming these bytes hold the countdown
        s.cabinTemp = pyRound1(f.s16le(regOff + 6) / 10.0)
        s.caseTemp = pyRound1(f.s16le(regOff + 8) / 10.0)

        val intake = f.s16le(regOff + 16)
        if (intake != UNSUPPORTED_TEMP) s.info["Intake temp"] = "${pyRound1(intake / 10.0)} \u00B0C"
        else s.info.remove("Intake temp")

        val outlet = f.s16le(regOff + 18)
        if (outlet != UNSUPPORTED_TEMP) s.info["Outlet temp"] = "${pyRound1(outlet / 10.0)} \u00B0C"
        else s.info.remove("Outlet temp")

        val rawErr = f.u16le(regOff + 20)
        val errBit = if (rawErr != 0) rawErr and -rawErr else 0
        s.errorCode = errBit
        s.errorText = if (errBit != 0) FaultText.of("HEATGENIE", errBit) else ""
        FAULT_DETAILS[errBit]?.get(f.u(regOff + 28) and 3)?.let { s.errorText += ": $it" }

        s.setLevel = f.u(regOff + 32)
        val rawTarget = f.u(regOff + 33)
        s.setTemp = if (unitF) fToC(rawTarget.toDouble()) else rawTarget.toDouble()
        s.settings = linkedMapOf("temp_unit" to (if (unitF) 1 else 0), "prime_seconds" to primeS)
        startStop = f.u(regOff + 30) == START_STOP_FITTED
        if (s.mode == "start_stop" && !startStop) s.mode = null          // the maker's app calls this a false report
        if (startStop) s.settings["startup_temp_diff"] = f.u(regOff + 31)
    }
}
