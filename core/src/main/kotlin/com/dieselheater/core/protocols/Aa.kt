package com.dieselheater.core.protocols

import com.dieselheater.core.model.*

private val KEY = "password".encodeToByteArray()

const val CMD_STATUS = 1
const val CMD_MODE = 2
const val CMD_POWER = 3
const val CMD_VALUE = 4
const val CMD_CLOCK = 10
const val CMD_TIMER_START = 11
const val CMD_TIMER_RUN = 12
const val CMD_TIMER_EN = 13

private val SETTING_CMDS = mapOf(
    "language" to 14, "temp_unit" to 15, "tank_volume" to 16, "pump_type" to 17,
    "auto_start_stop" to 18, "altitude_unit" to 19, "temp_offset" to 20, "backlight" to 21,
    "timer_start" to CMD_TIMER_START, "timer_duration" to CMD_TIMER_RUN,
    "timer_enabled" to CMD_TIMER_EN,
)

/** The backlight comes in two scales; the heater's own value tells which. 0 means it has none. */
private val BACKLIGHT_PERCENT = listOf(255 to "Off") + ((1..10) + (20..100 step 10)).map { it to "$it" }
private val BACKLIGHT_STEPS = listOf(200 to "Off") + (1..8).map { 200 + it to "$it" }
private val BACKLIGHTS = (BACKLIGHT_PERCENT + BACKLIGHT_STEPS).map { it.first }.toSet()
private val STEPS = mapOf(0 to "standby", 1 to "self_test", 2 to "ignition", 3 to "running",
    4 to "cooldown", 6 to "ventilation")
private val MODES = mapOf(0 to "manual", 1 to "level", 2 to "temperature", 3 to "ventilation")
private const val TIMER_SETTLE_S = 10.0   // how long a timer value just sent counts over what the status shows
private val MODE_CODES = mapOf("level" to 1, "temperature" to 2, "ventilation" to 3, "boost" to 4)

fun build(cmd: Int, arg: Int, pin: Int = 1234): ByteArray {
    val p = IntArray(8)
    p[0] = 0xAA
    p[1] = 0x55
    p[2] = pin.floorDiv(100).mod(256)
    p[3] = pin.mod(100)
    p[4] = cmd.mod(256)
    p[5] = arg.mod(256)
    p[6] = arg.floorDiv(256).mod(256)
    p[7] = (p[2] + p[3] + p[4] + p[5] + p[6]) % 256
    return ByteArray(8) { p[it].toByte() }
}

fun xorPassword(data: ByteArray): ByteArray =
    ByteArray(data.size) { (data[it].toInt() xor KEY[it % 8].toInt()).toByte() }

private fun ByteArray.u(i: Int): Int = this[i].toInt() and 0xFF
private fun ByteArray.u16le(i: Int): Int = u(i) or (u(i + 1) shl 8)
private fun ByteArray.u16be(i: Int): Int = (u(i) shl 8) or u(i + 1)
private fun ByteArray.s16le(i: Int): Int = u16le(i).toShort().toInt()
private fun ByteArray.s16be(i: Int): Int = u16be(i).toShort().toInt()

/** What the clock reading can be called: a running clock, one counted on from our own sync, or only the time it was set to. */
val CLOCK_NAMES = listOf("Heater clock", "Heater clock (est.)", "Clock last set")

const val PAIRING = "First put the heater's own controller in Bluetooth pairing mode (see its manual)."

