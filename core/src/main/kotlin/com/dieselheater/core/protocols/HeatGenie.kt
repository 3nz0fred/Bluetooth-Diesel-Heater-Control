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
private const val STATUS_TYPE = 0xF2
private const val CMD_BUTTON = 0x61
private const val CMD_MANUAL_PUMP = 0x62
private const val CMD_AUTO_UPDATE = 0x65
private const val CMD_SHORT_PARAM = 0x66

private const val BTN_ON = 1
private const val BTN_OFF = 2
private const val BTN_UNIT_C = 8
private const val BTN_UNIT_F = 10
private const val BTN_PUMP_ON = 11
private const val BTN_PUMP_OFF = 12
private const val PRIMING_SECONDS = 20

private const val SHORT_RUN_MODE = 0
private const val SHORT_TARGET_TEMP = 1
private const val SHORT_TARGET_GEAR = 2
private const val SHORT_TIMER_ADJUST = 3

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

private fun defaultNonce(): () -> Int {
    var n = 0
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

    init {
        family = "HEATGENIE"
        writeUuid = ""
        notifyUuid = ""
    }

    override val minHeadLength: Int = 8

    override fun isPartialHead(head: ByteArray): Boolean =
        head.size in 1 until minHeadLength && head.u(0) == FRAME_PREFIX &&
            (head.size < 2 || head.u(1) == 9 || head.u(1) == 0)

    override fun frameLength(head: ByteArray): Int? {
        if (head.size < 8 || head.u(0) != FRAME_PREFIX) return null
        if (head.u(1) == 0 && head.u(2) in 0x40..0x4F && heatGenieCrc16(head, 8) == 0) return 8
        if (head.u(1) != 9 || head.u(7) != STATUS_TYPE) return null
        if (head.size >= 50 && heatGenieCrc16(head, 50) == 0) return 50
        return 52
    }

    override fun statusRequest(): ByteArray = buildHeatGenie(CMD_AUTO_UPDATE, 2, 20, 30)

    // -- control -------------------------------------------------------------
    override fun cmdPower(on: Boolean): List<ByteArray> =
        listOf(buildHeatGenie(CMD_BUTTON, if (on) BTN_ON else BTN_OFF, nextNonce().mod(255), 0))

    override fun cmdMode(mode: String): List<ByteArray> {
        val code = when (mode) {
            "temperature" -> 0
            "level" -> 1
            else -> throw IllegalArgumentException("Unsupported mode $mode")
        }
        return listOf(buildHeatGenie(CMD_SHORT_PARAM, SHORT_RUN_MODE, 0, code))
    }

    override fun cmdLevel(n: Int): List<ByteArray> {
        val (lo, hi) = levelRange()
        return cmdMode("level") + listOf(buildHeatGenie(CMD_SHORT_PARAM, SHORT_TARGET_GEAR, 0, clamp(n, lo, hi)))
    }

    override fun cmdTemp(c: Double): List<ByteArray> {
        val (lo, hi) = tempRange()
        val cc = clamp(c, lo, hi)
        val unitF = state.tempUnit == "F"
        val value = if (unitF) cToF(cc) else pyRound(cc)
        return cmdMode("temperature") + listOf(
            buildHeatGenie(CMD_SHORT_PARAM, SHORT_TARGET_TEMP, if (unitF) 1 else 0, value),
        )
    }

    override fun cmdSetting(key: String, value: Int): List<ByteArray> {
        return when (key) {
            "temp_unit" -> listOf(
                buildHeatGenie(CMD_BUTTON, if (value != 0) BTN_UNIT_F else BTN_UNIT_C, nextNonce().mod(255), 0),
            )
            "sync_clock" -> {
                val now = clock.now()                    // the hour's top three bits are the weekday, Monday 0
                listOf(buildHeatGenie(CMD_SHORT_PARAM, SHORT_TIMER_ADJUST, ((now.dayOfWeek.value - 1) shl 5) or now.hour, now.minute))
            }
            else -> super.cmdSetting(key, value)
        }
    }

    fun cmdPrimeSetup(): ByteArray =
        buildHeatGenie(CMD_MANUAL_PUMP, PRIMING_SECONDS, nextNonce().mod(255), 0)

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

    override fun capabilities(): Capabilities = Capabilities(
        modes = listOf("level", "temperature"),
        levelRange = 1 to 10,
        tempRange = 8 to 36,
        supportsPriming = true,
        settings = listOf(
            SettingSpec("temp_unit", "Temperature unit", "choice", listOf(0 to "\u00B0C", 1 to "\u00B0F")),
            SettingSpec("sync_clock", "Sync heater clock", "action"),
        ),
    )

    // -- parsing -------------------------------------------------------------
    override fun parse(frame: ByteArray): Boolean {
        if (frame.size !in listOf(50, 52) || frame.u(0) != FRAME_PREFIX || frame.u(1) != 9) return false
        val baseLen = 8 + 4 * (frame.u(1) + 1) + 2
        if (baseLen != 50 || frame.u(7) != STATUS_TYPE || !intact(frame)) return false
        decode(frame)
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
            0, 5, 9 -> "standby"
            1 -> "ignition"
            2, 3 -> "running"
            4 -> "cooldown"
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
        val unitF = (flags and 0x10) != 0
        s.tempUnit = if (unitF) "F" else "C"
        s.mode = when ((flags shr 5) and 0x03) {
            0 -> "temperature"
            1 -> "level"
            else -> "manual"
        }

        s.voltage = pyRound1(f.u16le(regOff + 2) / 10.0)
        s.altitude = f.u16le(regOff + 4)
        s.altitudeUnit = "m"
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

        s.setLevel = f.u(regOff + 32)
        val rawTarget = f.u(regOff + 33)
        s.setTemp = if (unitF) fToC(rawTarget.toDouble()) else rawTarget.toDouble()
        s.settings = linkedMapOf("temp_unit" to if (unitF) 1 else 0)
    }
}
