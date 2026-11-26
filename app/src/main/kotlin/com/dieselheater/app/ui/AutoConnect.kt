package com.dieselheater.app.ui

import com.dieselheater.core.controller.DEMO_ADDRESS
import com.dieselheater.core.controller.Snapshot
import kotlinx.serialization.json.JsonElement

/**
 * "Reconnect on launch" (`auto_connect`): connect to the last heater when the app opens, but only when that cannot
 * get in the way of anything: the setting is on, there is a last heater (never the demo), the controller is idle and
 * not leaving (a resumed programme already waits for its heater: the link is then reconnecting, not idle), the Bluetooth permissions are
 * granted (it never asks on its own) and Bluetooth is on. [requireSetting] false skips the setting itself (coming back to
 * the app after "Stay connected in the background" ended the connection reconnects whatever "Reconnect on launch" says).
 */
fun shouldAutoConnect(
    cfg: Map<String, JsonElement>,
    s: Snapshot,
    permissionsGranted: Boolean,
    bluetoothOn: Boolean,
    requireSetting: Boolean = true,
): Boolean {
    val last = cfg.string("last_device")
    return (!requireSetting || cfg.bool("auto_connect", true)) &&
        last.isNotEmpty() && last != DEMO_ADDRESS &&
        s.link == "idle" && !s.exitPending &&
        permissionsGranted && bluetoothOn
}
