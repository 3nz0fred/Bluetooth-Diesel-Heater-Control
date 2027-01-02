package com.dieselheater.core.alerts

import com.dieselheater.core.controller.RESUMED_NOTICE_PREFIX
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.programs.ProgramStatus
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.floor

/*
 * Pocket alerts (design: "Behaviour details beyond the Windows app"). Pure: the service feeds every
 * snapshot it sees and posts what comes back. Each occurrence alerts once; the rule re-arms when its
 * condition clears. Leaving the heater (link idle) never alerts: that was the user's own doing.
 */

enum class AlertKind {
    LINK_LOST_DURING_PROGRAMME, ENDING_SENT_AFTER_RETURN, FAULT, LOW_FUEL, LOW_VOLTAGE, CO_HIGH,
    PROGRAMME_FINISHED, PROGRAMME_FAILED, EMERGENCY_CONFIRMED, EMERGENCY_FAILED, RESUMED_AFTER_KILL,
}

/** [restoring]: an ending that put the heater back to its previous level/target (not a stop). */
data class Alert(val kind: AlertKind, val title: String, val text: String, val restoring: Boolean = false)

const val LOW_VOLTAGE_12V = 11.8
const val LOW_VOLTAGE_24V = 23.6
const val MIN_PLAUSIBLE_V = 5.0             // below this a supply voltage is not a reading (0.0 is a missing value)
const val MAX_PLAUSIBLE_V = 36.0            // nor is anything above this, and it must not pass for a 24 V system
const val SYSTEM_24V_ABOVE = 16.0           // a reading above this means a 24 V system
const val VOLTAGE_REARM_12V = 12.2          // hovering at the limit is one occurrence, not many
const val VOLTAGE_REARM_24V = 24.4
const val BLANK_REARM_MS = 60_000L          // a reading that drops out for less is the same occurrence
val WHOLE_VOLT_FAMILIES = setOf("ABBA", "FDIK")     // these send 11.9 V as 11
const val CO_HIGH_PPM = 50.0
const val CO_REARM_PPM = 40.0
const val END_SLACK_S = 5.0                 // a programme that vanishes this close to its end has finished

/** The heater's own low-voltage faults (fault tables, errors.py): reported as LOW_VOLTAGE, not FAULT. */
val LOW_VOLTAGE_FAULTS = setOf("Low battery", "Voltage too low", "Supply voltage low", "E01 - Undervoltage fault")

/** [v] if it can be a real supply voltage, else null (0 V and the like are not readings). */
fun plausibleVoltage(v: Double?): Double? = v?.takeIf { it in MIN_PLAUSIBLE_V..MAX_PLAUSIBLE_V }

/** Below this the supply is low. A heater that sends whole volts must be certainly below it. */
fun lowVoltageLimit(is24: Boolean, family: String?): Double =
    (if (is24) LOW_VOLTAGE_24V else LOW_VOLTAGE_12V).let { if (family in WHOLE_VOLT_FAMILIES) floor(it) else it }

/** Heaters that measure nothing while off send 0 for the exchanger too, in either unit: null then. */
val HeaterState.exchangerTemp: Double?
    get() = caseTemp?.takeUnless { (it == 0.0 || it == -17.8) && voltage != null && plausibleVoltage(voltage) == null }

private fun fmt(x: Double, digits: Int): String = BigDecimal(x).setScale(digits, RoundingMode.HALF_EVEN).toPlainString()

/** "turbo", "burn-off", "the shutdown burn-off". */
private fun label(kind: String?): String = when (kind) {
    "turbo" -> "turbo"
    "burn_off" -> "burn-off"
    "shutdown" -> "the shutdown burn-off"
    else -> "the programme"
}

private fun capitalised(s: String) = s.replaceFirstChar { it.uppercaseChar() }

/** How long after a resume its own first reconnect may stay quiet; after that a loss is alerted as normal. */
const val RESUME_QUIET_MS = 60_000L

class AlertRules(private val clock: () -> Long = System::currentTimeMillis) {
    /** The programme last seen running: [away] once its end fell due while the link was down. */
    private data class Track(val kind: String, val then: String?, val remaining: Double?, val away: Boolean)

    private var track: Track? = null
    private var lastKind: String? = null           // the last programme seen, for texts about its ending
    private var lastFinishing: String? = null      // restore | stop: the last ending seen in progress
    private var linkLost = false
    private var finishingAway = false              // an ending was still unconfirmed while the link was down
    private var failed = false
    private var emergency: String? = null
    private var fault: Pair<Int, String>? = null
    private var lowFuel = false
    private var lowVoltage = false
    private var system24 = false                   // a reading above 16 V was seen on this heater
    private var voltsBlankAt: Long? = null
    private var coHigh = false
    private var notice: String? = null
    private var resumeUntil = 0L
    private var resumeWaiting = false                // resumed after a kill and not yet connected once

