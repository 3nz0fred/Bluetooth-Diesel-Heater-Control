package com.dieselheater.core.controller

import com.dieselheater.core.alerts.plausibleVoltage
import com.dieselheater.core.model.HeaterState
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.floor

/*
 * The support report: a short text that says what the heater is, what the app offers for it and what happened. It leaves
 * out names, addresses, serial numbers, credentials and raw messages. The same text as Windows (heater_app/support.py).
 */

const val SHOWN_EVENTS = 150
const val KEPT_EVENTS = 500
internal val POLLS = setOf("status request", "handshake")

/** Every extra reading a protocol can send is in one of these; anything in neither is left out. */
internal val PRIVATE_INFO = setOf("Serial number", "Board info")
internal val SAFE_INFO = setOf(
    "Altitude sensor", "Auto start/stop", "Battery", "Clock last set", "Fan range", "Fan speed", "Fault family", "Firmware",
    "Fuel level", "Fuel pump", "Fuel type", "Fuel used", "Fuel used this run", "Glow plug", "Glow plug (raw)", "Glow plug power",
    "Hardware version", "Heater clock", "Heater clock (est.)", "Heater run time", "Heater type",
    "Heating time this run (heater)", "Ignitions", "Intake temp", "Interlock", "Level target", "Mainboard version",
    "Outlet temp", "Part number", "Pump flow", "Pump range", "Pump type", "Rated power", "Rated voltage", "Run state (raw)",
    "Run step (raw)", "Run time set", "Software version", "Tank", "Work mode",
)

private val LINKS = mapOf("idle" to "Not connected", "connecting" to "Connecting", "detecting" to "Identifying protocol",
    "connected" to "Connected", "reconnecting" to "Reconnecting")
private val MAC = Regex("(?<![0-9A-Fa-f])(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}(?![0-9A-Fa-f])")
/** An address or serial number, not a service id. */
private val ID = Regex("(?<![0-9A-Fa-f])(?<![0-9A-Fa-f]{4}-)[0-9A-Fa-f]{12,}(?![0-9A-Fa-f])")
private val USER = Regex("(?i)(\\\\users\\\\|/home/|/users/)[^\\\\/]+")
private val PREFIX = Regex("([A-Za-z]{2,12})[-_ ]?[0-9A-Fa-f]{4,}")

/** Something that happened, for the report: the log without polls and bytes. */
data class ReportEvent(val t: Double, val text: String)

private fun blankVolts(v: Double?) = v != null && plausibleVoltage(v) == null

/** The heater's condition in a line; a new line in the events each time it changes. */
internal fun describeState(s: HeaterState): String = "Heater: " + buildList {
    add(if (s.phaseRaw == null) s.phase else "${s.phase} (${s.phaseRaw})")
    if (!s.mode.isNullOrEmpty()) add("${s.mode} mode")
    if ((s.errorCode ?: 0) != 0 || !s.errorText.isNullOrEmpty()) add("fault ${s.errorCode ?: 0} ${s.errorText.orEmpty()}".trim())
    if (plausibleVoltage(s.voltage) == null) add("no voltage reading")
}.joinToString(", ")

private fun num(v: Any?): String = when (v) {
    null -> "not reported"
    is Boolean -> if (v) "yes" else "no"
    is Double -> if (v == floor(v)) v.toLong().toString() else BigDecimal(v).setScale(1, RoundingMode.HALF_EVEN).toPlainString()
    else -> v.toString()
}

/** A name that only repeats the heater's type says nothing about its owner. */
internal fun hideName(text: String, name: String?, label: String?): String = hideOwnName(text).let {
    if (name.isNullOrEmpty() || name.lowercase(Locale.ROOT) in label.orEmpty().lowercase(Locale.ROOT)) it else it.replace(name, "[heater]")
}

private val OWN_NAME = Regex("“[^”]*”")

/** Messages put the name you gave a heater, and nothing else, between curly quotes. */
internal fun hideOwnName(text: String): String = OWN_NAME.replace(text, "[heater]")

private fun scrub(text: String): String =
    USER.replace(ID.replace(MAC.replace(text, "[address]"), "[id]")) { it.groupValues[1] + "[user]" }

