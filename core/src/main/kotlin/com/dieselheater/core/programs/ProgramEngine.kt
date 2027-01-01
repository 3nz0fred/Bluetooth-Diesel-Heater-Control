package com.dieselheater.core.programs

import com.dieselheater.core.config.AppConfigView
import com.dieselheater.core.model.HeaterState
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

/*
 * Timed heater programmes: turbo, burn-off, shutdown sequence, emergency stop (port of programs.py).
 *
 * Pure logic: the controller feeds it each parsed status (`tick`) and user requests, and executes
 * the returned actions through its normal command path. Time is passed in (monotonic seconds), so
 * every timer path is unit-testable.
 *
 * Safety rules:
 * - A programme that ends in a stop sends the user's setting back FIRST and the stop LAST: on some
 *   heaters (Sunster V2.1) any level/target write also means "power on", so nothing may follow a stop.
 * - Endings are re-sent until the heater matches (or visibly fail); the emergency stop is re-sent
 *   until the heater is seen off for a whole watch window.
 */

/** One command for the controller to send: Python's ("power", bool) | ("level", int) | ("temp", float) | ("mode", str). */
@Serializable
sealed interface Action {
    @Serializable @SerialName("power") data class Power(val on: Boolean) : Action
    @Serializable @SerialName("level") data class Level(val n: Int) : Action
    @Serializable @SerialName("temp") data class Temp(val c: Double) : Action
    @Serializable @SerialName("mode") data class Mode(val mode: String) : Action
}

const val MAX_LEVEL = 10
val OFF_PHASES = listOf("cooldown", "standby", "off", "priming", "shutting_down")
const val EMERGENCY_RETRY_S = 1.0
const val EMERGENCY_MAX_ATTEMPTS = 10
const val TOGGLE_MAX_ATTEMPTS = 5       // one start/stop button: each press must wait 6 s for its answer
const val EMERGENCY_WATCH_S = 8.0          // keep watching for a start that was already on its way
val EMERGENCY_SHOW_S = mapOf("confirmed" to 30.0, "failed" to 300.0)
const val FINISH_RETRY_S = 5.0
const val FINISH_MAX_ATTEMPTS = 5
const val START_SETTLE_S = 8.0             // after a start, "off" may only mean "not lit yet"
const val START_TIMEOUT_S = 180.0          // a programme whose start never took effect is dropped

/** Burning (or starting to) as far as the user is concerned; cool-down counts as off. */
fun isHeating(s: HeaterState): Boolean = s.powerOn == true && s.phase !in OFF_PHASES

private fun restoreOf(s: HeaterState): Action? {
    val temp = s.setTemp
    val level = s.setLevel
    if (s.mode == "temperature" && temp != null) return Action.Temp(temp)
    if (s.mode == "level" && level != null && level != 0) return Action.Level(level)   // Python: `and s.set_level`
    return null
}

private fun matches(s: HeaterState, action: Action): Boolean = when (action) {
    is Action.Temp -> s.mode == "temperature" && s.setTemp.let { it != null && abs(it - action.c) < 0.6 }
    is Action.Level -> s.mode == "level" && s.setLevel == action.n
    else -> true
}

/** Python `max(a, b)`: the first argument unless the second is strictly greater (signed zero / NaN as Python). */
private fun pyMax(a: Double, b: Double): Double = if (b > a) b else a

/** Python `min(a, b)`: the first argument unless the second is strictly smaller. */
private fun pyMin(a: Double, b: Double): Double = if (b < a) b else a

/** Python `round(x, 2)` for a float: the exact binary value rounded half-to-even. */
private fun round2(x: Double): Double = BigDecimal(x).setScale(2, RoundingMode.HALF_EVEN).toDouble()

/** A running programme (Python `Program`). */
@Serializable
data class Program(
    val kind: String,                                        // turbo | burn_off | shutdown
    val reason: String,                                      // manual | start | stop
    @SerialName("duration_s") val durationS: Double?,        // null: until changed
    val then: String,                                        // restore | stop
    val restore: Action?,
    @SerialName("started_at") val startedAt: Double,
    @SerialName("ends_at") val endsAt: Double?,              // set once the heater is actually running
    @SerialName("seen_heating") val seenHeating: Boolean,
)

/** Python `_emergency` dict: state sending | confirmed | failed. */
@Serializable
data class EmergencyRecord(val state: String, val attempts: Int, val last: Double, val at: Double)

/** Python `_finishing` dict: kind stop | restore (with its action), state running | failed. */
@Serializable
data class FinishRecord(val kind: String, val action: Action?, val attempts: Int, val last: Double, val state: String)