    /** Alerts raised going from [prev] (the snapshot given last time; null at first) to [now]. */
    fun next(prev: Snapshot?, now: Snapshot): List<Alert> {
        val out = mutableListOf<Alert>()
        if (prev != null && prev.device?.address != now.device?.address) forgetHeater()
        resumed(now, out)
        if (now.link == "connected") resumeWaiting = false      // connected once: the resume's own reconnect is over
        if (now.device == null || now.link == "idle") {
            // left the heater (the user's own doing) or never had one: nothing to report or carry over
            track = null
            linkLost = false
            resumeWaiting = false
            finishingAway = false
            return out
        }
        val p = now.program
        if (p != null) {
            linkLoss(now, p, out)
            programme(now, p, out)
            emergency(p, out)
        }
        heater(now, out)
        fuel(now, out)
        return out
    }

    private fun forgetHeater() {
        track = null
        lastKind = null
        lastFinishing = null
        linkLost = false
        resumeWaiting = false
        finishingAway = false
        failed = false
        emergency = null
        fault = null
        lowFuel = false
        lowVoltage = false
        system24 = false
        voltsBlankAt = null
        coHigh = false
    }

    private fun resumed(now: Snapshot, out: MutableList<Alert>) {
        val n = now.notice
        if (n != null && n.startsWith(RESUMED_NOTICE_PREFIX)) {
            if (notice != n) {
                notice = n
                resumeWaiting = true
                resumeUntil = clock() + RESUME_QUIET_MS
                out += Alert(AlertKind.RESUMED_AFTER_KILL, "Programme resumed", n)
            }
        } else {
            notice = null
        }
    }

    private fun owes(p: ProgramStatus) =
        p.program != null || p.emergency == "sending" || p.finishing == "restore" || p.finishing == "stop"

    private fun linkLoss(now: Snapshot, p: ProgramStatus, out: MutableList<Alert>) {
        when (now.link) {
            // the resume's own first reconnect is not a loss: it was already announced by "Programme resumed"
            "reconnecting" -> if (resumeWaiting && clock() < resumeUntil) {
                // quiet for now; once the window has passed a loss alerts as normal
            } else if (!linkLost && owes(p)) {
                linkLost = true
                out += Alert(AlertKind.LINK_LOST_DURING_PROGRAMME, "Lost the heater", lostText(p))
            }
            "connected" -> {
                linkLost = false
                resumeWaiting = false
            }
        }
    }

    private fun lostText(p: ProgramStatus): String {
        val kind = p.program
        return when {
            p.emergency == "sending" ->
                "Lost the heater during the emergency stop — it is sent again as soon as you're back in range."
            kind == "shutdown" ->
                "Lost the heater during the shutdown burn-off — it may still be at full power. The app will retry the stop on reconnection."
            kind != null -> "Lost the heater during ${label(kind)} — it may still be at full power. Current level unknown."
            p.finishing == "stop" ->
                "Lost the heater before it confirmed the stop — the stop is sent again when you're back in range."
            else -> "Lost the heater while setting it back after ${label(lastKind)} — it may stay at full power " +
                "until you're back in range."
        }
    }

    private fun programme(now: Snapshot, p: ProgramStatus, out: MutableList<Alert>) {
        val kind = p.program
        if (kind != null) lastKind = kind
        val connected = now.link == "connected"

        // the programme we were following has gone
        val t = track
        if (t != null && kind != t.kind) {
            track = null
            val natural = t.remaining != null && t.remaining <= END_SLACK_S   // not cancelled or overridden early
            if (natural && p.emergency != "sending") {                         // an emergency has its own alerts
                out += if (t.away) {
                    val what = if (t.then == "stop") "stopping the heater" else "setting the heater back"
                    Alert(AlertKind.ENDING_SENT_AFTER_RETURN, "Ending sent", "Back in range — ended ${label(t.kind)}, $what.", restoring = t.then != "stop")
                } else {
                    val what = if (t.then == "stop") "stopping the heater" else "setting the heater back"
                    Alert(AlertKind.PROGRAMME_FINISHED, "Programme finished", "${capitalised(label(t.kind))} finished — $what.")
                }
            }
        }
        if (kind != null) {
            val dueAway = !connected && p.remainingS.let { it != null && it <= END_SLACK_S }
            track = Track(kind, p.then, p.remainingS, away = (track?.away ?: false) || dueAway)
        }

        // an ending still unconfirmed while out of range, confirmed once back
        val ending = p.finishing == "restore" || p.finishing == "stop"
        if (ending) lastFinishing = p.finishing
        if (ending && !connected) finishingAway = true
        if (finishingAway && connected && p.finishing == null && kind == null && now.fresh) {
            finishingAway = false
            val what = if (lastFinishing == "stop") "the stop" else "the heater's setting"
            out += Alert(AlertKind.ENDING_SENT_AFTER_RETURN, "Ending sent", "Back in range — sent $what after ${label(lastKind)}.", restoring = lastFinishing != "stop")
        }

        if (p.finishing == "failed") {
            finishingAway = false
            if (!failed) {
                failed = true
                out += if (lastFinishing == "stop") {
                    Alert(AlertKind.PROGRAMME_FAILED, "Stop not confirmed",
                        "Couldn't stop the heater — it still reports running. Press Stop or Emergency stop.")
                } else {
                    val s = now.state
                    val level = s?.setLevel?.takeIf { now.fresh && s.mode == "level" }
                    Alert(AlertKind.PROGRAMME_FAILED, "Programme ending failed",
                        if (level != null) "Couldn't set ${label(lastKind)} back — heater still at level $level."
                        else "Couldn't set ${label(lastKind)} back — current level unknown.")
                }
            }
        } else {
            failed = false
        }
    }

