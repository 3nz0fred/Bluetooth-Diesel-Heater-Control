package com.dieselheater.app.ui

import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.model.Capabilities
import com.dieselheater.core.model.HEATER_TANKS
import com.dieselheater.core.model.SettingSpec
import com.dieselheater.core.model.Shown

// What to offer for the connected heater (app.js `updateFanOptInUi`, `free`): nothing it can't do.

/** Everything may be commanded, not just Stop (a fault to clear or a password to enter leaves only that). */
val Snapshot.free: Boolean get() = controllable && stopOnly == null

internal fun Snapshot.canPickTurbo(owner: String?): Boolean =
    owner != null && owner == device?.address && free && programmesSupported

/** A heater this app can read but not control. */
val Snapshot.readingsOnly: Boolean get() = caps?.modes?.isEmpty() == true

internal fun heatingLevels(c: Capabilities?, phase: String?): List<Int> {
    if (c == null || "level" !in c.modes || phase == "ventilation") return emptyList()
    val (low, high) = c.levelRange
    return (low..high step c.levelStep.coerceAtLeast(1)).toList()
}

// Capability depends on the decoder, even when a sample is temporarily absent.
private val ExchangerFamilies = setOf("AA55", "AA55-enc", "AA66", "AA66-enc", "CBFF", "NEO", "ABBA",
    "HCALORY", "HCALORY12", "HCALORY2", "HEATGENIE")
val Snapshot.hasExchanger: Boolean get() = family in ExchangerFamilies

/** The app's own settings that only mean something for some heaters. */
data class AppRows(
    val fanOnly: Boolean, val pin: Boolean, val neoPassword: Boolean, val address: Boolean, val clockSync: Boolean, val programmes: Boolean,
)

/** With no heater connected they can all be prepared; once one is, only its own are shown. */
fun appRows(snap: Snapshot): AppRows {
    val c = snap.caps.takeIf { snap.live } ?: return AppRows(true, true, true, true, true, snap.link == "idle")
    return AppRows(
        fanOnly = c.fanOptIn, pin = c.credential == "pin", neoPassword = c.credential == "password", address = snap.family == "CBFF",
        clockSync = c.settings.any { it.key == "sync_clock" }, programmes = snap.programmesSupported,
    )
}

/** One of the heater's settings on the Settings page; [sub]: it goes with the one above it. */
data class PlacedSetting(val spec: SettingSpec, val sub: Boolean = false)

/** Where each of the heater's own settings goes. The same rules as heater_app/web/sections.js. */
data class SettingSections(
    val main: List<PlacedSetting>, val display: List<PlacedSetting>, val timer: List<PlacedSetting>, val installer: List<PlacedSetting>,
)

// a setting, then the ones that only matter with it
private val Order = listOf("auto_start_stop", "startup_temp_diff", "shutdown_temp_diff", "max_heat", "high_altitude", "altitude_correction",
    "co_shutoff", "co_limit", "temp_offset", "rf433", "prime_seconds")
private val Parent = mapOf("startup_temp_diff" to "auto_start_stop", "shutdown_temp_diff" to "auto_start_stop",
    "altitude_correction" to "high_altitude", "co_limit" to "co_shutoff")
private val NeedsParentOn = setOf("startup_temp_diff", "shutdown_temp_diff", "co_limit")
private val OwnDisplay = setOf("temp_unit", "altitude_unit", "language", "sound", "backlight")
private val DailyTimer = setOf("timer_start", "timer_duration", "timer_enabled")
private val Elsewhere = HEATER_TANKS.keys + setOf("reset_fuel", "sync_clock", "fuel_pump")     // in the fuel card, the clock row and the dashboard

fun settingSections(specs: List<SettingSpec>, settings: Map<String, Int>): SettingSections {
    val keys = specs.map { it.key }.toSet()
    val placed = specs.filter { it.key !in Elsewhere }
        .sortedBy { Order.indexOf(it.key).let { i -> if (i < 0) Order.size else i } }
        .map { PlacedSetting(it, Parent[it.key] in keys) }
        .filterNot { it.sub && it.spec.key in NeedsParentOn && settings[Parent[it.spec.key]] == 0 }     // only while its switch is there to turn on
    val (installer, rest) = placed.partition { it.spec.group == "installer" }
    return SettingSections(
        main = rest.filter { it.spec.key !in OwnDisplay && it.spec.key !in DailyTimer },
        display = rest.filter { it.spec.key in OwnDisplay }, timer = rest.filter { it.spec.key in DailyTimer }, installer = installer,
    )
}

/** The tank sizes the heater itself can be set to, in litres; empty where it has no such setting. */
fun heaterTankSizes(specs: List<SettingSpec>): List<Double> {
    val spec = specs.firstOrNull { it.key in HEATER_TANKS } ?: return emptyList()
    return spec.options.orEmpty().mapNotNull { HEATER_TANKS.getValue(spec.key)[it.first] }
}

private val FanLevel = setOf("AA55", "AA55-enc", "AA66", "AA66-enc", "CBFF", "HEATGENIE", "HCALORY2", "HCALORY12")

/** Whether [mode] has a level to pick on a heater of this [family]. */
fun hasLevel(mode: String?, family: String?): Boolean = mode == "level" || (mode == "ventilation" && family in FanLevel)

/** A timer run time the heater reports when it runs until stopped. */
private const val NO_TIME_LIMIT = 65535

/** The value of a stepped setting, as people read it. */
fun settingText(spec: SettingSpec, value: Int?, shown: Shown = Shown()): String = when {
    value == null -> "--"
    spec.key == "timer_duration" && value == 0 -> "Not set"
    spec.key == "timer_duration" && value == NO_TIME_LIMIT -> "No limit"
    else -> shown.setting(spec, value)
}

/** What a choice shows: the option, or why there is none. Never a choice of its own. */
fun choiceText(spec: SettingSpec, value: Int?, shown: Shown = Shown()): String = when (value) {
    null -> "Not reported yet"
    else -> spec.options.orEmpty().firstOrNull { it.first == value }?.let { shown.text(it.second) } ?: "Other ($value)"
}

/** Why a new PIN can't be sent, or null. */
fun pinProblem(pin: String, again: String): String? = when {
    !Regex("[0-9]{4}").matches(pin) -> "The PIN must be four digits."
    pin != again -> "The two PINs are not the same."
    else -> null
}
