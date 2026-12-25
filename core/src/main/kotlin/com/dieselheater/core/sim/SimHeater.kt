package com.dieselheater.core.sim

import com.dieselheater.core.model.SystemWallClock
import com.dieselheater.core.model.WallClock
import com.dieselheater.core.model.cToF
import com.dieselheater.core.model.clamp
import com.dieselheater.core.model.fToC
import com.dieselheater.core.model.pyRound
import com.dieselheater.core.model.Timer
import com.dieselheater.core.protocols.DemoCommand
import com.dieselheater.core.protocols.DemoExtras
import com.dieselheater.core.protocols.demoCommand
import com.dieselheater.core.protocols.pack
import com.dieselheater.core.protocols.xorPassword
import java.util.Locale
import kotlin.random.Random

const val OUTSIDE_C = 4.0
const val SELF_TEST_S = 4.0
const val IGNITION_S = 15.0
const val PREHEAT_S = 7.0              // of the ignition: the glow plug alone, before the pump starts
const val COOLDOWN_S = 35.0
const val CLEANING_S = 60.0
const val PRIMING_S = 60.0
private val STEP_CODES = mapOf("standby" to 0, "self_test" to 1, "ignition" to 2, "running" to 3,
    "cooldown" to 4, "ventilation" to 6, "cleaning" to 3, "waiting" to 0, "priming" to 0)
private val ON_PHASES = setOf("self_test", "ignition", "running", "ventilation", "cleaning", "waiting")
private val FAN_RPM = mapOf("self_test" to 1500, "ignition" to 2000, "cooldown" to 3200, "cleaning" to 4800)
private val PUMP_HZ = mapOf("ignition" to 1.2, "cleaning" to 5.0, "priming" to 5.0)
private fun one(v: Double) = String.format(Locale.ROOT, "%.1f", v)
private val SETTING_KEYS = mapOf(11 to "timer_start", 12 to "timer_duration", 13 to "timer_enabled",
    14 to "language", 15 to "temp_unit", 16 to "tank_volume", 17 to "pump_type",
    18 to "auto_start_stop", 19 to "altitude_unit", 20 to "temp_offset", 21 to "backlight", 22 to "gear_comp")

