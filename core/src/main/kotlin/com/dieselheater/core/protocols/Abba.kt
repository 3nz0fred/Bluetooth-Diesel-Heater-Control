package com.dieselheater.core.protocols

import com.dieselheater.core.model.*

/*
 * HeaterCC / AirHeaterCC "ABBA" protocol.
 * FFF0 service, NOTIFY = FFF1, WRITE = FFF2. Most controls are toggles or steps,
 * so commands are computed from the last reported state.
 */

private const val POWER = 0xA1
private const val UP = 0xA2
private const val DOWN = 0xA3
private const val VENT = 0xA4
private const val HIGH_ALT = 0xA5
private const val AUTO = 0xA6
private const val UNIT_C = 0xA7
private const val UNIT_F = 0xA8
private const val ALT_M = 0xA9
private const val ALT_FT = 0xAA
private const val MODE_TEMP = 0xAD
private const val MODE_LEVEL = 0xAC
private val ABBA_PHASES = mapOf(0 to "off", 1 to "running", 2 to "cooldown", 4 to "ventilation", 6 to "standby")
private val MODE_KEYS = mapOf("level" to MODE_LEVEL, "temperature" to MODE_TEMP, "ventilation" to VENT)

private fun ByteArray.u(i: Int): Int = this[i].toInt() and 0xFF

fun buildAbba(op: Int, arg: Int = 0, unit: Int = 0): ByteArray {
    val p = IntArray(8)
    p[0] = 0xBA; p[1] = 0xAB; p[2] = 0x04
    p[3] = op and 0xFF
    p[4] = arg and 0xFF
    p[6] = unit
    p[7] = (p[0] + p[1] + p[2] + p[3] + p[4] + p[5] + p[6]) and 0xFF
    return ByteArray(8) { p[it].toByte() }
}

/** A heater whose start and stop are the same button. */
abstract class ToggleProtocol(private val mono: Mono) : Protocol() {
    override val togglePower: Boolean get() = true
    protected abstract val powerFrame: ByteArray
    private var toggleExpect: Boolean? = null
    private var toggleAt = 0.0
    private var toggleSent = false

    override fun cmdPower(on: Boolean): List<ByteArray> {
        // Power is a toggle on this protocol: only send it when we know the
        // current state, and never stack a second toggle on an unconfirmed one.
        val current = state.powerOn
            ?: throw IllegalArgumentException(
                "The heater's power state is unknown, so a toggle could do the opposite.")
        if (current == on) return emptyList()
        if (toggleExpect != null && mono.now() - toggleAt < TOGGLE_CONFIRM_S) {
            throw IllegalArgumentException("Still waiting for the heater to confirm the last start/stop.")
        }
        toggleExpect = on
        toggleAt = mono.now()
        toggleSent = false
        return listOf(powerFrame)
    }

    override fun noteSending(frame: ByteArray) {
        if (!frame.contentEquals(powerFrame)) return
        toggleSent = true
        toggleAt = mono.now()
    }

    override fun commandsCancelled() {
        if (!toggleSent) toggleExpect = null        // it never left: nothing to wait for
    }

    protected fun toggleSeen() {
        if (toggleExpect != null && state.powerOn == toggleExpect) toggleExpect = null
    }

    companion object {
        const val TOGGLE_CONFIRM_S = 6.0
    }
}