/**
 * Everything Python's `save_state()` holds (all engine fields but the settings source). Immutable, so
 * a saved value can never be changed by the engine afterwards; round-trips through JSON exactly
 * (every field always encoded: no defaults). Times are the engine's monotonic seconds.
 */
@Serializable
data class EngineState(
    val active: Program?,
    val emergency: EmergencyRecord?,
    val finishing: FinishRecord?,
    val seen: Boolean,
    @SerialName("was_running") val wasRunning: Boolean,
    @SerialName("burned_this_cycle") val burnedThisCycle: Boolean,
    @SerialName("cool_from") val coolFrom: Double?,
    @SerialName("start_at") val startAt: Double? = null,     // a start was sent and not seen to take effect
) {
    fun stopOwed(): Boolean = emergency?.state == "sending" || active?.then == "stop" ||
        (finishing?.kind == "stop" && finishing.state == "running")

    fun restoreOwed(): Boolean = finishing?.kind == "restore" && finishing.state == "running"

    fun needsRestore(): Boolean = restoreOwed() || (active?.then == "restore" && active.restore != null)

    /**
     * The same state with every monotonic time moved by [by] seconds: a resumed programme in a new
     * process, whose monotonic clock has another origin. ([coolFrom] is a temperature, not a time.)
     */
    fun shifted(by: Double): EngineState = copy(
        active = active?.let { it.copy(startedAt = it.startedAt + by, endsAt = it.endsAt?.let { e -> e + by }) },
        emergency = emergency?.let { it.copy(last = it.last + by, at = it.at + by) },
        finishing = finishing?.let { it.copy(last = it.last + by) },
        startAt = startAt?.let { it + by },
    )
}

/** Python `status()` dict, serialised with its field names. */
@Serializable
data class ProgramStatus(
    val program: String?,
    val reason: String?,
    val then: String?,
    @SerialName("remaining_s") val remainingS: Double?,
    @SerialName("total_s") val totalS: Double?,
    val emergency: String?,
    val finishing: String?,
    val cooldown: Double?,
)

class ProgramEngine(private val settings: () -> AppConfigView) {
    var active: Program? = null
        private set
    private var emergency: EmergencyRecord? = null
    private var finishing: FinishRecord? = null
    private var seen = false
    private var wasRunning = false
    private var burnedThisCycle = false
    private var coolFrom: Double? = null
    private var startAt: Double? = null

    // -- requests -------------------------------------------------------------
    private fun burnOffMinutes(): Double = settings().double("burn_off_minutes") ?: 10.0

    private fun start(kind: String, s: HeaterState, now: Double, minutes: Double?,
                      then0: String, reason: String, restore0: Action? = null): List<Action> {
        if (s.phase == "priming") throw IllegalArgumentException("Stop priming the fuel pump first.")
        if (s.phase == "ventilation") throw IllegalArgumentException("Switch fan-only off first.")
        if (s.phase == "cleaning") throw IllegalArgumentException("Wait for the clean-out to finish, or stop it first.")
        if (s.mode == "start_stop" && isHeating(s)) throw IllegalArgumentException("Stop automatic start / stop first.")
        if (s.phase == "cooldown" || s.phase == "shutting_down") throw IllegalArgumentException("The heater is cooling down. Start it again once it has finished.")
        val current = active
        if (current != null && current.kind == "shutdown") {
            throw IllegalArgumentException("The heater is shutting down. Press Stop now, or wait for it to finish.")
        }
        val heating = isHeating(s)
        // the user's own setting, never another programme's full power
        val restore = restore0 ?: (current?.restore ?: pendingRestore() ?: restoreOf(s))
        var then = then0
        if (kind == "burn_off" && then == "restore" && !heating) then = "stop"   // it was off before: put it back off afterwards
        if (current != null && current.then == "stop") then = "stop"   // replacing a programme that was to end in a stop keeps that ending
        val duration = minutes?.let { it * 60 }
        val endsAt = if (s.phase == "running" && duration != null) now + duration else null
        active = Program(kind, reason, duration, then, restore, startedAt = now, endsAt = endsAt, seenHeating = heating)
        finishing = null
        if (!heating) noteStart(now)
        return listOf(Action.Level(MAX_LEVEL)) + (if (heating) emptyList() else listOf(Action.Power(true)))
    }

    /** A start is on its way: until it shows, an "off" reading doesn't prove a later stop worked. */
    fun noteStart(now: Double) {
        startAt = now
    }

    private fun startPending(s: HeaterState, now: Double): Boolean {
        val at = startAt ?: return false
        if (isHeating(s) || now - at >= START_SETTLE_S) startAt = null
        return startAt != null
    }

    fun startTurbo(s: HeaterState, now: Double, minutes: Double?): List<Action> =
        start("turbo", s, now, minutes, "restore", "manual")

