package com.dieselheater.app.service

import com.dieselheater.app.ui.DialMath
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.programs.ProgramStatus
import java.util.Locale

/** What the ongoing notification's buttons can do. There is deliberately no start: a pocket touch must never light the heater. */
enum class NotifAction { STOP, EMERGENCY_STOP, DISCONNECT, ABANDON }

/**
 * The ongoing notification as pure data: [progress] is (elapsed, total) seconds of the running programme, in coarse
 * steps; [endsAtMs] is when the programme ends (epoch ms), shown by the system's own countdown chronometer, so
 * the text stays the same from one second to the next and the notification is not re-posted every second.
 */
data class NotificationModel(
    val title: String,
    val text: String,
    val progress: Pair<Int, Int>?,
    val actions: List<NotifAction>,
    val endsAtMs: Long? = null,
    val owner: String? = null,
    val buttonId: String? = null,
)

/** A new end time within this of the shown one is the same end (rounding of the snapshot's clocks). */
const val END_TOLERANCE_MS = 5_000L

/** [next] with the end time of [shown] kept when it only differs by rounding, so equal models compare equal. */
fun stabilised(next: NotificationModel, shown: NotificationModel?): NotificationModel {
    val a = next.endsAtMs
    val b = shown?.endsAtMs
    return if (a != null && b != null && Math.abs(a - b) <= END_TOLERANCE_MS) next.copy(endsAtMs = b) else next
}

const val NOTIFICATION_APP_TITLE = "Diesel Heater Control"

private val PHASE_LABELS = mapOf(
    "off" to "Off", "standby" to "Standby", "self_test" to "Self-test", "ignition" to "Igniting",
    "running" to "Heating", "cooldown" to "Cooling down", "ventilation" to "Fan only", "priming" to "Priming", "cleaning" to "Clean-out",
    "waiting" to "Waiting to start",
    "shutting_down" to "Shutting down", "fault" to "Fault", "unknown" to "Connected",
)

/** The heater is known to be idle: off or on standby (a heater still cooling down is not). */
internal fun confirmedOff(s: Snapshot): Boolean {
    val st = s.state ?: return false
    return st.powerOn != true && (st.phase == "off" || st.phase == "standby")
}

/** Something is running, owed or still to be sent: a programme, an emergency stop, an ending, or the heater itself. */
internal fun heaterBusy(s: Snapshot): Boolean {
    val p = s.program
    val owed = p?.program != null ||
        p?.emergency == "sending" ||
        p?.finishing == "restore" || p?.finishing == "stop"
    // A heater that was never identified (no protocol answered) has nothing to be "not off": only something owed
    // (a resumed programme waiting for it) counts. Otherwise the wake lock and a Stop that can only fail would stay.
    if (s.state == null) return owed
    return !confirmedOff(s) || owed
}

private fun programmeLabel(kind: String): String = when (kind) {
    "turbo" -> "turbo"
    "burn_off" -> "burn-off"
    "shutdown" -> "shutdown burn-off"
    else -> "programme"
}

private fun degrees(v: Double): String = String.format(Locale.ROOT, "%.1f°", v)

private fun setpoint(c: Double, unit: String): String {
    val v = DialMath.toDisplay(c, unit)
    return if (DialMath.isF(unit) || v == Math.rint(v)) String.format(Locale.ROOT, "%.0f°", v) else degrees(v)
}

/** "21.4° → 22°" (target mode), "21.4° · level 8" (level mode); only while the heater is on. */
private fun temperatures(st: HeaterState, unit: String): String? {
    val cabin = st.cabinTemp ?: return null
    val now = degrees(DialMath.toDisplay(cabin, unit))
    if (st.powerOn != true) return now
    return when {
        st.mode in setOf("temperature", "start_stop") && st.setTemp != null -> "$now → ${setpoint(st.setTemp!!, unit)}"
        st.mode == "level" && st.setLevel != null -> "$now · level ${st.setLevel}"
        else -> now
    }
}

private fun finishLabel(p: ProgramStatus?): String = when {
    p?.program != null -> programmeLabel(p.program!!).let { if (it == "programme") "the programme" else it }
    p?.finishing == "stop" -> "the stop"
    else -> "the programme"
}

private fun progressOf(p: ProgramStatus?): Pair<Int, Int>? {
    if (p?.program == null) return null
    val total = p.totalS ?: return null
    val left = p.remainingS ?: return null
    if (total <= 0.0) return null
    // 1 % steps: a bar that moved every second would re-post the notification every second
    val step = maxOf(1, total.toInt() / 100)
    val done = (total - left).coerceIn(0.0, total).toInt() / step * step
    return done to total.toInt()
}

/**
 * The engine starts a programme's timer only once the heater reports running, so until then the time left is
 * still the whole time. That is "starting": no countdown and no end time.
 */
private fun timerStarted(p: ProgramStatus?): Boolean {
    val left = p?.remainingS ?: return true
    val total = p.totalS ?: return true
    return total <= 0.0 || left < total
}

private fun endsAt(p: ProgramStatus?, nowMs: Long): Long? {
    if (p?.program == null) return null
    val left = p.remainingS ?: return null
    if (left <= 0.0) return null
    if (!timerStarted(p)) return null
    return nowMs + (left * 1000).toLong()
}

