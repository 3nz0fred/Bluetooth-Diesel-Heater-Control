package com.dieselheater.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

val PHASES = listOf("off", "standby", "self_test", "ignition", "running", "cooldown",
    "ventilation", "priming", "cleaning", "waiting", "shutting_down", "fault", "unknown")

/** One start, by the heater's own clock. Days: bit 0 Monday to bit 6 Sunday; 0: once, at the next such time. */
@Serializable
data class Timer(
    val enabled: Boolean = false,
    val days: Int = 127,
    val on: Int = 0,                          // minutes after midnight
    val off: Int = 0,
    val minutes: Int? = null,                 // a run time in place of the off time; 0: until stopped
    val repeat: Boolean = true,               // every week, not just once
    val mode: String? = null,
    val value: Int? = null,                   // level, or target in the heater's own unit
)

@Serializable
class HeaterState(
    @SerialName("power_on") var powerOn: Boolean? = null,
    var phase: String = "unknown",
    @SerialName("phase_raw") var phaseRaw: Int? = null,
    var mode: String? = null,
    @SerialName("set_level") var setLevel: Int? = null,
    @SerialName("set_temp") var setTemp: Double? = null,
    var gear: Int? = null,
    @SerialName("cabin_temp") var cabinTemp: Double? = null,
    @SerialName("case_temp") var caseTemp: Double? = null,
    var voltage: Double? = null,
    var altitude: Int? = null,
    @SerialName("altitude_unit") var altitudeUnit: String? = null,
    @SerialName("temp_unit") var tempUnit: String? = null,
    @SerialName("error_code") var errorCode: Int? = null,
    @SerialName("error_text") var errorText: String? = null,
    @SerialName("co_ppm") var coPpm: Double? = null,
    @SerialName("remaining_min") var remainingMin: Int? = null,
    @SerialName("priming_remaining_s") var primingRemainingS: Int? = null,
    var settings: MutableMap<String, Int> = mutableMapOf(),
    var info: MutableMap<String, String> = mutableMapOf(),
    var timers: List<Timer>? = null,          // null: not reported (yet)
) {
    fun copyDeep(): HeaterState = HeaterState(
        powerOn, phase, phaseRaw, mode, setLevel, setTemp, gear, cabinTemp, caseTemp, voltage,
        altitude, altitudeUnit, tempUnit, errorCode, errorText, coPpm, remainingMin, primingRemainingS,
        LinkedHashMap(settings), LinkedHashMap(info), timers,
    )

    /** Replace every field with those of [o] (deep-copied). */
    fun assignFrom(o: HeaterState) {
        val c = o.copyDeep()
        powerOn = c.powerOn; phase = c.phase; phaseRaw = c.phaseRaw; mode = c.mode
        setLevel = c.setLevel; setTemp = c.setTemp; gear = c.gear; cabinTemp = c.cabinTemp
        caseTemp = c.caseTemp; voltage = c.voltage; altitude = c.altitude
        altitudeUnit = c.altitudeUnit; tempUnit = c.tempUnit; errorCode = c.errorCode
        errorText = c.errorText; coPpm = c.coPpm; remainingMin = c.remainingMin
        primingRemainingS = c.primingRemainingS
        settings = c.settings; info = c.info; timers = c.timers
    }
}