open class AaProtocol(
    override var pin: Int = 1234,
    private val clock: WallClock = SystemWallClock,
    var allowVentilation: Boolean = false,
    private val mono: Mono = SystemMono,
    private val wall: () -> Double = { System.currentTimeMillis() / 1000.0 },
) : Protocol() {
    override val serviceUuid: String = uuid16(0xFFE0)
    var encrypted = false
    private var mainboard: Int? = null
    private var maxLevel = 10
    private var clockSeen: Pair<Int, Double>? = null          // minutes, and when they last changed
    private var clockStuck = false
    private var clockSent: Pair<Int, Double>? = null          // the last sync sent: minutes, and when
    private val timerSent = mutableMapOf<String, Pair<Int, Double>>()   // timer values sent: minutes, and when

    init {
        family = "AA"
        writeUuid = uuid16(0xFFE1)
        notifyUuid = uuid16(0xFFE1)
    }

    private fun ventSupported(): Boolean =
        allowVentilation || mainboard in VENT_BOARDS || state.mode == "ventilation"

    private fun b(cmd: Int, arg: Int = 0): ByteArray = build(cmd, arg, pin)

    override fun statusRequest(): ByteArray = b(CMD_STATUS)

    /** In pairing mode the heater takes the PIN of the next request as its own; it answers only its own PIN. */
    override fun tryPin(pin: Int): List<ByteArray> {
        pinAnswer = null
        return listOf(build(CMD_STATUS, 0, pin))
    }

    override fun cmdPower(on: Boolean): List<ByteArray> = listOf(b(CMD_POWER, if (on) 1 else 0))

    override fun cmdMode(mode: String): List<ByteArray> {
        val code = MODE_CODES[mode] ?: throw IllegalArgumentException("Unsupported mode $mode")
        if (mode == "ventilation" && !ventSupported()) {
            throw IllegalArgumentException(
                "This heater doesn't offer fan-only mode. " +
                    "You can try it via Settings \u2192 Try fan-only on this heater.")
        }
        if (mode == "boost") {
            require(mainboard == MAX_HEAT_BOARD) { "This heater doesn't offer Max Heat." }
            require(state.powerOn == true) { "Start the heater before switching to Max Heat." }
        }
        return listOf(b(CMD_MODE, code))
    }

    // CMD_VALUE means "level" or "target" depending on the heater's current mode,
    // so always restate the mode first rather than trusting the last poll.
    override fun cmdLevel(n: Int): List<ByteArray> {
        val (lo, hi) = levelRange()
        val mode = if (state.mode == "ventilation") "ventilation" else "level"
        return cmdMode(mode) + listOf(b(CMD_VALUE, clamp(n, lo, hi)))
    }

    override fun cmdTemp(c: Double): List<ByteArray> {
        val (lo, hi) = tempRange()
        val cc = clamp(c, lo, hi)
        val value = if (state.tempUnit == "F") cToF(cc) else pyRound(cc)
        return cmdMode("temperature") + listOf(b(CMD_VALUE, value))
    }

    override fun cmdSetting(key: String, value: Int): List<ByteArray> {
        if (key == "sync_clock") {
            val (h, m) = clock.hm()
            clockSent = 60 * h + m to wall()
            return listOf(b(CMD_CLOCK, 60 * h + m))
        }
        if (key == "rf433") return listOf(b(17, if (value != 0) 21 else 20))
        var v = value
        if (key == "temp_offset") v = clamp(v, -9, 9)
        if (key == "timer_start" || key == "timer_duration") return cmdTimer(key, value)
        if (key == "timer_enabled" && value != 0) return cmdSetting("sync_clock", 0) + b(CMD_TIMER_EN, 1)
        val cmd = SETTING_CMDS[key] ?: return super.cmdSetting(key, value)
        return listOf(b(cmd, v))
    }

    /**
     * The maker's app sets the clock on opening its timer page and never sends a start time without the run
     * time after it. A value the heater hasn't reported (plain frames) is left out rather than made up.
     */
    private fun cmdTimer(key: String, value: Int): List<ByteArray> {
        val now = mono.now()
        timerSent[key] = value to now
        return cmdSetting("sync_clock", 0) + listOf("timer_start", "timer_duration").mapNotNull { k ->
            val shown = state.settings[k]
            // for a while a status may still show the old one
            val v = timerSent[k]?.takeIf { shown == null || now - it.second < TIMER_SETTLE_S }?.first ?: shown
            v?.let { b(SETTING_CMDS.getValue(k), it) }
        }
    }

    override fun capabilities(): Capabilities {
        var s = listOf(
            SettingSpec("temp_unit", "Temperature unit", "choice", TEMP_UNITS),
            SettingSpec("altitude_unit", "Altitude unit", "choice", ALT_UNITS),
            SettingSpec("language", "Voice / display language", "choice", LANGUAGES),
            SettingSpec("tank_volume", "Fuel tank volume", "choice", TANKS),
            SettingSpec("pump_type", "Fuel pump type", "choice", PUMPS, help = "Must match the pump that is fitted.", group = "installer", confirm = FITTED),
            SettingSpec("temp_offset", "Temperature sensor offset", "int", min = -9, max = 9, unit = "C",
                help = "Calibrates the room-temperature reading."),
            SettingSpec("auto_start_stop", "Auto start / stop", "bool",
                help = "Heater stops when the room is warm and restarts when it cools."),
            SettingSpec("backlight", "Display backlight", "choice",
                if ((state.settings["backlight"] ?: 0) in 200..208) BACKLIGHT_STEPS else BACKLIGHT_PERCENT,
                experimental = true),
            SettingSpec("rf433", "433 MHz remote", "bool", experimental = true),
            SettingSpec("timer_start", "Timer start time", "time", min = 0, max = 1439,
                experimental = true, help = "Every day at this time. Changing it also sets the heater's clock."),
            SettingSpec("timer_duration", "Timer run time (minutes)", "int",
                min = 0, max = 600, step = 30, experimental = true,
                help = "Set one: with 0 some heaters never start, and others run until you stop them."),
            SettingSpec("timer_enabled", "Timer enabled", "bool", experimental = true,
                help = if (state.settings["timer_duration"] == 0) "No run time is set, so this heater may never start. Set one first."
                    else "When on, the heater starts by itself at the timer time, even if nobody is around."),
            SettingSpec("sync_clock", "Sync heater clock to PC", "action",
                help = if (clockStuck) "This heater only reports when its clock was last set, not its running time." else ""),
        )
        // the older heaters report no settings, and the maker's app offers none; these report theirs: hide the rest.
        // Auto start / stop goes with the thermostat.
        s = if (!encrypted) emptyList()
        else s.filter { (it.kind == "action" || it.key in state.settings) && (it.key != "auto_start_stop" || state.mode == "temperature") }
        val modes = listOf("level", "temperature") + (if (ventSupported()) listOf("ventilation") else emptyList()) +
            (if (mainboard == MAX_HEAT_BOARD) listOf("boost") else emptyList())
        return Capabilities(modes = modes, levelRange = 1 to maxLevel, settings = s, credential = "pin", pinChange = PAIRING,
            fanOptIn = encrypted && mainboard !in VENT_BOARDS)
    }

    /**
     * 48 for an encrypted frame (header AA55/AA66 XOR "pa"). Plain AA55/AA66 frames (18 or 20
     * bytes) return null on purpose: the parser accepts a 20-byte AA55 frame, so a guessed 18
     * could cut a real frame in two; plain frames always fit one 20-byte notification, so the
     * reassembler passes them through whole. Unknown or too-short heads also return null.
     */
    override fun frameLength(head: ByteArray): Int? {
        if (head.size < 2) return null
        if (head.u(0) == (0xAA xor KEY[0].toInt()) && (head.u(1) xor KEY[1].toInt()) in listOf(0x55, 0x66)) {
            return 48
        }
        return null
    }

    override fun startsFrame(chunk: ByteArray): Boolean = frameLength(chunk) != null

    // -- parsing ----------------------------------------------------------
    override fun parse(frame: ByteArray): Boolean {
        try {
            if (frame.size == 48 && (frame.u(0) xor KEY[0].toInt()) == 0xAA &&
                (frame.u(1) xor KEY[1].toInt()) in listOf(0x55, 0x66)
            ) {
                return parseEncrypted(xorPassword(frame))
            }
            if (frame.size in listOf(18, 20) && frame.u(0) == 0xAA && frame.u(1) in listOf(0x55, 0x66)) {
                return parsePlain(frame)
            }
        } catch (e: IndexOutOfBoundsException) {
            return false
        }
        return false
    }

    private fun common(runState: Int, step: Int, mode: Int) {
        val s = state
        pinAnswer = true
        s.powerOn = runState != 0
        s.phaseRaw = step
        s.phase = STEPS[step] ?: "unknown"
        s.mode = MODES[mode] ?: "manual"
    }

    private fun setError(table: String, code: Int) {
        state.errorCode = code
        state.errorText = FaultText.of(table, code)
    }

    /** The top two bits name the family of the code: 0 the usual list, 1 JW. */
    private fun setAa66Error(raw: Int) {
        val table = when (raw shr 6) { 0 -> "AA66"; 1 -> "JW"; else -> "?" }
        val code = raw and 0x3F
        if (table == "JW" && code == 33) {
            state.errorCode = 0
            state.errorText = FaultText.entry("JW", 0) ?: ""
        } else {
            setError(table, code)
        }
    }

    private fun parsePlain(f: ByteArray): Boolean {
        val aa66 = f.u(1) == 0x66
        if (aa66 && f.size < 20) return false
        family = if (aa66) "AA66" else "AA55"
        val s = state
        val mode = f.u(8)
        common(f.u(3), f.u(5), mode)
        s.altitude = f.u(6) or (f.u(7) shl 8)
        if (mode == 1) {
            s.setLevel = f.u(9)
        } else {
            s.setLevel = f.u(10) + 1
            if (mode == 2) s.setTemp = f.u(9).toDouble()
        }
        s.voltage = pyRound1(f.u16le(11) / 10.0)
        val case = f.s16le(13)
        s.caseTemp = if (aa66 && case > 350) case / 10.0 else case.toDouble()
        s.cabinTemp = f.s16le(15).toDouble()
        if (aa66) setAa66Error(f.u(17)) else setError("AA55", f.u(4))
        return true
    }

    /**
     * What to call the time the heater sent, and what to show. A board that only repeats the time it was last set to
     * does keep time: if this app set it, count on from there.
     */
    private fun readClock(minutes: Int): Pair<String, Int> {
        val synced = clockSent?.first == minutes
        if (synced) {
            clockSet = clockSent
            clockSent = null
        }
        trackClock(minutes, synced)
        val since = clockSet?.takeIf { it.first == minutes }?.let { wall() - it.second } ?: -1.0
        if (since >= CLOCK_STUCK_S) clockStuck = true
        return when {
            !clockStuck -> "Heater clock" to minutes
            since >= 0 -> "Heater clock (est.)" to ((minutes + (since / 60).toLong()) % 1440).toInt()
            else -> "Clock last set" to minutes
        }
    }

    /**
     * Notices a clock that never moves. Once stuck, only a one-minute tick counts as running
     * again: a sync also changes the value, once.
     */
    private fun trackClock(minutes: Int, synced: Boolean) {
        val now = mono.now()
        val (last, since) = clockSeen ?: run { clockSeen = minutes to now; return }
        if (minutes != last) {
            clockSeen = minutes to now
            if ((minutes - last).mod(1440) == 1 && !synced) {
                clockStuck = false
                clockSet = null
            }
        } else if (now - since >= CLOCK_STUCK_S) {
            clockStuck = true
        }
    }

    private fun parseEncrypted(f: ByteArray): Boolean {
        // A set temperature, level and supply voltage of zero can't all be true: a blank
        // frame would otherwise read as "switched off" and end a running programme.
        if (f.u(9) == 0 && f.u(10) == 0 && f.u(11) == 0 && f.u(12) == 0) return false
        val aa66 = f.u(1) == 0x66
        encrypted = true
        family = if (aa66) "AA66-enc" else "AA55-enc"
        val s = state
        common(f.u(3), f.u(5), f.u(8))
        if (f.u(8) == 4) s.mode = "boost"
        if (f.u(3) == 3) s.phase = "waiting"       // "Standby" in the maker's app, which counts the heater as on
        if (f.u(3) == 2 && f.u(5) != 0 && f.u(5) != 4) s.phase = "fault" // already off or cooling stays that way
        maxLevel = if (f.u(44) == 6) 5 else if (f.u(17) == 0xF0) 4 else 10
        s.altitude = pyRound(f.u16be(6) / 10.0)
        val unitF = f.u(27) and 0x0F == 1          // a high nibble of F: the heater has this unit only
        s.tempUnit = if (unitF) "F" else "C"
        s.setTemp = if (unitF) fToC(clamp(f.u(9), 40, 99).toDouble()) else clamp(f.u(9), 8, 36).toDouble()
        s.setLevel = clamp(f.u(10), 1, 10)
        s.voltage = pyRound1(f.u16be(11) / 10.0)
        // some boards measure neither in standby and send 0 for both
        s.caseTemp = f.s16be(13).toDouble().takeUnless { it == 0.0 && s.voltage == 0.0 }
        s.cabinTemp = pyRound1(f.s16be(32) / 10.0)
        s.altitudeUnit = when (f.u(30) and 0x0F) { 0 -> "m"; 1 -> "ft"; else -> null }
        val pump = f.u(29)
        val st = linkedMapOf(
            "language" to f.u(26), "temp_unit" to f.u(27), "tank_volume" to f.u(28),
            "altitude_unit" to f.u(30), "auto_start_stop" to f.u(31),
            "temp_offset" to f[34].toInt(), "backlight" to f.u(36),
            "timer_enabled" to f.u(25),
        )
        if (pump == 20 || pump == 21) st["rf433"] = pump - 20 else st["pump_type"] = pump
        // 0xFF marks a setting this heater doesn't have
        s.settings = st.filterValues { it != 255 }.toMutableMap()
        for (key in listOf("temp_unit", "altitude_unit", "language")) { // fixed: reported, but not a choice
            if ((s.settings[key] ?: 0) shr 4 == 0x0F) s.settings.remove(key)
        }
        // 20/21: Bluetooth off/on, not a tank
        if ((s.settings["tank_volume"] ?: 0) > 10) s.settings.remove("tank_volume")
        if (f.u(36) in BACKLIGHTS) s.settings["backlight"] = f.u(36) else s.settings.remove("backlight")
        if ("timer_enabled" in s.settings) {                    // two-byte minutes: 255 is a real value (04:15)
            f.u16be(21).let { if (it < 1440) s.settings["timer_start"] = it }
            s.settings["timer_duration"] = f.u16be(23)          // 65535: no time limit
        }
        val clk = f.u16be(19)
        val clock = if (clk < 1440) readClock(clk) else null
        clock?.let { (name, m) -> s.info[name] = "${(m / 60).toString().padStart(2, '0')}:${(m % 60).toString().padStart(2, '0')}" }
        for (name in CLOCK_NAMES) if (name != clock?.first) s.info.remove(name)
        s.coPpm = if (f.u(37) == 1) f.u16be(38).toDouble() else null
        val part = (f.u(40).toLong() or (f.u(41).toLong() shl 8) or (f.u(42).toLong() shl 16) or
            (f.u(43).toLong() shl 24))
        if (part != 0L) s.info["Part number"] = part.toString(16).uppercase().padStart(8, '0')
        val mb = f.u(44)
        mainboard = mb
        s.info["Mainboard version"] = mb.toString()
        if (aa66 && mb != 6) setAa66Error(f.u(35))
        else setError(if (mb == 6) "TWX" else "AA55", if (aa66) f.u(35) else f.u(4))
        return true
    }

    companion object {
        /** Mainboard versions the reference implementation enables fan-only on. */
        val VENT_BOARDS = setOf(3, 4, 5)
        const val MAX_HEAT_BOARD = 5
        /** A running clock moves every minute; some boards only repeat the time it was last set to. */
        const val CLOCK_STUCK_S = 90.0
    }
}