private fun stateText(s: Snapshot): String {
    val st = s.state ?: return if (s.error != null) "Heater not recognised" else "Waiting for the first reading…"
    val p = s.program
    if (p?.emergency == "sending") return "Emergency stop — sending…"
    val code = st.errorCode ?: 0
    if (code != 0) return "Fault: " + (st.errorText?.takeIf { it.isNotBlank() } ?: "code $code")
    val parts = mutableListOf(PHASE_LABELS[st.phase] ?: "Connected")
    temperatures(st, s.shown.tempUnit)?.let { parts += it }
    if (p?.program != null) {
        val label = programmeLabel(p.program!!)
        // the time left is the notification's own countdown; until the programme's timer starts there is none
        parts += if (timerStarted(p)) label else "$label · Starting…"
    }
    return parts.joinToString(" · ")
}

/** The ongoing notification for [s] at [nowMs] (the service re-posts it when this changes). */
fun notificationModel(s: Snapshot, nowMs: Long = System.currentTimeMillis()): NotificationModel {
    val model = describeNotification(s, nowMs)
    val actions = if (s.controlsLocked != null) model.actions.filterNot {
        it == NotifAction.STOP || it == NotifAction.EMERGENCY_STOP
    } else model.actions
    return model.copy(owner = s.device?.address, actions = actions)
}

/** Opaque Intent identity keeps the address out of Android's intent descriptions. */
internal fun NotificationModel.bindButtons(previous: NotificationModel?): NotificationModel =
    copy(buttonId = previous?.takeIf { it.owner == owner }?.buttonId ?: java.util.UUID.randomUUID().toString())

internal fun NotificationModel.accepts(id: String?, action: NotifAction): Boolean =
    id != null && id == buttonId && action in actions

private fun describeNotification(s: Snapshot, nowMs: Long): NotificationModel {
    val title = (s.ownName ?: s.device?.name)?.takeIf { it.isNotBlank() } ?: NOTIFICATION_APP_TITLE
    val progress = progressOf(s.program)
    val endsAtMs = endsAt(s.program, nowMs)
    // A deliberate exit is waiting for the heater. It can be waiting while still connected (for the heater to
    // confirm), so "out of range" is only said when the link really is down.
    if (s.exitPending) {
        val what = finishLabel(s.program)
        val text = if (s.link == "reconnecting") "Finishing $what when the heater is back in range" else "Finishing $what…"
        return NotificationModel(title, text, progress, listOf(NotifAction.EMERGENCY_STOP, NotifAction.ABANDON), endsAtMs)
    }
    return when (s.link) {
        "idle" -> NotificationModel(title, "Not connected", null, listOf(NotifAction.DISCONNECT))
        "connecting" -> NotificationModel(title, waitingText(s, "Connecting…"), null, waitingActions(s))
        "detecting" -> NotificationModel(title, waitingText(s, "Detecting the heater…"), null, waitingActions(s))
        else -> {
            val busy = heaterBusy(s)
            val text = if (s.link == "reconnecting") reconnectingText(s.program) else stateText(s)
            // Out of range nothing but the emergency stop can be done (it is queued and sent on return). A plain
            // Stop would only be refused, and Disconnect would silently drop an ending that is still owed.
            val actions = when {
                busy && s.link == "reconnecting" -> listOf(NotifAction.EMERGENCY_STOP)
                busy -> listOf(NotifAction.STOP, NotifAction.EMERGENCY_STOP)
                else -> listOf(NotifAction.DISCONNECT)
            }
            NotificationModel(title, text, progress, actions, endsAtMs)
        }
    }
}

private fun waitingText(s: Snapshot, text: String) =
    if (s.program?.emergency == "sending") "Emergency stop queued — sent once connected" else text

/** The emergency stop can be queued before the heater has answered; once it is, Disconnect would drop it. */
private fun waitingActions(s: Snapshot) =
    if (s.program?.emergency == "sending") listOf(NotifAction.EMERGENCY_STOP)
    else listOf(NotifAction.DISCONNECT, NotifAction.EMERGENCY_STOP)

/** The programme's end has fallen due (or an ending is already being sent): it is finished the moment the heater answers. */
internal fun endingDue(p: ProgramStatus): Boolean =
    p.finishing == "restore" || p.finishing == "stop" || (p.program != null && (p.remainingS ?: 1.0) <= 0.0)

/** What the Connect screen's owed-programme panel tells the user while the heater is out of reach. */
internal fun owedWording(p: ProgramStatus): String {
    val first = when {
        p.emergency == "sending" -> "The heater is out of reach. E-STOP is queued: it goes out first as soon as the heater answers."
        endingDue(p) -> "The heater is out of reach. The programme's time is up, so it is ended as soon as the heater answers."
        else -> "The heater is out of reach. The programme keeps its own time and ends on schedule; " +
            "if the heater is not back by then, it ends as soon as the heater answers."
    }
    val estop = if (p.emergency == "sending") "" else " Press E-STOP to queue an emergency stop: it goes out first when the heater answers."
    return "$first$estop Stop and the other controls come back once it has answered."
}

/** The link is down: say so, and what is waiting (a queued emergency stop in particular). */
private fun reconnectingText(p: ProgramStatus?): String = when {
    p?.emergency == "sending" -> "Emergency stop queued — sent when back in range"
    p?.program != null && endingDue(p) -> "Out of range — reconnecting · ${programmeLabel(p.program!!)} ends the moment the heater answers"
    p?.program != null -> "Out of range — reconnecting · ${programmeLabel(p.program!!)} still running, ends on time"
    else -> "Out of range — reconnecting"
}
