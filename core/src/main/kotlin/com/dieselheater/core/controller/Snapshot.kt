package com.dieselheater.core.controller

import com.dieselheater.core.model.Capabilities
import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.model.Shown
import com.dieselheater.core.programs.ProgramStatus
import com.dieselheater.core.usage.UsageSnapshot
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** The heater the controller is (or was last) talking to. */
@Serializable
data class DeviceRef(val address: String, val name: String)

/**
 * Everything the UI shows (Python `snapshot()`, minus history/log, which are their own flows).
 * [link]: idle | connecting | detecting | connected | reconnecting ([scanning] is separate).
 * [state] is a copy: the controller never mutates a published snapshot.
 */
@Serializable
data class Snapshot(
    val seq: Int,
    val link: String,
    val demo: Boolean,
    val device: DeviceRef?,
    val family: String?,
    @SerialName("family_label") val familyLabel: String?,
    val state: HeaterState?,
    val caps: Capabilities?,
    @SerialName("status_age") val statusAge: Double?,
    val fresh: Boolean,
    val program: ProgramStatus?,
    val usage: UsageSnapshot?,
    val devices: List<DeviceInfo>,
    val scanning: Boolean,
    val error: String?,
    val notice: String? = null,
    @SerialName("exit_pending") val exitPending: Boolean = false,
    /** Non-null while the heater is read-only (readings only); the text says why and how to unlock controls. */
    @SerialName("controls_locked") val controlsLocked: String? = null,
    /** Why only Stop can be used (a fault to clear, a password to enter); null: everything works. */
    @SerialName("stop_only") val stopOnly: String? = null,
    /** The modes that can be chosen right now. */
    @SerialName("open_modes") val openModes: List<String> = emptyList(),
    /** Units to show the readings in. */
    val shown: Shown = Shown(),
    @SerialName("programmes_supported") val programmeEligibility: Boolean? = null,
    /** The name you gave this heater, for showing only: [device] keeps the one it sends over Bluetooth. */
    @SerialName("own_name") val ownName: String? = null,
) {
    val programmesSupported: Boolean get() = stopOnly == null && controlsLocked == null &&
        (programmeEligibility ?: (caps?.modes?.contains("level") == true))
}

/** One point of the History chart (one per ~second of status). */
@Serializable
data class HistoryPoint(
    val seq: Int,
    val t: Double,
    val cabin: Double?,
    val target: Double?,
    val case: Double?,
    val voltage: Double?,
)

/** One Diagnostics line: dir is tx | rx | info | error; hex is space-separated lowercase bytes. */
@Serializable
data class LogEntry(val seq: Int, val t: Double, val dir: String, val hex: String, val note: String)

/** Result of a user command (Python's `{"ok": ..., "error": ..., "queued": ..., "factor": ...}`). */
@Serializable
data class CmdResult(
    val ok: Boolean,
    val error: String? = null,
    val queued: Boolean = false,
    val factor: Double? = null,
    /** Done here, but the heater did not take its part. */
    val notice: String? = null,
)

/** Result of [HeaterController.setConfig]: the settings as stored, plus a notice when it reconnects. */
data class ConfigResult(val config: Map<String, JsonElement>, val notice: String? = null)

/** What the platform does for the controller (Android: a wake lock instead of SetThreadExecutionState). */
interface PlatformHooks {
    /** Keep the device from sleeping while a programme still has to send commands. */
    fun keepAwake(on: Boolean) {}
}
