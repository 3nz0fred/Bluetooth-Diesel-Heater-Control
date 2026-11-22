package com.dieselheater.app.service

import com.dieselheater.core.controller.Snapshot

/**
 * Android's version of the Windows keep-awake: hold a partial wake lock while connected (or reconnecting)
 * and the heater is not confirmed off, or a programme, an emergency stop, an ending still being sent, or
 * a deliberate exit is pending, so programmes keep their timing with the screen off, in range or not.
 * Released once the heater is off and nothing is owed, and whenever there is no link at all.
 */
fun shouldHoldWakeLock(s: Snapshot): Boolean {
    if (s.link != "connected" && s.link != "reconnecting") return false
    return heaterBusy(s) || s.exitPending
}
