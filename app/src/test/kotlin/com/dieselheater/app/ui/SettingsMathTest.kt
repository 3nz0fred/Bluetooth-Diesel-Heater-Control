package com.dieselheater.app.ui

import androidx.compose.ui.graphics.Color
import com.dieselheater.app.ui.components.ColourMath
import com.dieselheater.app.ui.screens.logFileName
import com.dieselheater.app.ui.screens.shareText
import java.time.Instant
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SettingsMathTest {
    @Test
    fun hex_round_trip() {
        assertEquals(Color(0xFFFF2BD6), ColourMath.parseHex("#ff2bd6"))
        assertEquals(Color(0xFF00F0FF), ColourMath.parseHex("00F0FF"))
        assertEquals("#ff2bd6", ColourMath.toHex(Color(0xFFFF2BD6)))
        assertNull(ColourMath.parseHex("#ff2bd"))
        assertNull(ColourMath.parseHex("#gg2bd6"))
    }

    @Test
    fun hsv_round_trip_keeps_the_colour() {
        for (c in listOf(0xFFFF2BD6, 0xFF00F0FF, 0xFFB6FF00, 0xFF808080, 0xFF102030)) {
            val (h, s, v) = ColourMath.toHsv(Color(c))
            assertEquals(ColourMath.toHex(Color(c)), ColourMath.toHex(ColourMath.fromHsv(h, s, v)))
        }
        assertEquals(Color(0xFFFF0000), ColourMath.fromHsv(0f, 1f, 1f))
        assertEquals(Color(0xFF00FF00), ColourMath.fromHsv(120f, 1f, 1f))
        assertEquals(Color(0xFFFFFFFF), ColourMath.fromHsv(200f, 0f, 1f))
    }

    @Test
    fun log_file_name_is_windows_style() {
        val t = Instant.parse("2026-03-07T14:05:09Z")
        assertEquals("heater-log-20260307-140509.txt", logFileName(t, ZoneId.of("UTC")))
        assertEquals("heater-log-20260307-150509.txt", logFileName(t, ZoneId.of("Europe/Paris")))
    }

    @Test
    fun share_text_is_cut_from_the_front_when_too_long() {
        val header = "Bluetooth Diesel Heater Control 1.0.0 (revision 1) diagnostics log\n"
        val lines = (1..5000).joinToString("") { "line $it\n" }
        assertEquals(header + lines, shareText(header + lines, 1_000_000))
        val cut = shareText(header + lines, 2_000)
        assertTrue(cut.length <= 2_200)
        assertTrue(cut.startsWith("Bluetooth Diesel Heater Control 1.0.0"))
        assertTrue(cut.endsWith("line 5000\n"))
        assertTrue(cut.contains("shortened"))
    }

    @Test
    fun supply_voltage_shows_dashes_for_an_impossible_reading() {
        assertEquals("--", com.dieselheater.app.ui.screens.formatSupply(0.0))
        assertEquals("--", com.dieselheater.app.ui.screens.formatSupply(null))
        assertEquals("--", com.dieselheater.app.ui.screens.formatSupply(4.9))
        assertEquals("--", com.dieselheater.app.ui.screens.formatSupply(6553.5))
        assertEquals("13.1 V", com.dieselheater.app.ui.screens.formatSupply(13.1))
        assertEquals("12 V", com.dieselheater.app.ui.screens.formatSupply(12.0, "ABBA"))       // it sends whole volts
        assertEquals(false, com.dieselheater.app.ui.screens.isLowSupplyVoltage(11.0, family = "ABBA"))
        assertEquals(true, com.dieselheater.app.ui.screens.isLowSupplyVoltage(10.0, family = "ABBA"))
    }

    @Test
    fun exchanger_shows_dashes_when_the_heater_measures_nothing() {
        fun shown(case: Double?, volts: Double?) = com.dieselheater.app.ui.scene.partWords(
            com.dieselheater.core.model.HeaterState(caseTemp = case, voltage = volts), com.dieselheater.app.ui.scene.Parts())["Exchanger"]
        assertEquals("--", shown(0.0, 0.0))
        assertEquals("--", shown(-17.8, 0.0))                 // 0 °F
        assertEquals("0°", shown(0.0, 12.6))                  // a frosty morning is a real reading
        assertEquals("165°", shown(165.0, 0.0))
        assertEquals("0°", shown(0.0, null))
    }

    @Test
    fun log_screen_state_follows_the_switch() {
        assertEquals(true, com.dieselheater.app.ui.screens.logOff(mapOf("diagnostics_log" to kotlinx.serialization.json.JsonPrimitive(false))))
        assertEquals(false, com.dieselheater.app.ui.screens.logOff(emptyMap()))
        assertEquals("Nothing is being recorded. Turn on \"Keep a log\" to record Bluetooth traffic.", com.dieselheater.app.ui.screens.LOG_OFF_TEXT)
    }
}
