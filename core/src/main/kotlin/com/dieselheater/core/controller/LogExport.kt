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

private val MAC_PATTERN = Regex("\\b(?:[0-9A-Fa-f]{2}:){3}((?:[0-9A-Fa-f]{2}:){2}[0-9A-Fa-f]{2})\\b")

/** Some heaters carry their address in their name, such as BYD-AABBCCDDEEFF (but leave UUIDs alone). */
private val BARE_MAC_PATTERN =
    Regex("(?<![0-9A-Fa-f])(?<![0-9A-Fa-f]{4}-)[0-9A-Fa-f]{6,}([0-9A-Fa-f]{6})(?![0-9A-Fa-f])")

private fun maskAddress(text: String): String = BARE_MAC_PATTERN.replace(
    MAC_PATTERN.replace(text) { "**:**:**:" + it.groupValues[1] }) { "******" + it.groupValues[1] }

/** Hcalory MVP2 sign-in: the PIN is in our message and repeated in the heater's reply. */
private fun redactHcaloryPin(hex: String): String {
    val parts = hex.trim().split(' ').toMutableList()
    if (parts.size < 18 || parts[0] != "00" || parts[7].lowercase() !in setOf("0a", "0b") || !parts[8].equals("0c", ignoreCase = true)) return hex
    for (i in 13..16) parts[i] = "**"
    parts[parts.lastIndex] = "**"
    return parts.joinToString(" ")
}

/** Replies that repeat a PIN or password (Hcalory's sign-in, Sunster Neo's settings) or hold a Neo's serial number. */
internal fun redactRxHex(hex: String): String {
    val parts = redactHcaloryPin(hex).trim().split(' ').toMutableList()
    if (parts.size > 2 && parts[0].equals("5d", ignoreCase = true) && parts[1].toIntOrNull(16) == parts.size - 2) {
        val hide = if (parts.size >= 23) 3..10 else 2..parts.lastIndex
        return parts.mapIndexed { i, x -> if (i in hide || i >= parts.size - 2) "**" else x }.joinToString(" ")
    }
    if (parts.size < 23 || !parts[0].equals("5c", ignoreCase = true) || parts[1].toIntOrNull(16) != parts.size - 2) return redactHcaloryPin(hex)
    for (i in (17..20) + (parts.size - 2..parts.lastIndex)) parts[i] = "**"       // the check bytes would give it away
    return parts.joinToString(" ")
}

private fun redactTxHex(hex: String): String {
    if (hex.isBlank()) return hex
    val parts = redactHcaloryPin(hex).trim().split(' ').toMutableList()
    if (parts.size >= 8 && parts[0].equals("aa", ignoreCase = true) &&
        (parts[1].equals("55", ignoreCase = true) || parts[1].equals("66", ignoreCase = true))
    ) {
        parts[2] = "**"
        parts[3] = "**"
        parts[parts.lastIndex] = "**"                 // a checksum over the PIN would give it away
    } else if (parts.size >= 14 && parts[0].equals("29", ignoreCase = true) &&
        parts[1].equals("0d", ignoreCase = true) &&
        (parts[2].equals("5c", ignoreCase = true) || parts[2].equals("5d", ignoreCase = true))
    ) {
        for (i in 8..11) parts[i] = "**"
        for (i in parts.size - 2..parts.lastIndex) parts[i] = "**"
    } else if (parts.size >= 11 && parts[0].equals("fe", ignoreCase = true) &&
        parts[1].equals("aa", ignoreCase = true) && parts[4].equals("0b", ignoreCase = true) &&
        parts[6].equals("06", ignoreCase = true) && parts[7].equals("00", ignoreCase = true)
    ) {
        for (i in 8..10) parts[i] = "**"
    }
    return parts.joinToString(" ")
}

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
        "Device: " + (snap.device?.let { pyDict(listOf("address" to maskAddress(it.address), "name" to maskAddress(it.name))) } ?: "None"),
        "Protocol: " + (snap.familyLabel ?: "None"),
        "State: " + (snap.state?.let(::stateRepr) ?: "None"),
        "",
    )
    for (e in entries) {
        val time = Instant.ofEpochSecond(floor(e.t).toLong()).atZone(zone)
        val stamp = STAMP.format(time) + "." + String.format(Locale.ROOT, "%03d", (e.t % 1.0 * 1000).toInt())
        val hexOut = if (e.dir.equals("tx", ignoreCase = true)) redactTxHex(e.hex) else redactRxHex(e.hex)
        lines += "$stamp  ${e.dir.uppercase(Locale.ROOT).padEnd(5)}  ${hexOut.padEnd(150)}  ${maskAddress(e.note)}".trimEnd()
    }
    return lines.joinToString("\n") + "\n"
}

/** Python `repr(dataclasses.asdict(state))`, fields in HeaterState's order, serial number and board info hidden. */
internal fun stateRepr(s: HeaterState): String = pyDict(listOf(
    "power_on" to s.powerOn, "phase" to s.phase, "phase_raw" to s.phaseRaw, "mode" to s.mode,
    "set_level" to s.setLevel, "set_temp" to s.setTemp, "gear" to s.gear, "cabin_temp" to s.cabinTemp,
    "case_temp" to s.caseTemp, "voltage" to s.voltage, "altitude" to s.altitude,
    "altitude_unit" to s.altitudeUnit, "temp_unit" to s.tempUnit, "error_code" to s.errorCode,
    "error_text" to s.errorText, "co_ppm" to s.coPpm, "remaining_min" to s.remainingMin, "priming_remaining_s" to s.primingRemainingS,
    "settings" to s.settings, "info" to s.info.mapValues { (k, v) -> if (k in PRIVATE_INFO) "**" else v },
    "timers" to s.timers?.map { mapOf("enabled" to it.enabled, "days" to it.days, "on" to it.on, "off" to it.off, "minutes" to it.minutes,
        "repeat" to it.repeat, "mode" to it.mode, "value" to it.value) },
    "scenes" to s.scenes?.map { mapOf("id" to it.id, "temp" to it.temp, "diff" to it.diff) }, "scene" to s.scene,
    "pump_on" to s.pumpOn, "glow_on" to s.glowOn,
))

private fun pyDict(items: List<Pair<String, Any?>>): String =
    items.joinToString(", ", "{", "}") { (k, v) -> pyStr(k) + ": " + pyValue(v) }

private fun pyValue(v: Any?): String = when (v) {
    null -> "None"
    is Boolean -> if (v) "True" else "False"
    is Int, is Long -> v.toString()
    is Double -> pyFloat(v)
    is String -> pyStr(v)
    is List<*> -> v.joinToString(", ", "[", "]") { pyValue(it) }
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
