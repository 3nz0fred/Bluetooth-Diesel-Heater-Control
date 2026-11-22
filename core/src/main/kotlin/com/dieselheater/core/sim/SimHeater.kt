package com.dieselheater.core.sim

import com.dieselheater.core.model.SystemWallClock
import com.dieselheater.core.model.WallClock
import com.dieselheater.core.model.cToF
import com.dieselheater.core.model.clamp
import com.dieselheater.core.model.fToC
import com.dieselheater.core.model.pyRound
import com.dieselheater.core.protocols.xorPassword
import kotlin.random.Random

const val OUTSIDE_C = 4.0
const val SELF_TEST_S = 4.0
const val IGNITION_S = 15.0
const val COOLDOWN_S = 35.0
private val STEP_CODES = mapOf("standby" to 0, "self_test" to 1, "ignition" to 2, "running" to 3,
    "cooldown" to 4, "ventilation" to 6)
private val SETTING_KEYS = mapOf(11 to "timer_start", 12 to "timer_duration", 13 to "timer_enabled",
    14 to "language", 15 to "temp_unit", 16 to "tank_volume", 17 to "pump_type",
    18 to "auto_start_stop", 19 to "altitude_unit", 20 to "temp_offset", 21 to "backlight")

/** Demo heater: an AA66-encrypted heater with simple thermal physics (synchronous model). */
class SimHeater(
    cabin: Double = 11.5,
    val pin: Int = 1234,
    private val random: Random = Random.Default,
    private val clock: WallClock = SystemWallClock,
) {
    var phase = "standby"; private set
    private var phaseT = 0.0
    var mode = 1; private set                // 1 level, 2 temperature, 3 ventilation
    var setLevel = 5; private set
    var setTemp = 22.0; private set          // degC
    var cabin = cabin; private set
    var case = cabin; private set
    var voltage = 12.8; private set
    var altitude = 120
    var co = 0; private set
    val settings: MutableMap<String, Int> = linkedMapOf(
        "language" to 0, "temp_unit" to 0, "tank_volume" to 4, "pump_type" to 1,
        "altitude_unit" to 0, "auto_start_stop" to 0, "temp_offset" to 0, "backlight" to 80,
        "timer_start" to 0, "timer_duration" to 0, "timer_enabled" to 0,
    )
    private var clockOffsetMin = 0

    // -- commands -----------------------------------------------------------
    @Synchronized
    fun handle(frame: ByteArray): List<ByteArray> {
        if (frame.size != 8 || u(frame, 0) != 0xAA || u(frame, 1) != 0x55) return emptyList()
        var sum = 0
        for (i in 2..6) sum += u(frame, i)
        if (sum % 256 != u(frame, 7)) return emptyList()
        if (u(frame, 2) * 100 + u(frame, 3) != pin) return emptyList()
        val cmd = u(frame, 4)
        val arg = u(frame, 5) or (u(frame, 6) shl 8)
        val signed = if (arg and 0x8000 != 0) arg - 0x10000 else arg
        if (cmd == 1) return listOf(frame())
        if (cmd == 2 && arg == 3) {
            if (phase == "standby") {        // fan only: no fuel, no glow plug
                mode = 3
                enter("ventilation")
            }
        } else if (cmd == 2 && (arg == 1 || arg == 2)) {
            mode = arg
            if (phase == "ventilation") enter("standby")
        } else if (cmd == 3) {
            power(arg != 0)
        } else if (cmd == 4) {
            if (mode == 1) {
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
            if (key != null) settings[key] = if (key == "temp_offset") signed else arg
        }
        return emptyList()
    }

    private fun power(on: Boolean) {
        if (on && (phase == "standby" || phase == "cooldown")) enter("self_test")
        else if (!on && phase in listOf("self_test", "ignition", "running")) enter("cooldown")
        else if (!on && phase == "ventilation") enter("standby")
    }

    private fun enter(p: String) {
        phase = p
        phaseT = 0.0
    }

    // -- physics ------------------------------------------------------------
    @Synchronized
    fun gear(): Int {
        if (mode == 1) return setLevel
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
        else if (phase == "cooldown" && phaseT >= COOLDOWN_S) enter("standby")

        val gear = gear()
        val heat = when (phase) {
            "running" -> 0.012 * gear
            "ignition" -> 0.003
            "cooldown" -> 0.004
            else -> 0.0
        }
        cabin += (heat - 0.004 * (cabin - OUTSIDE_C)) * dt

        val target: Double
        val tau: Double
        if (phase == "running") {
            target = (110 + 10 * gear).toDouble(); tau = 12.0
        } else if (phase == "ignition") {
            target = cabin + 70 * (phaseT / IGNITION_S); tau = 6.0
        } else {
            target = cabin; tau = 14.0
        }
        case += (target - case) * minOf(1.0, dt / tau)

        val sag = if (phase == "ignition") 0.9 else if (phase == "running") 0.03 * gear else 0.0
        voltage = 12.8 - sag + random.nextDouble(-0.04, 0.04)
        co = if (phase == "running") random.nextInt(1, 4) else 0
    }

    // -- status frame -------------------------------------------------------
    @Synchronized
    fun frame(): ByteArray {
        val f = IntArray(48)
        f[0] = 0xAA; f[1] = 0x66
        f[3] = if (phase in listOf("self_test", "ignition", "running", "ventilation")) 1 else 0
        f[5] = STEP_CODES.getValue(phase)
        putBe(f, 6, altitude * 10)
        f[8] = mode
        val unitF = settings["temp_unit"] == 1
        f[9] = if (unitF) cToF(setTemp) else pyRound(setTemp)
        f[10] = if (mode == 1) setLevel else gear()
        putBe(f, 11, pyRound(voltage * 10))
        putBe(f, 13, pyRound(case))
        val (h, m) = clock.hm()
        putBe(f, 19, Math.floorMod(h * 60 + m + clockOffsetMin, 1440))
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
        f[44] = 1
        return xorPassword(ByteArray(48) { f[it].toByte() })
    }

    private fun u(b: ByteArray, i: Int) = b[i].toInt() and 0xFF

    /** Big-endian 16-bit store (low 16 bits, so signed values wrap like struct.pack(">h")). */
    private fun putBe(f: IntArray, i: Int, v: Int) {
        f[i] = (v shr 8) and 0xFF
        f[i + 1] = v and 0xFF
    }
}