    private fun emergency(p: ProgramStatus, out: MutableList<Alert>) {
        when (p.emergency) {
            "confirmed" -> if (emergency != "confirmed") {
                emergency = "confirmed"
                out += Alert(AlertKind.EMERGENCY_CONFIRMED, "Emergency stop confirmed",
                    "The heater is off. The fan keeps running to cool it.")
            }
            "failed" -> if (emergency != "failed") {
                emergency = "failed"
                out += Alert(AlertKind.EMERGENCY_FAILED, "Emergency stop not confirmed",
                    "The heater still reports running after the emergency stop. Check it now.")
            }
            else -> emergency = null                 // sending, or shown long enough: the next one alerts again
        }
    }

    /** Readings: only from a fresh status on a live link. */
    private fun heater(now: Snapshot, out: MutableList<Alert>) {
        val s = now.state ?: return
        if (now.link != "connected" || !now.fresh) return
        val code = s.errorCode ?: 0
        val text = s.errorText.orEmpty()
        val lowFault = code != 0 && text in LOW_VOLTAGE_FAULTS

        val activeFault = (code != 0 || text.isNotEmpty()) && !lowFault
        if (activeFault) {
            val key = code to text
            if (fault != key) {
                fault = key
                val desc = text.ifEmpty { "Unknown fault" }
                val body = if (code == 0 || "code" in desc) desc else "$desc (code $code)"
                out += Alert(AlertKind.FAULT, "Heater fault", body)
            }
        } else {
            fault = null
        }

        val v = plausibleVoltage(s.voltage)
        if (v != null && v > SYSTEM_24V_ABOVE) system24 = true
        val whole = now.family in WHOLE_VOLT_FAMILIES
        val limit = lowVoltageLimit(system24, now.family)
        val rearm = (if (system24) VOLTAGE_REARM_24V else VOLTAGE_REARM_12V).let { if (whole) floor(it) else it }
        if (v != null || lowFault) {
            if (voltsBlankAt?.let { clock() - it >= BLANK_REARM_MS } == true) lowVoltage = false
            voltsBlankAt = null
        } else if (voltsBlankAt == null) {
            voltsBlankAt = clock()
        }
        if (lowFault || (v != null && v < limit)) {
            if (!lowVoltage) {
                lowVoltage = true
                out += Alert(AlertKind.LOW_VOLTAGE, "Low voltage",
                    if (v != null && v < limit) "Supply voltage is low — ${fmt(v, if (whole) 0 else 1)} V. Charge or check the battery."
                    else "The heater reports low supply voltage ($text). Charge or check the battery.")
            }
        } else if (v != null && v >= rearm) {
            lowVoltage = false
        }

        val co = s.coPpm
        if (co != null && co >= CO_HIGH_PPM) {
            if (!coHigh) {
                coHigh = true
                out += Alert(AlertKind.CO_HIGH, "CO high",
                    "Carbon monoxide is high — ${fmt(co, 0)} ppm. Ventilate and check the heater's exhaust.")
            }
        } else if (co == null || co < CO_REARM_PPM) {
            coHigh = false
        }
    }

    private fun fuel(now: Snapshot, out: MutableList<Alert>) {
        val u = now.usage ?: return
        if (u.low) {
            if (!lowFuel) {
                lowFuel = true
                out += Alert(AlertKind.LOW_FUEL, "Low fuel",
                    "About ${now.shown.volume(u.fuelLeftL)} left (${fmt(u.fuelPct, 0)}%). Refill soon.")
            }
        } else {
            lowFuel = false
        }
    }
}
