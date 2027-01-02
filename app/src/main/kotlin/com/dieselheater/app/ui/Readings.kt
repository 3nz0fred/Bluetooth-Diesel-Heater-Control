package com.dieselheater.app.ui

import com.dieselheater.core.protocols.CLOCK_NAMES

// Where the dashboard puts each extra reading a heater sends (readings.js): beside its part on the drawing, in a tile, or in the line of facts.

private val PartReadings = setOf("Fan speed", "Fuel pump", "Glow plug")
private val Live = setOf(
    "Fuel used", "Fuel used this run", "Heating time this run (heater)", "Heater run time", "Ignitions", "Fuel level", "Intake temp", "Outlet temp", "Level target", "Altitude sensor",
)
private val Raw = setOf("Glow plug (raw)", "Run state (raw)", "Board info", "Fault family")     // for the Log page only

class SplitReadings(val live: List<Pair<String, String>>, val facts: List<Pair<String, String>>)

/**
 * [labelled]: the drawing shows the part readings; without its labels they go in tiles. The pump is always in a tile: its label
 * goes below the drawing and is left out where there is no room for it.
 */
fun splitReadings(info: Map<String, String>, labelled: Boolean): SplitReadings {
    val shown = info.filter { (k, v) -> v.isNotEmpty() && k !in Raw }.toList()
    val (parts, others) = shown.partition { it.first in PartReadings }
    val (live, facts) = others.partition { it.first in Live }
    return SplitReadings((if (labelled) parts.filter { it.first == "Fuel pump" } else parts) + live, facts.sortedBy { it.first !in CLOCK_NAMES })
}

/** A part's reading, or what it is doing: "Off" says more than "0 rpm". */
fun partWord(value: String?, doing: String): String {
    val number = value?.substringBefore(' ')?.toDoubleOrNull() ?: 0.0
    return if (!value.isNullOrEmpty() && (number != 0.0 || doing != "Off")) value else doing
}