/** Demo heater: an AA66-encrypted heater with simple thermal physics, and the features only other families have (Demo.kt). */
class SimHeater(
    cabin: Double = 11.5,
    val pin: Int = 1234,
    private val random: Random = Random.Default,
    private val clock: WallClock = SystemWallClock,
) {
    var phase = "standby"; private set
    private var phaseT = 0.0
    var mode = 1; private set                // 1 level, 2 temperature, 3 ventilation, 4 boost
    private var extraMode: String? = null    // start_stop or cleaning
    var setLevel = 5; private set
    var setTemp = 22.0; private set          // degC
    var cabin = cabin; internal set
    var case = cabin; private set
    var voltage = 12.8; private set
    var altitude = 120
    var co = 0; private set
    val settings: MutableMap<String, Int> = linkedMapOf(
        "language" to 0, "temp_unit" to 0, "tank_volume" to 4, "pump_type" to 1,
        "altitude_unit" to 0, "auto_start_stop" to 0, "temp_offset" to 0, "backlight" to 80,
        "timer_start" to 0, "timer_duration" to 0, "timer_enabled" to 0, "gear_comp" to 241,
    )
    private val extras: MutableMap<String, Int> = linkedMapOf(
        "startup_temp_diff" to 3, "shutdown_temp_diff" to 3, "max_heat" to 0, "high_altitude" to 0,
        "altitude_correction" to 0, "co_shutoff" to 1, "co_limit" to 200, "rf433" to 0, "sound" to 1, "wifi" to 0,
    )
    private var timers = listOf(
        Timer(days = 0b0011111, on = 390, off = 450, mode = "temperature", value = 20),
        Timer(days = 0b1100000, on = 480, off = 600, mode = "level", value = 6),
    )
    private var fuelUsed = 12.4
    private var fuelLevel = 82.0
    private var runS = 212 * 3600.0
    private var ignitions = 318
    private var minute: Pair<Int, Int>? = null      // the last minute the timers were checked
    private var timerOff: Int? = null               // when the timer that started this run ends it
    private var resting = false                     // stopped by itself; lights again when the room cools
    private var sent: DemoExtras? = null            // the extras last sent
    private var clockOffsetMin = 0

    // -- commands -----------------------------------------------------------
    @Synchronized
    fun handle(frame: ByteArray): List<ByteArray> {
        demoCommand(frame)?.let {
            extra(it)
            return emptyList()
        }
        if (frame.size != 8 || u(frame, 0) != 0xAA || u(frame, 1) != 0x55) return emptyList()
        var sum = 0
        for (i in 2..6) sum += u(frame, i)
        if (sum % 256 != u(frame, 7)) return emptyList()
        if (u(frame, 2) * 100 + u(frame, 3) != pin) return emptyList()
        val cmd = u(frame, 4)
        val arg = u(frame, 5) or (u(frame, 6) shl 8)
        val signed = if (arg and 0x8000 != 0) arg - 0x10000 else arg
        if (cmd == 1) {
            val more = if (arg != 0) report() else null
            if (more == null || (more == sent && arg == 1)) return listOf(frame())
            sent = more
            return listOf(more.pack(), frame())
        }
        if (cmd == 2 && arg == 3) {
            if (phase == "standby") {        // fan only: no fuel, no glow plug
                mode = 3
                extraMode = null
                enter("ventilation")
            }
        } else if (cmd == 2 && arg == 4) {
            if (phase in listOf("self_test", "ignition", "running")) {
                mode = 4
                extraMode = null
            }
        } else if (cmd == 2 && (arg == 1 || arg == 2)) {
            mode = arg
            extraMode = null
            if (phase == "ventilation") enter("standby")
        } else if (cmd == 3) {
            power(arg != 0)
        } else if (cmd == 4) {
            if (mode != 2) {
                setLevel = clamp(arg, 1, 10)
            } else {
                val c = if (settings["temp_unit"] == 1) fToC(arg.toDouble()) else arg.toDouble()
                setTemp = clamp(c, 8, 36)
            }
        } else if (cmd == 10) {
            val (h, m) = clock.hm()
            clockOffsetMin = arg - (h * 60 + m)
        } else {
            val key = SETTING_KEYS[cmd]
            if (key == "temp_unit" && arg != settings[key]) timers = timers.map {
                if (it.mode != "temperature") it
                else it.copy(value = it.value?.let { v -> if (arg != 0) cToF(v.toDouble()) else pyRound(fToC(v.toDouble())) })
            }
            if (key != null) settings[key] = if (key == "temp_offset") signed else arg
        }
        return emptyList()
    }

    /** A command only the demo heater knows. */
    private fun extra(m: DemoCommand) {
        if (m.mode != null && phase == "standby") {
            if (mode != 2) mode = 1
            extraMode = m.mode
            if (m.mode == "start_stop") mode = 2 else enter("cleaning")
        }
        if (m.prime == true && phase == "standby") enter("priming")
        else if (m.prime == false && phase == "priming") enter("standby")
        for ((key, value) in m.set) {
            if (key == "reset_fuel") fuelLevel = 100.0 else if (key in extras) extras[key] = value
        }
        m.timers?.let { timers = it }
    }

    private fun automatic() = extraMode == "start_stop" || (mode == 2 && settings["auto_start_stop"] == 1)

    /** Weekday (Monday 0) and minutes after midnight, by the heater's own clock. */
    private fun heaterClock(): Pair<Int, Int> {
        val now = clock.now()
        val total = now.hour * 60 + now.minute + clockOffsetMin
        return (now.dayOfWeek.value - 1 + total.floorDiv(1440)).mod(7) to total.mod(1440)
    }

    /** Start and stop by the heater's own clock, as each minute begins. */
    private fun checkTimers() {
        val now = heaterClock()
        val last = minute
        minute = now
        if (last == null || last == now) return
        if (now.second == timerOff) power(false)
        timers.forEachIndexed { i, t ->
            if (!t.enabled || t.on != now.second || (t.days != 0 && (t.days shr now.first) and 1 == 0)) return@forEachIndexed
            if (t.days == 0) timers = timers.toMutableList().also { it[i] = t.copy(enabled = false) }     // just once
            if (phase != "standby") return@forEachIndexed
            extraMode = null
            val value = t.value ?: return@forEachIndexed
            if (t.mode == "temperature") {
                mode = 2
                setTemp = if (settings["temp_unit"] == 1) fToC(value.toDouble()) else value.toDouble()
            } else {
                mode = 1
                setLevel = value
            }
            power(true)
            timerOff = t.off
        }
    }

    private fun power(on: Boolean) {
        timerOff = null
        resting = false
        if (on && (phase == "standby" || phase == "cooldown")) enter("self_test")
        else if (!on && phase in listOf("self_test", "ignition", "running", "cleaning")) enter("cooldown")
        else if (!on && phase in listOf("ventilation", "waiting", "priming")) enter("standby")
    }

    private fun enter(p: String) {
        if (p == "cooldown") {
            if (mode == 4) mode = 1
            if (extraMode == "cleaning") extraMode = null
        }
        if (p == "ignition") ignitions += 1
        phase = p
        phaseT = 0.0
    }

    // -- physics ------------------------------------------------------------
    @Synchronized
    fun gear(): Int {
        if (mode == 4 || phase == "cleaning") return 10
        if (mode != 2) return setLevel
        return clamp(pyRound(2 + (setTemp - cabin) * 1.5), 1, 10)
    }

    @Synchronized
    fun advance(seconds: Double) {
        var left = seconds
        while (left > 0) {
            val dt = minOf(0.5, left)
            left -= dt
            step(dt)
        }
    }

    private fun step(dt: Double) {
        phaseT += dt
        if (phase == "self_test" && phaseT >= SELF_TEST_S) enter("ignition")
        else if (phase == "ignition" && phaseT >= IGNITION_S) enter("running")
        else if (phase == "running" && automatic() && cabin >= setTemp + extras.getValue("shutdown_temp_diff")) {
            enter("cooldown")
            resting = true
        } else if (phase == "cooldown" && phaseT >= COOLDOWN_S) enter(if (resting && automatic()) "waiting" else "standby")
        else if (phase == "waiting" && cabin <= setTemp - extras.getValue("startup_temp_diff")) enter("self_test")
        else if (phase == "cleaning" && phaseT >= CLEANING_S) enter("cooldown")
        else if (phase == "priming" && phaseT >= PRIMING_S) enter("standby")
        checkTimers()

        val gear = gear()
        val burning = phase == "running" || phase == "cleaning"
        val heat = (if (extras["max_heat"] == 1) 1.2 else 1.0) * when (phase) {
            "running", "cleaning" -> 0.012 * gear
            "ignition" -> 0.003
            "cooldown" -> 0.004
            else -> 0.0
        }
        cabin += (heat - 0.004 * (cabin - OUTSIDE_C)) * dt

        if (burning) {
            val litres = 0.08 * gear * dt / 3600
            fuelUsed += litres
            fuelLevel = maxOf(0.0, fuelLevel - litres * 5)                 // a 20 L tank
            runS += dt
        }

        val target: Double
        val tau: Double
        if (burning) {
            target = (110 + 10 * gear).toDouble(); tau = 12.0
        } else if (phase == "ignition") {
            target = cabin + 70 * (phaseT / IGNITION_S); tau = 6.0
        } else {
            target = cabin; tau = 14.0
        }
        case += (target - case) * minOf(1.0, dt / tau)

        val sag = if (phase == "ignition") 0.9 else if (burning) 0.03 * gear else 0.0
        voltage = 12.8 - sag + random.nextDouble(-0.04, 0.04)
        co = if (burning) random.nextInt(1, 4) else 0
    }

    // -- what only the demo heater reports ----------------------------------
    private fun report(): DemoExtras {
        val gear = gear()
        val rpm = if (phase == "running" || phase == "ventilation") 1800 + 280 * gear else FAN_RPM[phase] ?: 0
        val pump = if (phase == "running") 0.8 + 0.42 * gear else if (phase == "ignition" && phaseT < PREHEAT_S) 0.0 else PUMP_HZ[phase] ?: 0.0
        val minutes = (runS / 60).toInt()
        return DemoExtras(
            phase = phase.takeIf { it in setOf("cleaning", "waiting", "priming") },
            mode = extraMode,
            priming = if (phase == "priming") maxOf(0, pyRound(PRIMING_S - phaseT)) else null,
            remaining = timerOff?.let { (it - heaterClock().second).mod(1440) },
            settings = extras.toMap(),
            timers = timers,
            info = linkedMapOf(
                "Fan speed" to "$rpm rpm", "Fuel pump" to "${one(pump)} Hz",
                "Glow plug" to if (phase == "ignition") "95.0 W" else "0.0 W",
                "Intake temp" to "${one(cabin)} °C",
                "Outlet temp" to "${one(cabin + 0.45 * (case - cabin))} °C",
                "Fuel level" to "${pyRound(fuelLevel)} %", "Fuel used" to String.format(Locale.ROOT, "%.2f L", fuelUsed),
                "Heater run time" to "${minutes / 60} h ${minutes % 60} min", "Ignitions" to "$ignitions",
                "Firmware" to "2.1.0", "Serial number" to "DEMO-0001", "Rated power" to "8 kW", "Fuel type" to "Diesel",
            ),
        )
    }

    // -- status frame -------------------------------------------------------
    @Synchronized
    fun frame(): ByteArray {
        val f = IntArray(48)
        f[0] = 0xAA; f[1] = 0x66
        f[3] = if (phase in ON_PHASES) 1 else 0
        f[5] = STEP_CODES.getValue(phase)
        putBe(f, 6, (altitude + extras.getValue("altitude_correction")).coerceIn(0, 6000) * 10)
        f[8] = mode
        val unitF = settings["temp_unit"] == 1
        f[9] = if (unitF) cToF(setTemp) else pyRound(setTemp)
        f[10] = if (mode != 2) setLevel else gear()
        putBe(f, 11, pyRound(voltage * 10))
        putBe(f, 13, pyRound(case))
        f[15] = settings.getValue("gear_comp")
        putBe(f, 19, heaterClock().second)
        val st = settings
        putBe(f, 21, st.getValue("timer_start"))
        putBe(f, 23, st.getValue("timer_duration"))
        f[25] = st.getValue("timer_enabled")
        f[26] = st.getValue("language"); f[27] = st.getValue("temp_unit")
        f[28] = st.getValue("tank_volume"); f[29] = st.getValue("pump_type")
        f[30] = st.getValue("altitude_unit"); f[31] = st.getValue("auto_start_stop")
        val cabinShown = cabin + st.getValue("temp_offset")
        putBe(f, 32, pyRound(cabinShown * 10))
        f[34] = st.getValue("temp_offset") and 0xFF
        f[36] = st.getValue("backlight")
        f[37] = 1
        putBe(f, 38, co)
        val ver = 0x0008A322                 // little-endian u32 at 40..43
        f[40] = ver and 0xFF; f[41] = (ver shr 8) and 0xFF
        f[42] = (ver shr 16) and 0xFF; f[43] = (ver shr 24) and 0xFF
        f[44] = 5                            // a board with Max Heat
        return xorPassword(ByteArray(48) { f[it].toByte() })
    }

    private fun u(b: ByteArray, i: Int) = b[i].toInt() and 0xFF

    /** Big-endian 16-bit store (low 16 bits, so signed values wrap like struct.pack(">h")). */
    private fun putBe(f: IntArray, i: Int, v: Int) {
        f[i] = (v shr 8) and 0xFF
        f[i + 1] = v and 0xFF
    }
}
