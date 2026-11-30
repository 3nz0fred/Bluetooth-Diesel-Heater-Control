package com.dieselheater.core.controller

import com.dieselheater.core.model.HeaterState
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/*
 * The Diagnostics export text, byte for byte the format of the Windows `Api.export_log`
 * (header lines, a blank line, then one line per log entry). Writing the file is the app's job.
 */

const val APP_NAME = "Bluetooth Diesel Heater Control"
const val APP_VERSION = "1.0.0"

private val STAMP = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)

/** Python: `f"{stamp}  {dir.upper():5}  {hex:<150}  {note}".rstrip()`, stamp = local HH:MM:SS.mmm. */
fun formatExportLog(
    snap: Snapshot,
    entries: List<LogEntry>,
    appName: String = APP_NAME,
    version: String = APP_VERSION,
    revision: String = "source",
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val lines = mutableListOf(
        "$appName $version (revision $revision) diagnostics log",
        "Device: " + (snap.device?.let { pyDict(listOf("address" to it.address, "name" to it.name)) } ?: "None"),
        "Protocol: " + (snap.familyLabel ?: "None"),
        "State: " + (snap.state?.let(::stateRepr) ?: "None"),
        "",
    )
    for (e in entries) {
        val time = Instant.ofEpochSecond(floor(e.t).toLong()).atZone(zone)
        val stamp = STAMP.format(time) + "." + String.format(Locale.ROOT, "%03d", (e.t % 1.0 * 1000).toInt())
        lines += "$stamp  ${e.dir.uppercase(Locale.ROOT).padEnd(5)}  ${e.hex.padEnd(150)}  ${e.note}".trimEnd()
    }
    return lines.joinToString("\n") + "\n"
}

/** Python `repr(dataclasses.asdict(state))`, fields in HeaterState's order. */
internal fun stateRepr(s: HeaterState): String = pyDict(listOf(
    "power_on" to s.powerOn, "phase" to s.phase, "phase_raw" to s.phaseRaw, "mode" to s.mode,
    "set_level" to s.setLevel, "set_temp" to s.setTemp, "gear" to s.gear, "cabin_temp" to s.cabinTemp,
    "case_temp" to s.caseTemp, "voltage" to s.voltage, "altitude" to s.altitude,
    "altitude_unit" to s.altitudeUnit, "temp_unit" to s.tempUnit, "error_code" to s.errorCode,
    "error_text" to s.errorText, "co_ppm" to s.coPpm, "remaining_min" to s.remainingMin,
    "settings" to s.settings, "info" to s.info,
))

private fun pyDict(items: List<Pair<String, Any?>>): String =
    items.joinToString(", ", "{", "}") { (k, v) -> pyStr(k) + ": " + pyValue(v) }

private fun pyValue(v: Any?): String = when (v) {
    null -> "None"
    is Boolean -> if (v) "True" else "False"
    is Int, is Long -> v.toString()
    is Double -> pyFloat(v)
    is String -> pyStr(v)
    is Map<*, *> -> pyDict(v.entries.map { (k, x) -> k.toString() to x })
    else -> pyStr(v.toString())
}

/** Python `repr(str)`: single quotes unless the text has ' and no ", with Python's escapes. */
internal fun pyStr(s: String): String {
    val q = if ('\'' in s && '"' !in s) '"' else '\''
    val sb = StringBuilder().append(q)
    for (ch in s) {
        when {
            ch == q || ch == '\\' -> sb.append('\\').append(ch)
            ch == '\n' -> sb.append("\\n")
            ch == '\r' -> sb.append("\\r")
            ch == '\t' -> sb.append("\\t")
            ch.code < 0x20 || ch.code == 0x7F -> sb.append(String.format(Locale.ROOT, "\\x%02x", ch.code))
            else -> sb.append(ch)
        }
    }
    return sb.append(q).toString()
}

/** Python `repr(float)`: shortest digits, ".0" for whole numbers, exponent below 1e-4 or from 1e16. */
internal fun pyFloat(d: Double): String {
    if (d.isNaN()) return "nan"
    if (d.isInfinite()) return if (d > 0) "inf" else "-inf"
    if (d == 0.0) return if (1.0 / d < 0) "-0.0" else "0.0"
    val bd = BigDecimal(d.toString()).stripTrailingZeros()
    val exp = bd.precision() - bd.scale() - 1
    if (exp < -4 || exp >= 16) {
        val digits = bd.unscaledValue().abs().toString()
        val mantissa = if (digits.length > 1) "${digits[0]}.${digits.substring(1)}" else digits
        val sign = if (d < 0) "-" else ""
        return sign + mantissa + "e" + (if (exp < 0) "-" else "+") + abs(exp).toString().padStart(2, '0')
    }
    val plain = bd.toPlainString()
    return if ('.' in plain) plain else "$plain.0"
}
