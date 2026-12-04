package com.dieselheater.app.ui

import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.model.HeaterState

/**
 * A change the user asked for that the heater has not reported yet (Windows `S.pending`): the UI shows it as
 * pending, never as done, until the heater's own status carries the value. [value] is a Boolean (power),
 * String (mode), Int (level, setting) or Double (target, degrees C).
 */
data class PendingChange(val value: Any, val atMs: Long, val label: String)

/** `PENDING_TIMEOUT_MS` of app.js: a change the heater never reports is dropped, with a message, after this. */
const val PENDING_TIMEOUT_MS = 9_000L

private val OFF_PHASES = setOf("cooldown", "standby", "off", "priming", "shutting_down")

/** Heating (or starting) as far as the user is concerned: a heater in cool-down is "off" (app.js `isOn`). */
fun isOn(s: HeaterState?): Boolean = s != null && s.powerOn == true && s.phase !in OFF_PHASES

/** app.js `confirmed`: has the heater's status reached the pending value? */
fun pendingConfirmed(key: String, p: PendingChange, s: HeaterState): Boolean = when {
    key == "power" -> isOn(s) == p.value
    key == "prime" -> (s.phase == "priming") == p.value
    key == "mode" -> s.mode == p.value
    key == "temp" -> s.setTemp?.let { Math.abs(it - (p.value as Double)) < 0.6 } ?: false
    key == "level" -> s.setLevel == p.value
    key.startsWith("set:") -> s.settings[key.removePrefix("set:")] == p.value
    else -> false
}

class SettleResult(val confirmed: Set<String>, val expired: List<Pair<String, PendingChange>>)

/** app.js `settlePending`: which pending changes the heater has confirmed, and which timed out. */
fun settle(pending: Map<String, PendingChange>, state: HeaterState?, nowMs: Long): SettleResult {
    if (state == null) return SettleResult(emptySet(), emptyList())
    val done = LinkedHashSet<String>()
    val late = ArrayList<Pair<String, PendingChange>>()
    for ((key, p) in pending) {
        if (pendingConfirmed(key, p, state)) done += key
        else if (nowMs - p.atMs > PENDING_TIMEOUT_MS) late += key to p
    }
    return SettleResult(done, late)
}

/**
 * The question to ask before a user Disconnect that would abandon an ending still owed to a heater that is out
 * of range (a programme's end, a stop, or a pending exit), or null when disconnecting loses nothing. While the
 * link is up the ending can still be sent, so nothing is asked.
 */
fun disconnectWarning(s: Snapshot): String? {
    val p = s.program
    val owed = p?.program != null || p?.finishing != null || p?.emergency == "sending" || s.exitPending
    if (!owed || (s.link != "reconnecting" && !s.exitPending)) return null
    val what = when {
        p?.emergency == "sending" -> "The emergency stop hasn't reached the heater yet — it keeps running until the app reconnects."
        p?.program == "turbo" -> "Turbo's end hasn't reached the heater yet — it stays at full power until the app reconnects."
        p?.program == "burn_off" -> "The burn-off's end hasn't reached the heater yet — it stays at full power until the app reconnects."
        p?.program == "shutdown" || p?.finishing == "stop" -> "The stop hasn't reached the heater yet — it keeps running until the app reconnects."
        p?.finishing != null -> "Putting your setting back hasn't reached the heater yet — it stays as it is until the app reconnects."
        else -> "The app still has something to send to the heater — it stays as it is until the app reconnects."
    }
    return "$what Disconnect anyway?"
}
