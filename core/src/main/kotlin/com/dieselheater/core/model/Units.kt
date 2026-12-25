package com.dieselheater.core.model

import com.dieselheater.core.usage.UsageSnapshot
import java.time.LocalTime
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

private const val M_TO_FT = 3.28084
private const val KG_TO_LB = 2.2046226218
private val CLOCK = Regex("""(\d\d):(\d\d)""")
private val QUANTITY = Regex("""(-?\d+(?:\.\d+)?) (°C|°F|L|m|ft)""")

private fun fixed(v: Double, digits: Int) = "%.${digits}f".format(Locale.ROOT, v)

/** One decimal at most: "5", "7.5". */
private fun short(v: Double): String = fixed(v, 1).removeSuffix(".0").let { if (it == "-0") "0" else it }

/**
 * How things are shown (Settings, "Units" and "Clock"; Windows: units.py and web/format.js). Only the wording: everything the
 * app keeps or sends stays in litres, °C, the heater's own unit ([stepUnit]) and minutes after midnight.
 */
@Serializable
data class Shown(
    @SerialName("temp_unit") val tempUnit: String = "C",
    @SerialName("step_unit") val stepUnit: String = "C",
    val altitude: Int? = null,
    @SerialName("altitude_unit") val altitudeUnit: String = "m",
    @SerialName("volume_unit") val volumeUnit: String = "L",         // L, gal_uk, gal_us
    @Transient val clock12h: Boolean = false,
    @Transient val labelFuel: Boolean = true,                        // on the heater picture
    @Transient val labelSoot: Boolean = true,
) {
    private val metric get() = volumeUnit == "L"
    private val feet get() = altitudeUnit == "ft"
    private val inF get() = tempUnit == "F"
    private val litres get() = when (volumeUnit) { "gal_uk" -> 4.54609; "gal_us" -> 3.785411784; else -> 1.0 }

    // fuel: litres in, litres out
    val volumeName: String get() = if (metric) "L" else "gal"
    val volumeWord: String get() = if (metric) "litres" else "gallons"
    fun toVolume(l: Double): Double = l / litres
    fun fromVolume(v: Double): Double = v * litres
    fun volume(l: Double): String = "${fixed(toVolume(l), if (metric) 1 else 2)} $volumeName"
    fun sizeNumber(l: Double): String = short(toVolume(l))
    fun size(l: Double): String = "${sizeNumber(l)} $volumeName"
    fun rateNumber(l: Double): String = fixed(toVolume(l), if (metric) 2 else 3)
    fun rate(l: Double): String = "${rateNumber(l)} $volumeName/h"
    fun weight(kg: Double): String = if (metric) "${fixed(kg, 1)} kg" else "${fixed(kg * KG_TO_LB, 1)} lb"

    /** A range to print, rounded inwards so that both ends are accepted. */
    fun limits(lo: Double, hi: Double): Pair<Double, Double> =
        ceil(toVolume(lo) * 10 - 1e-9) / 10 to floor(toVolume(hi) * 10 + 1e-9) / 10

    // temperatures held in the heater's own unit ("C" or "F"): a target, and a difference between two
    private fun same(own: String) = (own == "F") == inF
    fun target(v: Int, own: String): Int = pyRound(if (same(own)) v.toDouble() else if (inF) v * 9 / 5.0 + 32 else (v - 32) * 5 / 9.0)
    fun gap(v: Int, own: String): String = short(if (same(own)) v.toDouble() else if (inF) v * 9 / 5.0 else v * 5 / 9.0)

    // a heater setting that carries a unit of its own
    fun label(spec: SettingSpec): String = when (spec.unit) {
        "C", "F" -> "${spec.label} (°$tempUnit)"
        "m", "ft" -> "${spec.label} ($altitudeUnit)"
        else -> spec.label
    }

    fun setting(spec: SettingSpec, v: Int): String = when (spec.unit) {
        "C", "F" -> gap(v, spec.unit)
        "m", "ft" -> if ((spec.unit == "ft") == feet) "$v" else "${pyRound(if (feet) v * M_TO_FT else v / M_TO_FT)}"
        else -> if (v % spec.scale == 0) "${v / spec.scale}" else (v.toDouble() / spec.scale).toString()
    }

    // times: minutes after midnight, or a local time with seconds ('s') or milliseconds ('m')
    fun time(minutes: Int): String = clock(minutes / 60 % 24, minutes % 60, "")
    fun stamp(t: LocalTime, to: Char = ' '): String = clock(
        t.hour, t.minute,
        (if (to == ' ') "" else ":%02d".format(Locale.ROOT, t.second)) + if (to == 'm') ".%03d".format(Locale.ROOT, t.nano / 1_000_000) else "",
    )

    private fun clock(h: Int, m: Int, rest: String): String =
        if (clock12h) "%d:%02d%s %s".format(Locale.ROOT, if (h % 12 == 0) 12 else h % 12, m, rest, if (h >= 12) "PM" else "AM")
        else "%02d:%02d%s".format(Locale.ROOT, h, m, rest)

    /** A reading the heater sends as text: "21.5 °C", "12.34 L", "450 m", its clock. */
    fun text(s: String): String {
        CLOCK.matchEntire(s)?.let { return time(it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt()) }
        val (number, unit) = QUANTITY.matchEntire(s)?.destructured ?: return s
        val v = number.toDouble()
        return when (unit) {
            "L" -> if (metric) s else "${fixed(toVolume(v), if (number.substringAfter('.', "").length >= 2) 2 else 1)} gal"
            "m", "ft" -> if ((unit == "ft") == feet) s else "${pyRound(if (feet) v * M_TO_FT else v / M_TO_FT)} $altitudeUnit"
            else -> if ((unit == "°F") == inF) s else "${short(if (inF) v * 9 / 5 + 32 else (v - 32) * 5 / 9)} °$tempUnit"
        }
    }

    // labels on the heater picture; null when switched off or nothing is estimated
    fun fuelTag(u: UsageSnapshot?): String? = u?.takeIf { it.tracking && labelFuel }?.let { "${pyRound(it.fuelPct)} % · ${volume(it.fuelLeftL)}" }
    fun sootTag(u: UsageSnapshot?): String? = u?.takeIf { it.tracking && labelSoot }?.let { "${pyRound(it.sootPct)} %" }
}

/** [units]: "" (temperatures as the heater, fuel in litres), metric, imperial or us. Works without a heater too. */
fun shown(p: Protocol?, units: String): Shown {
    val s = p?.state
    val ownAlt = s?.altitudeUnit ?: "m"
    val (temp, alt, volume) = when (units) {
        "metric" -> Triple("C", "m", "L")
        "imperial" -> Triple("F", "ft", "gal_uk")
        "us" -> Triple("F", "ft", "gal_us")
        else -> Triple(s?.tempUnit ?: "C", ownAlt, "L")
    }
    val height = s?.altitude?.let { if (alt == ownAlt) it else pyRound(if (alt == "ft") it * M_TO_FT else it / M_TO_FT) }
    return Shown(temp, p?.countsIn ?: "C", height, alt, volume)
}
