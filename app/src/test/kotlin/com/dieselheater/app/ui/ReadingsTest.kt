package com.dieselheater.app.ui

import com.dieselheater.app.ui.scene.heaterParts
import com.dieselheater.app.ui.scene.partWords
import com.dieselheater.core.model.HeaterState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The same cases as tests/test_readings_js.py in the Windows app. */
class ReadingsTest {
    private val info = linkedMapOf(
        "Firmware" to "2.1", "Fan speed" to "2450 rpm", "Fuel pump" to "2.1 Hz", "Outlet temp" to "80 °C",
        "Something new" to "7", "Run state (raw)" to "3", "Tank" to "", "Clock last set" to "10:19",
    )

    @Test
    fun `each reading goes beside its part or in a tile or in the facts`() {
        val r = splitReadings(info, labelled = true)
        // the pump always has a tile: its label is the one below the drawing, and is left out where there is no room for it
        assertEquals(listOf("Fuel pump" to "2.1 Hz", "Outlet temp" to "80 °C"), r.live)
        // the clock leads, unknown readings are kept, raw codes stay on the Log page
        assertEquals(listOf("Clock last set" to "10:19", "Firmware" to "2.1", "Something new" to "7"), r.facts)
    }

    @Test
    fun `part readings become tiles when the drawing has no labels`() =
        assertEquals(listOf("Fan speed" to "2450 rpm", "Fuel pump" to "2.1 Hz", "Outlet temp" to "80 °C"), splitReadings(info, labelled = false).live)

    @Test
    fun `a part that is off says so instead of zero`() {
        assertEquals(listOf("Off", "0 rpm", "2.1 Hz", "Running"),
            listOf(partWord("0 rpm", "Off"), partWord("0 rpm", "Running"), partWord("2.1 Hz", "Off"), partWord(null, "Running")))
        val s = HeaterState(phase = "running", mode = "level", setLevel = 5, info = mutableMapOf("Fan speed" to "2450 rpm", "Glow plug" to "0.0 W"))
        val w = partWords(s, heaterParts(s))
        assertEquals(listOf("2450 rpm", "Off", "Running"), listOf(w["Fan"], w["Glow plug"], w["Fuel pump"]))
    }
}