    fun startBurnOff(s: HeaterState, now: Double, minutes: Double? = null, reason: String = "manual"): List<Action> =
        start("burn_off", s, now, minutes ?: burnOffMinutes(), "restore", reason)

    fun requestStop(s: HeaterState, now: Double, skipBurnOff: Boolean = false): List<Action> {
        val prev = active
        if (prev != null && prev.kind == "shutdown") {   // Stop pressed again: stop now
            active = null
            return finish(prev, now)
        }
        val restore = prev?.restore ?: pendingRestore()
        if (settings().bool("burn_off_on_stop") && !skipBurnOff && s.phase == "running" &&
            s.mode != "start_stop") {
            active = null
            return start("shutdown", s, now, burnOffMinutes(), "stop", "stop", restore0 = restore ?: restoreOf(s))
        }
        active = null
        finishing = newFinish("stop", null, now)
        return listOfNotNull(restore) + Action.Power(false)
    }

    fun cancel(s: HeaterState, now: Double): List<Action> {
        val p = active
        active = null
        return if (p != null) finish(p, now) else emptyList()
    }

    /** The user changed mode/level/target themselves: their choice wins. */
    fun userOverride() {
        active = null
        finishing = null
    }

    fun emergencyStop(now: Double): List<Action> {
        active = null
        finishing = null
        burnedThisCycle = true   // no automatic burn-off after an emergency
        emergency = EmergencyRecord(state = "sending", attempts = 1, last = now, at = now)
        return listOf(Action.Power(false))
    }

    /** App closing / phone stopping the app: never leave the heater parked at full power. */
    fun onExit(s: HeaterState, now: Double): List<Action> {
        val p = active ?: return repeatOwed(now)
        active = null
        // a start still on its way (e.g. turbo from off): cancel it
        val ending = if (!isHeating(s)) p.copy(then = "stop") else p
        return finish(ending, now)   // restores are re-sent after wake if they don't land
    }

    /** An ending already sent but not yet confirmed: send it once more before leaving. */
    private fun repeatOwed(now: Double): List<Action> {
        val e = emergency
        if (e != null && e.state == "sending") {
            if (now - e.last < EMERGENCY_RETRY_S) return emptyList()   // it has only just gone out
            emergency = e.copy(last = now)
            return listOf(Action.Power(false))
        }
        val f = finishing?.takeIf { it.state == "running" && now - it.last >= EMERGENCY_RETRY_S } ?: return emptyList()
        finishing = f.copy(last = now)
        return if (f.kind == "stop") listOf(Action.Power(false)) else listOfNotNull(f.action)
    }

    /** Resumed in a new session: an unconfirmed ending gets its full number of tries again. */
    fun retryOwed(now: Double) {
        emergency = emergency?.let {
            if (it.state == "sending") it.copy(attempts = 1, last = now - EMERGENCY_RETRY_S, at = now) else it
        }
        finishing = finishing?.let { if (it.state == "running") it.copy(attempts = 1, last = now - FINISH_RETRY_S) else it }
    }

    private fun pendingRestore(): Action? =
        finishing?.takeIf { it.kind == "restore" && it.state == "running" }?.action

    // -- endings --------------------------------------------------------------
    private fun newFinish(kind: String, action: Action?, now: Double) =
        FinishRecord(kind = kind, action = action, attempts = 1, last = now, state = "running")

    /** Setting back first, stop last; the engine then makes sure it took. */
    private fun finish(p: Program, now: Double): List<Action> {
        val restore = listOfNotNull(p.restore)
        if (p.then == "stop") {
            finishing = newFinish("stop", null, now)
            return restore + Action.Power(false)
        }
        finishing = if (p.restore != null) newFinish("restore", p.restore, now) else null
        return restore
    }

    private fun finishTick(s: HeaterState, now: Double, confirmRestore: Boolean, toggleWaiting: Boolean?): List<Action> {
        val f = finishing ?: return emptyList()
        if (f.state == "failed") return emptyList()
        val done = when {
            f.kind == "stop" -> !isHeating(s) && !startPending(s, now)
            !isHeating(s) -> true   // stopped elsewhere: a restore now could restart some heaters
            else -> confirmRestore && (f.action?.let { matches(s, it) } ?: true)
        }
        if (done) {
            finishing = null
            return emptyList()
        }
        if (now - f.last < FINISH_RETRY_S || (f.kind == "stop" && toggleWaiting == true)) return emptyList()
        if (f.attempts >= FINISH_MAX_ATTEMPTS) {
            finishing = f.copy(state = "failed")
            return emptyList()
        }
        finishing = f.copy(attempts = f.attempts + 1, last = now)
        return if (f.kind == "stop") listOf(Action.Power(false)) else listOfNotNull(f.action)
    }

