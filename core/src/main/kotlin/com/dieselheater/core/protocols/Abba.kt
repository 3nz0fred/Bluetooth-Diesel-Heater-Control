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
private const val THRESHOLDS = 0xDC          // queries; 0xDA and 0xED write them
private const val TIMERS = 0xEC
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

private fun summed(vararg body: Int): ByteArray =
    ByteArray(body.size + 1) { (if (it < body.size) body[it] else body.sum()).toByte() }

/** A heater whose start and stop are the same button. */
abstract class ToggleProtocol(private val mono: Mono) : Protocol() {
    override val togglePower: Boolean get() = true
    protected abstract val powerFrame: ByteArray
    private var toggleExpect: Boolean? = null
    private var toggleAt = 0.0
    private var toggleSent = false
    private var toggleRead = 0.0      // when the heater last said it had not changed yet

    /**
     * The last press is unanswered. That stays so until a reading taken well after it says nothing changed: with no
     * readings the press may have worked, and another one would undo it.
     */
    override val toggleWaiting: Boolean
        get() = toggleExpect != null &&
            (mono.now() - toggleAt < TOGGLE_CONFIRM_S || toggleRead < toggleAt + TOGGLE_CONFIRM_S / 2)

    override fun cmdPower(on: Boolean): List<ByteArray> {
        // Power is a toggle on this protocol: only send it when we know the
        // current state, and never stack a second toggle on an unconfirmed one.
        val current = state.powerOn
            ?: throw IllegalArgumentException(
                "The heater's power state is unknown, so a toggle could do the opposite.")
        if (current == on) return emptyList()
        if (toggleWaiting) {
            throw IllegalArgumentException("Still waiting for the heater to confirm the last start/stop.")
        }
        toggleExpect = on
        toggleAt = mono.now()
        toggleSent = false
        return listOf(powerFrame)
    }

    override fun noteSending(frame: ByteArray) {
        if (!isPowerFrame(frame)) return
        toggleSent = true
        toggleAt = mono.now()
    }

    protected open fun isPowerFrame(frame: ByteArray): Boolean = frame.contentEquals(powerFrame)

    override fun commandsCancelled() {
        if (!toggleSent) toggleExpect = null        // it never left: nothing to wait for
    }

