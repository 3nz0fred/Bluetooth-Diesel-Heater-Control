package com.dieselheater.core.model

import com.dieselheater.core.usage.UsageSnapshot
import java.time.LocalTime
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Units and times as shown: the same cases as Windows (test_format_js.py). Only the wording changes, never what is sent. */
class UnitsTest {
    private val metric = Shown()
    private val uk = Shown("F", altitudeUnit = "ft", volumeUnit = "gal_uk")
    private val us = uk.copy(volumeUnit = "gal_us")

    @Test
    fun `fuel in litres and gallons`() {
        assertEquals(listOf("3.1 L", "5 L", "7.5 L", "0.52 L/h", "4.2 kg"),
            listOf(metric.volume(3.14), metric.size(5.0), metric.size(7.5), metric.rate(0.52), metric.weight(4.2)))
        assertEquals(listOf("1.00 gal", "4.4 gal", "2.2 lb", "0.114 gal/h"), listOf(uk.volume(4.54609), uk.size(20.0), uk.weight(1.0), uk.rate(0.52)))
        assertEquals(listOf("1.00 gal", "5.3 gal"), listOf(us.volume(3.785411784), us.size(20.0)))
    }

    @Test
    fun `the limits shown are always accepted`() {
        for (s in listOf(metric, uk, us)) {
            assertEquals(12.5, s.fromVolume(s.toVolume(12.5)), 1e-9)
            val (lo, hi) = s.limits(0.5, 200.0)
            assertTrue(s.fromVolume(lo) in 0.5..1.0 && s.fromVolume(hi) in 199.0..200.0)
        }
    }

    @Test
    fun `readings the heater sends as text`() {
        val all = listOf("21.5 °C", "70 °F", "12.34 L", "20 L", "450 m", "2450 rpm", "16 µl", "22 ml", "3 h 20 min", "2.1 Hz", "E10")
        assertEquals(listOf("70.7 °F", "70 °F", "2.71 gal", "4.4 gal", "1476 ft") + all.drop(5), all.map(uk::text))
        assertEquals(listOf("21.5 °C", "21.1 °C", "12.34 L", "20 L", "450 m"), all.take(5).map(metric::text))
    }

    @Test
    fun `heater settings with a unit`() {
        val diff = SettingSpec("startup_temp_diff", "Restart below target by", "int", unit = "C")
        val alt = SettingSpec("altitude_correction", "Altitude correction", "int", unit = "m")
        val hz = SettingSpec("pump_min", "Lowest pump speed (Hz)", "int", scale = 10)
        // a difference of 3 °C is 5.4 °F, not 37.4
        assertEquals(listOf("Restart below target by (°F)", "5.4", "-3.6"), listOf(uk.label(diff), uk.setting(diff, 3), uk.setting(diff, -2)))
        assertEquals(listOf("Altitude correction (ft)", "984"), listOf(uk.label(alt), uk.setting(alt, 300)))
        assertEquals(listOf("Restart below target by (°C)", "3", "300"), listOf(metric.label(diff), metric.setting(diff, 3), metric.setting(alt, 300)))
        assertEquals(listOf("Lowest pump speed (Hz)", "1.4", "2"), listOf(uk.label(hz), uk.setting(hz, 14), uk.setting(hz, 20)))
        assertEquals("5", metric.setting(diff.copy(unit = "F"), 9))
    }

    @Test
    fun `targets stay whole degrees of the heater's own unit`() {
        assertEquals(listOf(68, 68, 20, 20), listOf(uk.target(20, "C"), uk.target(68, "F"), metric.target(68, "F"), metric.target(20, "C")))
        assertEquals(listOf("5.4", "3"), listOf(uk.gap(3, "C"), uk.gap(3, "F")))
    }

    @Test
    fun `times of day`() {
        val at = listOf(0, 5, 547, 719, 720, 750, 780, 1439)
        val in24 = listOf("00:00", "00:05", "09:07", "11:59", "12:00", "12:30", "13:00", "23:59")
        val in12 = listOf("12:00 AM", "12:05 AM", "9:07 AM", "11:59 AM", "12:00 PM", "12:30 PM", "1:00 PM", "11:59 PM")
        val h12 = metric.copy(clock12h = true)
        assertEquals(in24, at.map(metric::time)); assertEquals(in12, at.map(h12::time))
        assertEquals(in24, in24.map(metric::text)); assertEquals(in12, in24.map(h12::text))       // the heater's own clock is text
        val t = LocalTime.of(13, 5, 9, 42_000_000)
        assertArrayEquals(arrayOf("13:05", "13:05:09", "13:05:09.042"), arrayOf(metric.stamp(t), metric.stamp(t, 's'), metric.stamp(t, 'm')))
        assertArrayEquals(arrayOf("1:05 PM", "1:05:09 PM", "1:05:09.042 PM"), arrayOf(h12.stamp(t), h12.stamp(t, 's'), h12.stamp(t, 'm')))
    }

    @Test
    fun `labels on the heater picture, each with its own switch`() {
        val u = UsageSnapshot(0.0, 0.0, 5.0, 3.12, 62.4, null, null, 0.16, 0.52, 1.0, false, sootPct = 11.6)
        assertEquals("62 % · 3.1 L" to "12 %", metric.fuelTag(u) to metric.sootTag(u))
        assertEquals("62 % · 0.69 gal", uk.fuelTag(u))
        assertEquals(null to "12 %", metric.copy(labelFuel = false).let { it.fuelTag(u) to it.sootTag(u) })
        assertEquals("62 % · 3.1 L" to null, metric.copy(labelSoot = false).let { it.fuelTag(u) to it.sootTag(u) })
        val off = u.copy(tracking = false)
        assertEquals(null to null, metric.fuelTag(off) to metric.sootTag(off))
        assertEquals(null to null, metric.fuelTag(null) to metric.sootTag(null))
    }
}