    // -- clock ----------------------------------------------------------------
    /** Track transitions into 'running'; true only on an observed start. */
    private fun noteRunning(s: HeaterState): Boolean {
        val running = s.phase == "running"
        val started = seen && running && !wasRunning
        seen = true
        wasRunning = running
        if (!isHeating(s)) burnedThisCycle = false
        return started
    }

    /**
     * [toggleWaiting]: null, or for a heater whose start and stop are one button, whether its last press is still
     * unanswered. No stop can go out then, so it doesn't use up a try.
     */
    fun tick(
        s: HeaterState, now: Double, allowBurn: Boolean = true, confirmRestore: Boolean = true, toggleWaiting: Boolean? = null,
    ): List<Action> {
        val e = emergency
        if (e != null && e.state == "sending") {
            seen = true
            wasRunning = s.phase == "running"
            if (!isHeating(s)) {
                if (now - e.at >= EMERGENCY_WATCH_S) emergency = e.copy(state = "confirmed", at = now)
                return emptyList()
            }
            if (toggleWaiting == true) return emptyList()
            if (e.attempts >= if (toggleWaiting == null) EMERGENCY_MAX_ATTEMPTS else TOGGLE_MAX_ATTEMPTS) {
                emergency = e.copy(state = "failed", at = now)
                return emptyList()
            }
            if (now - e.last >= EMERGENCY_RETRY_S) {
                emergency = e.copy(attempts = e.attempts + 1, last = now)
                return listOf(Action.Power(false))
            }
            return emptyList()
        }

        startPending(s, now)
        val actions = finishTick(s, now, confirmRestore, toggleWaiting).toMutableList()
        coolFrom = if (s.phase == "cooldown") (coolFrom ?: s.caseTemp) else null

        val current = active
        if (current != null) {
            val heating = isHeating(s)
            val p = if (heating) current.copy(seenHeating = true) else current
            if (p.seenHeating && !heating) {
                active = null   // stopped (panel, fault or shutdown done): nothing to restore
            } else if (!p.seenHeating && now - p.startedAt >= START_TIMEOUT_S) {
                active = null   // its start never took effect
            } else {
                val timed = if (p.endsAt == null && p.durationS != null && s.phase == "running") {
                    p.copy(endsAt = now + p.durationS)
                } else p
                active = timed
                if (timed.endsAt != null && now >= timed.endsAt) {
                    active = null
                    actions += finish(timed, now)
                }
            }
        }

        val started = noteRunning(s)
        if (started && allowBurn && !burnedThisCycle && settings().bool("burn_off_on_start") && s.mode != "start_stop" &&
            active == null && actions.isEmpty() && finishing == null) {
            burnedThisCycle = true
            actions += startBurnOff(s, now, reason = "start")
        } else if (started) {
            burnedThisCycle = true
        }
        return actions
    }

    // -- rollback / guards ----------------------------------------------------
    /** Everything but the settings source, so a failed send can be undone (and Task 11 can persist it). */
    fun saveState(): EngineState =
        EngineState(active, emergency, finishing, seen, wasRunning, burnedThisCycle, coolFrom, startAt)

    fun loadState(e: EngineState) {
        active = e.active
        emergency = e.emergency
        finishing = e.finishing
        seen = e.seen
        wasRunning = e.wasRunning
        burnedThisCycle = e.burnedThisCycle
        coolFrom = e.coolFrom
        startAt = e.startAt
    }

    fun emergencyActive(): Boolean = emergency?.state == "sending"

    // -- read-outs ------------------------------------------------------------
    fun busy(): Boolean =
        active != null || emergency?.state == "sending" || finishing?.state == "running"

    fun status(s: HeaterState, now: Double): ProgramStatus {
        val p = active
        val e = emergency
        val shownEmergency =
            if (e != null && (e.state == "sending" || now - e.at <= (EMERGENCY_SHOW_S[e.state] ?: 30.0))) e.state else null
        var cooldown: Double? = null
        val from = coolFrom
        val case = s.caseTemp
        if (s.phase == "cooldown" && from != null && case != null) {
            val target = pyMax((s.cabinTemp ?: 20.0) + 20, 40.0)
            val span = from - target
            cooldown = if (span <= 0) 1.0 else round2(pyMin(1.0, pyMax(0.0, (from - case) / span)))
        }
        val remaining = p?.let { if (it.endsAt != null) pyMax(0.0, it.endsAt - now) else it.durationS }
        val f = finishing
        return ProgramStatus(
            program = p?.kind,
            reason = p?.reason,
            then = p?.then,
            remainingS = remaining,
            totalS = p?.durationS,
            emergency = shownEmergency,
            finishing = f?.let { if (it.state == "failed") "failed" else it.kind },
            cooldown = cooldown,
        )
    }
}