private fun span(label: String, history: List<HistoryPoint>, key: (HistoryPoint) -> Double?): String {
    val got = history.mapNotNull(key)
    return if (got.isEmpty()) "$label: none in ${history.size} readings"
    else "$label: ${num(got.min())} to ${num(got.max())}, missing in ${history.size - got.size} of ${history.size} readings"
}

fun formatSupportReport(
    snap: Snapshot,
    history: List<HistoryPoint>,
    events: List<ReportEvent>,
    version: String,
    revision: String,
    system: String,
    now: Instant,
    recording: Boolean = true,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    fun stamp(t: Instant, pattern: String) = DateTimeFormatter.ofPattern(pattern, Locale.ROOT).format(t.atZone(zone))
    val name = snap.device?.name.orEmpty()
    val label = snap.familyLabel
    val out = mutableListOf(
        "$APP_NAME $version ($revision) support report",
        "Made: ${stamp(now, "yyyy-MM-dd HH:mm")} on $system",
        "Left out: heater names, Bluetooth addresses, serial numbers, PINs, passwords and raw messages.", "",
        "HEATER", "Type: " + (snap.family?.let { "$label [$it]" } ?: "not identified"),
        "Name starts with: " + (PREFIX.matchEntire(name)?.groupValues?.get(1) ?: "not shown"),
        "Connection: " + (if (snap.demo) "Demo heater, " else "") + (LINKS[snap.link] ?: snap.link) +
            (snap.statusAge?.let { ", last reading $it s ago" } ?: ""),
    )
    snap.error?.takeIf { it.isNotEmpty() }?.let { out += "Problem shown: " + scrub(hideName(it, name, label)) }
    snap.caps?.let { c ->
        out += listOf("", "WHAT THE APP OFFERS",
            "Controls: " + (snap.controlsLocked?.takeIf { it.isNotEmpty() }?.let { "none. $it" }
                ?: snap.stopOnly?.takeIf { it.isNotEmpty() }?.let { "only Stop. $it" } ?: "all it supports"),
            "Modes: " + c.modes.joinToString(", ").ifEmpty { "none" },
            "Levels: ${c.levelRange.first} to ${c.levelRange.second}, step ${c.levelStep}",
            "Target: ${c.tempRange.first} to ${c.tempRange.second} °C",
            "Programmes: ${num(snap.programmesSupported)}", "Priming: ${num(c.supportsPriming)}", "Timers: ${num(c.timers != null)}",
            "Settings: " + c.settings.joinToString(", ") { it.key }.ifEmpty { "none" })
    }
    snap.state?.let { s ->
        out += listOf("", "READINGS NOW", "Phase: ${s.phase} (raw ${num(s.phaseRaw)})", "Fault: ${num(s.errorCode)} ${s.errorText.orEmpty()}".trimEnd())
        for ((title, v) in listOf("On" to s.powerOn, "Mode" to s.mode, "Level set" to s.setLevel, "Level running" to s.gear, "Target °C" to s.setTemp,
            "Room °C" to s.cabinTemp, "Exchanger °C" to s.caseTemp, "Supply V" to s.voltage, "Altitude" to s.altitude, "CO ppm" to s.coPpm,
            "Minutes left" to s.remainingMin, "Pump on" to s.pumpOn, "Glow plug on" to s.glowOn)) {
            out += "$title: ${num(v)}" + if (title == "Supply V" && blankVolts(s.voltage)) " (not a real reading)" else ""
        }
        for ((k, v) in s.info) if (k in SAFE_INFO) out += "$k: ${scrub(v)}"
        for ((k, v) in s.settings) out += "Setting $k: $v"
        out += listOf("", "SINCE IT CONNECTED", span("Supply V", history) { it.voltage }, span("Exchanger °C", history) { it.case }, span("Room °C", history) { it.cabin })
    }
    out += listOf("", "EVENTS")
    if (!recording) out += "Not recorded, because \"Keep a log\" is off."
    else if (events.isEmpty()) out += "Nothing yet."
    if (events.size > SHOWN_EVENTS) out += "(${events.size - SHOWN_EVENTS} earlier events left out)"
    for (e in events.takeLast(SHOWN_EVENTS)) out += stamp(Instant.ofEpochSecond(floor(e.t).toLong()), "HH:mm:ss") + "  " + scrub(hideName(e.text, name, label))
    return out.joinToString("\n") + "\n"
}
