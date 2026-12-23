package com.dieselheater.app.service

import com.dieselheater.core.controller.Snapshot

/** What to do when the app has left the screen (see [backgroundAction]). */
enum class BackgroundAction {
    /** Nothing: stay connected as usual (or there is nothing to leave). */
    KEEP,

    /** Leave through the controller's exit path: finish programmes, wait while an ending is owed, then disconnect and stop. */
    EXIT_FINISH,

    /** Disconnect now (as Abandon does), even if an ending is still owed. */
    DISCONNECT_NOW,

    /** An emergency stop is still being sent: do nothing yet, and decide again when it has confirmed or failed. */
    WAIT_EMERGENCY,
}

const val LEAVE_FINISH = "finish"
const val LEAVE_DISCONNECT = "disconnect"

/**
 * The "Stay connected in the background" setting, applied when the app leaves the screen.
 * - switch on (today's behaviour), or nothing connected and nothing pending, or an exit already running: [BackgroundAction.KEEP];
 * - an emergency stop still `sending`: [BackgroundAction.WAIT_EMERGENCY], in either mode (it is never abandoned);
 * - otherwise "finish it first" (the default, and any unknown mode): [BackgroundAction.EXIT_FINISH];
 *   "disconnect": [BackgroundAction.DISCONNECT_NOW].
 */
fun backgroundAction(stayConnected: Boolean, leaveMode: String, s: Snapshot): BackgroundAction = when {
    stayConnected -> BackgroundAction.KEEP
    s.program?.emergency == "sending" -> BackgroundAction.WAIT_EMERGENCY
    s.exitPending -> BackgroundAction.KEEP
    s.link == "idle" -> BackgroundAction.KEEP
    leaveMode == LEAVE_DISCONNECT -> BackgroundAction.DISCONNECT_NOW
    else -> BackgroundAction.EXIT_FINISH
}

/** Back in the app after it ended the connection by leaving: reconnect once the controller is idle and not leaving. */
fun shouldReturnConnect(left: Boolean, s: Snapshot): Boolean = left && s.link == "idle" && !s.exitPending

const val SYSTEM_FLOW_GRACE_MS = 60_000L

/** The app itself opened a system screen (file picker, share sheet, settings) at [flowAt]: a stop within the grace is not leaving. */
fun leaveIgnored(flowAt: Long?, now: Long): Boolean = flowAt != null && now - flowAt <= SYSTEM_FLOW_GRACE_MS

/**
 * Leaving the app now finishes a turbo or burn-off (puts the previous level/target back): the hint explains why.
 * A timed one is not finished: the heater is left running it, and the app puts the setting back when it is opened again.
 */
fun leaveEndsProgramme(stayConnected: Boolean, leaveMode: String, s: Snapshot): Boolean =
    backgroundAction(stayConnected, leaveMode, s) == BackgroundAction.EXIT_FINISH &&
        (s.program?.program == "turbo" || s.program?.program == "burn_off") && s.program?.remainingS == null
