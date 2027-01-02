package com.dieselheater.app.ui

import com.dieselheater.core.model.Timer
import com.dieselheater.core.model.TimerSpec

/** The rules of the timer card (web/timers.js). A timer starts the heater with nobody there, so nothing is guessed. */
val DAY_NAMES = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

fun blankTimer(spec: TimerSpec) = Timer(days = if (spec.chooseDays) 0 else 127, minutes = if (spec.runTime) 0 else null)

/** What the card starts from: the heater's list, a week of "off" when it never reports one, or null: not known yet. */
fun startingTimers(spec: TimerSpec, reported: List<Timer>?): List<Timer>? =
    reported ?: if (spec.reported) null else List(spec.count) { blankTimer(spec) }

fun timerName(spec: TimerSpec, i: Int): String =
    if (spec.perDay) DAY_NAMES[i] else if (spec.count == 1) "Every day" else "Timer ${i + 1}"

/** Why the list can't be sent yet, or null. The controller checks again before sending. */
fun timerProblem(spec: TimerSpec, items: List<Timer>, family: String? = null): String? {
    items.forEachIndexed { i, t ->
        val why = when {
            !t.enabled -> null
            !spec.runTime && t.on == t.off -> "the start and stop times must differ."
            family == "HCALORY2" && !spec.runTime && t.on > t.off -> "the stop time must be later on the same day."
            spec.modes.isNotEmpty() && t.mode == null -> "choose what the heater should do."
            spec.modes.isNotEmpty() && t.value == null -> "set a level or target."
            else -> null
        }
        if (why != null) return "${timerName(spec, i)}: $why"
    }
    return null
}

/** A time of day, rounded to the steps the heater can hold. */
fun toStep(minute: Int, step: Int): Int = (Math.round(minute.toDouble() / step).toInt() * step).coerceAtMost((1439 / step) * step)

/** Timers being edited, for one heater: [address] keeps them from ever being sent to another. */
data class TimerDraft(val address: String?, val items: List<Timer>, val dirty: Boolean)
