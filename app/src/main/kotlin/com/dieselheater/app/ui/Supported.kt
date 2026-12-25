package com.dieselheater.app.ui

import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.model.SettingSpec
import com.dieselheater.core.model.Shown

// What to offer for the connected heater (app.js `updateFanOptInUi`, `free`): nothing it can't do.

/** Everything may be commanded, not just Stop (a fault to clear or a password to enter leaves only that). */
val Snapshot.free: Boolean get() = controllable && stopOnly == null

/** A heater this app can read but not control. */
val Snapshot.readingsOnly: Boolean get() = caps?.modes?.isEmpty() == true

/** The app's own settings that only mean something for some heaters. */
data class AppRows(
    val fanOnly: Boolean, val pin: Boolean, val neoPassword: Boolean, val address: Boolean, val clockSync: Boolean, val programmes: Boolean,
)

/** With no heater connected they can all be prepared; once one is, only its own are shown. */
fun appRows(snap: Snapshot): AppRows {
    val c = snap.caps.takeIf { snap.live } ?: return AppRows(true, true, true, true, true, true)
    return AppRows(
        fanOnly = c.fanOptIn, pin = c.credential == "pin", neoPassword = c.credential == "password", address = snap.family == "CBFF",
        clockSync = c.settings.any { it.key == "sync_clock" }, programmes = c.modes.isNotEmpty(),
    )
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
