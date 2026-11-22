package com.dieselheater.app.service

import com.dieselheater.core.controller.Snapshot

enum class ServiceDecision { NONE, ENTER_FOREGROUND, STOP }

/**
 * Whether the service should be in the foreground, from the controller's snapshot:
 * - the link is up or coming up (not idle), or an exit is pending: be foreground (promote again if an earlier
 *   idle moment stopped it while the activity stayed bound), permission permitting;
 * - idle with nothing pending: stop (foreground or not), but only once it has been busy since this start ([armed]).
 * Never stops while an exit is pending.
 */
fun serviceDecision(s: Snapshot, foreground: Boolean, armed: Boolean, permissionGranted: Boolean): ServiceDecision {
    val wanted = s.link != "idle" || s.exitPending
    return when {
        wanted && !foreground && permissionGranted -> ServiceDecision.ENTER_FOREGROUND
        !wanted && armed -> ServiceDecision.STOP
        else -> ServiceDecision.NONE
    }
}

/** A refused start may end the service only when it owes the heater nothing: idle and no exit pending. */
fun mayStopAfterRefusal(s: Snapshot): Boolean = s.link == "idle" && !s.exitPending

const val PROMOTION_RETRY_MS = 30_000L

/** Promotion to foreground is tried at once, then at most once per [PROMOTION_RETRY_MS] while it hasn't taken. */
fun promotionAllowed(nowMs: Long, lastAttemptMs: Long?): Boolean =
    lastAttemptMs == null || nowMs - lastAttemptMs >= PROMOTION_RETRY_MS
