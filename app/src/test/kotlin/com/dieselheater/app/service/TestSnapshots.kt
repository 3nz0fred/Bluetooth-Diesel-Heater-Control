package com.dieselheater.app.service

import com.dieselheater.core.controller.DeviceRef
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.programs.ProgramStatus

/** A snapshot with only what a test cares about; everything else as a quiet idle controller has it. */
fun snap(
    link: String = "connected",
    phase: String? = "running",
    powerOn: Boolean? = phase?.let { it != "off" && it != "standby" },
    cabin: Double? = 21.4,
    mode: String? = "temperature",
    setTemp: Double? = 22.0,
    setLevel: Int? = 5,
    errorCode: Int? = 0,
    errorText: String? = null,
    program: String? = null,
    remainingS: Double? = null,
    totalS: Double? = null,
    emergency: String? = null,
    finishing: String? = null,
    exitPending: Boolean = false,
    device: DeviceRef? = DeviceRef("AA:BB:CC:DD:EE:FF", "BYD-1"),
    error: String? = null,
): Snapshot {
    val state = phase?.let {
        HeaterState(
            powerOn = powerOn, phase = it, mode = mode, setLevel = setLevel, setTemp = setTemp,
            cabinTemp = cabin, errorCode = errorCode, errorText = errorText,
        )
    }
    val prog = if (program != null || emergency != null || finishing != null || remainingS != null) {
        ProgramStatus(program, null, null, remainingS, totalS, emergency, finishing, null)
    } else {
        ProgramStatus(null, null, null, null, null, null, null, null)
    }
    return Snapshot(
        seq = 1, link = link, demo = false, device = device, family = null, familyLabel = null,
        state = state, caps = null, statusAge = 0.0, fresh = true, program = prog, usage = null,
        devices = emptyList(), scanning = false, error = error, exitPending = exitPending,
    )
}
