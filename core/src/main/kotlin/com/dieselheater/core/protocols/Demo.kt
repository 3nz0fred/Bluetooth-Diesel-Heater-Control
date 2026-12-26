package com.dieselheater.core.protocols

import com.dieselheater.core.model.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

// The demo heater's protocol: AirHeaterBLE (AA66), plus the features only other heater families have. The extras travel
// beside the AA66 frames as `DM`, a two-byte length and JSON. Only the simulator speaks this: a real heater is never
// given this protocol. The Windows app has the same in protocols/demo.py.

/** What only the demo heater reports. */
@Serializable
internal data class DemoExtras(
    val phase: String? = null,
    val mode: String? = null,
    val priming: Int? = null,
    val remaining: Int? = null,
    val settings: Map<String, Int>,
    val timers: List<Timer>,
    val info: Map<String, String>,
)

/** A command only the demo heater knows. */
@Serializable
internal data class DemoCommand(
    val mode: String? = null,
    val prime: Boolean? = null,
    val set: Map<String, Int> = emptyMap(),
    val timers: List<Timer>? = null,
)

private fun wrap(json: String): ByteArray {
    val body = json.encodeToByteArray()
    return byteArrayOf('D'.code.toByte(), 'M'.code.toByte(), (body.size shr 8).toByte(), body.size.toByte()) + body
}

private fun bodyLength(f: ByteArray): Int? =
    if (f.size < 4 || f[0].toInt() != 'D'.code || f[1].toInt() != 'M'.code) null
    else ((f[2].toInt() and 0xFF) shl 8) or (f[3].toInt() and 0xFF)

private inline fun <reified T> unwrap(f: ByteArray): T? {
    if (bodyLength(f) != f.size - 4) return null
    return try {
        Json.decodeFromString<T>(f.decodeToString(4))
    } catch (e: SerializationException) {
        null
    }
}

internal fun DemoExtras.pack(): ByteArray = wrap(Json.encodeToString(DemoExtras.serializer(), this))
internal fun DemoCommand.pack(): ByteArray = wrap(Json.encodeToString(DemoCommand.serializer(), this))
internal fun demoCommand(f: ByteArray): DemoCommand? = unwrap(f)

private val SETTINGS = listOf(
    SettingSpec("startup_temp_diff", "Restart below target by", "int", min = 2, max = 10, unit = "C"),
    SettingSpec("shutdown_temp_diff", "Stop above target by", "int", min = 2, max = 10, unit = "C"),
    SettingSpec("max_heat", "Maximum heat", "bool", help = "Lets the heater run at its highest output."),
    SettingSpec("high_altitude", "High-altitude mode", "bool", help = "Adjusts fuel/air mix for thin air."),
    SettingSpec("altitude_correction", "Altitude correction", "int", min = -3000, max = 3000, step = 100, unit = "m"),
    SettingSpec("co_shutoff", "Stop when CO is too high", "bool", help = "Not a substitute for a separate CO alarm."),
    SettingSpec("co_limit", "CO limit (ppm)", "int", min = 50, max = 900, step = 10),
    SettingSpec("rf433", "433 MHz remote", "bool"),
    SettingSpec("sound", "Voice prompts", "bool"),
)

class DemoProtocol(pin: Int = 1234, clock: WallClock = SystemWallClock) : AaProtocol(pin = pin, clock = clock) {
    private var more: DemoExtras? = null

    override fun statusRequest(): ByteArray =
        build(CMD_STATUS, if (more != null) 1 else 2, pin)                // 2: send the extras even if they are unchanged

    // -- commands ---------------------------------------------------------
    override fun cmdMode(mode: String): List<ByteArray> {
        if (mode == "start_stop" || mode == "cleaning") {
            if (state.mode != mode) needStandby(if (mode == "start_stop") "Automatic start / stop" else "Clean-out")
            return listOf(DemoCommand(mode = mode).pack())
        }
        require(state.phase !in setOf("cleaning", "waiting") && !(state.mode == "start_stop" && state.powerOn == true)) {
            "Press Stop first, then choose another mode."
        }
        return super.cmdMode(mode)
    }

    override fun cmdTemp(c: Double): List<ByteArray> =
        if (state.mode == "start_stop") listOf(build(CMD_VALUE, stepTarget("temperature", c), pin)) else super.cmdTemp(c)

    override fun cmdSetting(key: String, value: Int): List<ByteArray> =
        if (key == "reset_fuel" || SETTINGS.any { it.key == key }) listOf(DemoCommand(set = mapOf(key to value)).pack())
        else super.cmdSetting(key, value)

    override fun cmdPrime(start: Boolean): List<ByteArray> {
        if (start) needStandby("Fuel pump priming")
        return listOf(DemoCommand(prime = start).pack())
    }

    override fun cmdTimers(items: List<Timer>): List<ByteArray> {
        val wanted = checkTimers(items)
        val (lo, hi) = tempRange().let { if (state.tempUnit == "F") cToF(it.first.toDouble()) to cToF(it.second.toDouble()) else it }
        for (t in wanted) {
            val top = when (t.mode) { "temperature" -> lo to hi; "level" -> levelRange(); else -> continue }
            require(t.value!! in top.first..top.second) {
                "The timer's ${if (t.mode == "temperature") "target" else "level"} must be between ${top.first} and ${top.second}."
            }
        }
        return cmdSetting("sync_clock", 0) + DemoCommand(timers = wanted).pack()
    }

    override fun capabilities(): Capabilities {
        val c = super.capabilities()
        val (sync, own) = c.settings.filter { !it.key.startsWith("timer_") }.partition { it.key == "sync_clock" }
        return c.copy(
            modes = listOf("level", "temperature", "ventilation", "boost", "start_stop", "cleaning"),
            settings = own + SETTINGS.filter { s -> s.key in state.settings && own.none { it.key == s.key } } +
                SettingSpec("reset_fuel", "Heater's fuel level", "action", button = "Set to full",
                    help = "Tells the heater its tank has just been filled.") + sync,
            supportsPriming = true, credential = "", pinChange = "", fanOptIn = false,
            timers = if (state.timers == null) null else TimerSpec(10, chooseDays = true, modes = listOf("level", "temperature")),
        )
    }

    // -- parsing ----------------------------------------------------------
    override fun frameLength(head: ByteArray): Int? = bodyLength(head)?.plus(4) ?: super.frameLength(head)

    override fun parse(frame: ByteArray): Boolean {
        unwrap<DemoExtras>(frame)?.let {
            more = it
            return false                                                   // shown with the status that follows it
        }
        if (!super.parse(frame)) return false
        val m = more ?: return true
        val s = state
        m.phase?.let { s.phase = it }
        m.mode?.let { s.mode = it }
        s.primingRemainingS = m.priming
        s.remainingMin = m.remaining
        s.settings.putAll(m.settings)
        s.info.putAll(m.info)
        s.pumpOn = m.info["Fuel pump"] != "0.0 Hz"
        s.glowOn = m.info["Glow plug"] != "0.0 W"
        s.timers = m.timers
        return true
    }
}