    protected fun toggleSeen() {
        if (toggleExpect == null) return
        if (state.powerOn == toggleExpect) toggleExpect = null else toggleRead = mono.now()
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
    private var thresholds: Triple<Int, Int, Int>? = null       // start below, stop above, unit
    private var unit: Int? = null
    private var maxLevel = 10      // some models stop lower: learnt when a step up has no effect

    init {
        family = "ABBA"
        writeUuid = uuid16(0xFFF2)
        notifyUuid = uuid16(0xFFF1)
    }

    override fun statusRequest(): ByteArray = buildAbba(0xCC, 0)

    /**
     * Status frames are AB BA 11 CC ... (21 bytes). Byte 2 is the payload length (0x11), so three
     * bytes are enough. The threshold and timer replies are recognised by their fourth. Anything else (including our own BA AB command echo) returns null.
     */
    override fun frameLength(head: ByteArray): Int? {
        if (head.size >= 3 && head.u(0) == 0xAB && head.u(1) == 0xBA && head.u(2) == 0x11) return 21
        if (head.size >= 4 && head.u(0) == 0xAB && head.u(1) == 0xBA && head.u(3) in setOf(THRESHOLDS, TIMERS)) return head.u(2) + 4
        return null
    }

    /** A1 is the heat button. Fan only is ended with its own button, as in the maker's app. */
    override fun cmdPower(on: Boolean): List<ByteArray> {
        val frames = super.cmdPower(on)
        return if (frames.isNotEmpty() && state.phase == "ventilation") listOf(buildAbba(0xBB, VENT)) else frames
    }

    override fun isPowerFrame(frame: ByteArray): Boolean = super.isPowerFrame(frame) ||
        (state.phase == "ventilation" && frame.contentEquals(buildAbba(0xBB, VENT)))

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
            return listOf(summed(0xBA, 0xAB, 0x05, 0xEA, now.hour, now.minute, now.second, now.dayOfWeek.value % 7))
        }
        if (key == "startup_temp_diff" || key == "shutdown_temp_diff") {
            val (start, stop, unit) = thresholds
                ?: throw IllegalArgumentException("The heater hasn't reported its start and stop differences yet.")
            val first = key == "startup_temp_diff"
            return listOf(summed(0xBA, 0xAB, 0x04, 0xDA, if (first) value else start, if (first) stop else value, unit),
                buildAbba(THRESHOLDS))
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

    override fun readTimers(): ByteArray = buildAbba(TIMERS)

    override fun unanswered(): List<ByteArray> =
        (if (thresholds == null) listOf(buildAbba(THRESHOLDS)) else emptyList()) + super.unanswered()

    override fun cmdTimers(items: List<Timer>): List<ByteArray> {
        val slots = checkTimers(items).map { t ->
            intArrayOf(t.on / 60, t.on % 60, t.off / 60, t.off % 60,
                (if (t.enabled) 0x10 else 0) or (if (t.repeat) 1 else 0))
        }
        val week = (slots.drop(6) + slots.take(6)).flatMap { it.toList() }          // the heater's week starts on Sunday
        return cmdSetting("sync_clock", 0) + listOf(summed(0xBA, 0xAB, 0x24, 0xED, *week.toIntArray()), readTimers())
    }

    private fun differences(): List<SettingSpec> {
        val inF = (thresholds ?: return emptyList()).third == 1
        val (lo, hi) = if (inF) 5 to 18 else 3 to 10
        val unit = if (inF) "F" else "C"
        return listOf(SettingSpec("startup_temp_diff", "Restart below target by", "int", min = lo, max = hi, unit = unit),
            SettingSpec("shutdown_temp_diff", "Stop above target by", "int", min = lo, max = hi, unit = unit))
    }

    override fun capabilities(): Capabilities = Capabilities(
        timers = if (state.timers != null) TimerSpec(7, perDay = true, once = true) else null,
        modes = listOf("level", "temperature", "ventilation"), levelRange = 1 to maxLevel, absoluteLevel = false,
        tempRange = 5 to 40,          // a real controller answers a target of 4 with 5
        settings = listOfNotNull(
            SettingSpec("temp_unit", "Temperature unit", "choice", TEMP_UNITS),
            SettingSpec("altitude_unit", "Altitude unit", "choice", ALT_UNITS),
            SettingSpec("auto_start_stop", "Auto start / stop", "bool",
                help = "Heater stops when the room is warm and restarts when it cools."),
            *differences().toTypedArray(),
            SettingSpec("high_altitude", "High-altitude mode", "bool",
                help = "Adjusts fuel/air mix for thin air."),
            SettingSpec("sync_clock", "Sync heater clock to PC", "action"),
        ))

    private fun decodeExtra(f: ByteArray) {
        if (f.size != f.u(2) + 4 || (0 until f.size - 1).sumOf { f.u(it) } and 0xFF != f.u(f.size - 1)) return
        if (f.u(3) == THRESHOLDS && f.size == 8) {
            thresholds = Triple(f.u(4), f.u(5), f.u(6))
            noteThresholds()
        } else if (f.u(3) == TIMERS && f.size == 40) {
            state.timers = (0..6).map { day ->
                val at = 4 + 5 * ((day + 1) % 7)
                Timer(f.u(at + 4) shr 4 != 0, 1 shl day, (f.u(at) * 60 + f.u(at + 1)) % 1440,
                    (f.u(at + 2) * 60 + f.u(at + 3)) % 1440, repeat = f.u(at + 4) and 0x0F == 1)
            }
        }
    }

    private fun noteThresholds() {
        thresholds?.let { (start, stop, _) ->
            state.settings["startup_temp_diff"] = start
            state.settings["shutdown_temp_diff"] = stop
        }
    }

    override fun parse(frame: ByteArray): Boolean {
        if (frame.size >= 8 && frame.u(0) == 0xAB && frame.u(1) == 0xBA && frame.u(3) in setOf(THRESHOLDS, TIMERS)) {
            decodeExtra(frame)
            return false
        }
        if (frame.size < 21 || frame.u(0) != 0xAB || frame.u(1) != 0xBA || frame.u(2) != 0x11 ||
            frame.u(3) != 0xCC) return false
        try {
            decode(frame)
        } catch (e: IndexOutOfBoundsException) {
            return false
        }
        ask()
        return true
    }

    private fun decode(f: ByteArray) {
        val s = state
        val status = f.u(4)
        s.phaseRaw = status
        s.phase = ABBA_PHASES[status] ?: "unknown"
        val paused = status == 6 && f.u(8) == 1      // "pause" in the maker's app: resting, and it lights by itself
        if (paused) s.phase = "waiting"
        s.powerOn = status == 1 || status == 4 || paused
        toggleSeen()
        val unitF = f.u(10) == 1
        s.tempUnit = if (unitF) "F" else "C"
        if (unit != null && unit != f.u(10) && thresholds != null) {
            thresholds = null                          // they were in the other unit
            queue(buildAbba(THRESHOLDS))
        }
        unit = f.u(10)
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
        s.caseTemp = ((f.u(12) shl 8) or f.u(13)).toDouble().let { if (unitF) fToC(it) else it }
        s.altitudeUnit = if (f.u(14) == 1) "ft" else "m"
        s.altitude = (f.u(16) shl 8) or f.u(17)
        s.settings = linkedMapOf(
            "auto_start_stop" to f.u(8), "temp_unit" to f.u(10),
            "altitude_unit" to f.u(14), "high_altitude" to f.u(15))
        noteThresholds()
    }
}