class AbbaProtocol(
    mono: Mono = SystemMono,
    private val clock: WallClock = SystemWallClock,
) : ToggleProtocol(mono) {
    override val serviceUuid: String = uuid16(0xFFF0)
    override val stepped: Set<String> = setOf("level")
    override val powerFrame: ByteArray = buildAbba(0xBB, POWER)
    private var maxLevel = 10      // some models stop lower: learnt when a step up has no effect

    init {
        family = "ABBA"
        writeUuid = uuid16(0xFFF2)
        notifyUuid = uuid16(0xFFF1)
    }

    override fun statusRequest(): ByteArray = buildAbba(0xCC, 0)

    /**
     * Status frames are AB BA 11 CC ... (21 bytes). Byte 2 is the payload length (0x11), so three
     * bytes are enough. Anything else (including our own BA AB command echo) returns null.
     */
    override fun frameLength(head: ByteArray): Int? {
        if (head.size >= 3 && head.u(0) == 0xAB && head.u(1) == 0xBA && head.u(2) == 0x11) return 21
        return null
    }

    override fun stepValue(kind: String): Int? =
        state.setLevel?.takeIf { kind == "level" && state.mode == "level" && it != 0 }     // 0: switched off

    override fun cmdStep(kind: String, up: Boolean): ByteArray = buildAbba(0xBB, if (up) UP else DOWN)

    override fun noteStepLimit(kind: String, value: Int) {
        maxLevel = clamp(value, 1, 10)
    }

    override fun cmdMode(mode: String): List<ByteArray> {
        val key = MODE_KEYS[mode] ?: throw IllegalArgumentException("Unsupported mode $mode")
        if (state.mode == mode) return emptyList()
        return listOf(buildAbba(0xBB, key))
    }

    override fun cmdLevel(n: Int): List<ByteArray> {
        val (lo, hi) = levelRange()
        val target = clamp(n, lo, hi)
        val frames = cmdMode("level")
        val current = clamp(state.setLevel?.takeIf { it != 0 } ?: lo, lo, hi)
        val step = if (target > current) UP else DOWN
        return frames + List(kotlin.math.abs(target - current)) { buildAbba(0xBB, step) }
    }

    override fun cmdTemp(c: Double): List<ByteArray> {
        val (lo, hi) = tempRange()
        val cc = clamp(c, lo, hi)
        val unitF = state.tempUnit == "F"
        return cmdMode("temperature") + listOf(buildAbba(0xDB, if (unitF) cToF(cc) else pyRound(cc), if (unitF) 1 else 0))
    }

    override fun cmdSetting(key: String, value: Int): List<ByteArray> {
        val st = state.settings
        if (key == "sync_clock") {
            val now = clock.now()                                       // Sunday is 0
            val p = intArrayOf(0xBA, 0xAB, 0x05, 0xEA, now.hour, now.minute, now.second, now.dayOfWeek.value % 7)
            return listOf(ByteArray(9) { (if (it < 8) p[it] else p.sum()).toByte() })
        }
        if (key == "temp_unit") return listOf(buildAbba(0xBB, if (value != 0) UNIT_F else UNIT_C))
        if (key == "altitude_unit") return listOf(buildAbba(0xBB, if (value != 0) ALT_FT else ALT_M))
        val toggles = mapOf("auto_start_stop" to AUTO, "high_altitude" to HIGH_ALT)
        val code = toggles[key]
        if (code != null) {
            val cur = st[key]
            if (cur != null && (cur != 0) == (value != 0)) return emptyList()
            return listOf(buildAbba(0xBB, code))
        }
        return super.cmdSetting(key, value)
    }

    override fun capabilities(): Capabilities = Capabilities(
        modes = listOf("level", "temperature", "ventilation"), levelRange = 1 to maxLevel, absoluteLevel = false,
        settings = listOf(
            SettingSpec("temp_unit", "Temperature unit", "choice", TEMP_UNITS),
            SettingSpec("altitude_unit", "Altitude unit", "choice", ALT_UNITS),
            SettingSpec("auto_start_stop", "Auto start / stop", "bool",
                help = "Heater stops when the room is warm and restarts when it cools."),
            SettingSpec("high_altitude", "High-altitude mode", "bool",
                help = "Adjusts fuel/air mix for thin air."),
            SettingSpec("sync_clock", "Sync heater clock to PC", "action"),
        ))

    override fun parse(frame: ByteArray): Boolean {
        if (frame.size < 21 || frame.u(0) != 0xAB || frame.u(1) != 0xBA || frame.u(2) != 0x11 ||
            frame.u(3) != 0xCC) return false
        try {
            decode(frame)
        } catch (e: IndexOutOfBoundsException) {
            return false
        }
        return true
    }

    private fun decode(f: ByteArray) {
        val s = state
        val status = f.u(4)
        s.phaseRaw = status
        s.phase = ABBA_PHASES[status] ?: "unknown"
        s.powerOn = status == 1 || status == 4
        toggleSeen()
        val unitF = f.u(10) == 1
        s.tempUnit = if (unitF) "F" else "C"
        if (f.u(5) == 0xFF) {
            s.errorCode = f.u(6)
            s.errorText = FaultText.of("ABBA", f.u(6))
        } else {
            s.errorCode = 0
            s.errorText = ""
            if (f.u(5) == 0) {
                s.mode = "level"
                s.setLevel = f.u(6)
                if (f.u(6) > maxLevel) maxLevel = 10
            } else if (f.u(5) == 1) {
                s.mode = "temperature"
                s.setTemp = if (unitF) fToC(f.u(6).toDouble()) else f.u(6).toDouble()
            }
        }
        if (status == 4) { // fan-only is a phase on this protocol; the mode byte doesn't show it
            s.mode = "ventilation"
        } else if (s.mode == "ventilation") {
            s.mode = null // fan-only has ended; the real mode comes with the next valid mode byte
        }
        s.voltage = f.u(9).toDouble()
        s.cabinTemp = if (unitF) fToC((f.u(11) - 22).toDouble()) else (f.u(11) - 30).toDouble()
        s.caseTemp = ((f.u(12) shl 8) or f.u(13)).toDouble()
        s.altitudeUnit = if (f.u(14) == 1) "ft" else "m"
        s.altitude = (f.u(16) shl 8) or f.u(17)
        s.settings = linkedMapOf(
            "auto_start_stop" to f.u(8), "temp_unit" to f.u(10),
            "altitude_unit" to f.u(14), "high_altitude" to f.u(15))
    }
}
