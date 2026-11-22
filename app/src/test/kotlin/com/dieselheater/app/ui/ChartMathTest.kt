package com.dieselheater.app.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.isUnspecified
import com.dieselheater.app.ui.screens.chartPoints
import com.dieselheater.app.ui.screens.chartRange
import com.dieselheater.core.controller.HistoryPoint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChartMathTest {
    private fun pt(t: Double, cabin: Double?, seq: Int = t.toInt()) = HistoryPoint(seq, t, cabin, null, null, null)

    @Test
    fun window_clips_old_points() {
        // now = 1000 s, a 5 minute window starts at 700 s; a reading every 10 s from 640 s: the first six are too old
        val points = (640..1000 step 10).map { pt(it.toDouble(), 10.0 + (it - 700) / 30.0) }
        val out = chartPoints(points, 300, 1000.0, 300f, 100f) { it.cabin }
        assertEquals(31, out.size)
        assertEquals(0f, out.first().x, 0.01f)         // the window's left edge (700 s)
        assertEquals(300f, out.last().x, 0.01f)        // now: the right edge
        assertEquals(150f, out[15].x, 0.01f)           // 850 s: halfway
        // higher values are higher up (smaller y); the range is the data's own: 10 at the bottom, 20 at the top
        assertEquals(100f, out.first().y, 0.01f)
        assertEquals(0f, out.last().y, 0.01f)
        assertEquals(50f, out[15].y, 0.01f)
        assertTrue(out.all { it.x >= 0f })
    }

    @Test
    fun null_values_make_gaps() {
        val points = listOf(pt(990.0, 20.0), pt(992.0, null), pt(994.0, null), pt(996.0, 22.0), pt(998.0, 23.0))
        val out = chartPoints(points, 60, 1000.0, 600f, 100f) { it.cabin }
        // one marker for the gap (however many nulls), none at the ends
        assertEquals(4, out.size)
        assertTrue(out[1].isUnspecified)
        assertTrue(out[0].isSpecified && out[2].isSpecified && out[3].isSpecified)
    }

    @Test
    fun long_silence_also_makes_a_gap() {
        // readings 40 s apart (the heater went quiet): the line must not be drawn across the silence
        val out = chartPoints(listOf(pt(900.0, 20.0), pt(940.0, 21.0)), 300, 1000.0, 300f, 100f) { it.cabin }
        assertEquals(3, out.size)
        assertEquals(Offset.Unspecified, out[1])
    }

    @Test
    fun shared_range_puts_two_series_on_one_scale() {
        val points = listOf(
            HistoryPoint(1, 990.0, 18.0, 22.0, null, null),
            HistoryPoint(2, 1000.0, 20.0, 22.0, null, null),
        )
        val (lo, hi) = chartRange(points, 60, 1000.0, listOf<(HistoryPoint) -> Double?>({ it.cabin }, { it.target }), minSpan = 4.0)
        assertEquals(18.0, lo, 0.001)
        assertEquals(22.0, hi, 0.001)
        val room = chartPoints(points, 60, 1000.0, 100f, 100f, lo, hi) { it.cabin }
        val target = chartPoints(points, 60, 1000.0, 100f, 100f, lo, hi) { it.target }
        assertEquals(0f, target[0].y, 0.01f)      // 22 is the top of the shared scale
        assertEquals(100f, room[0].y, 0.01f)      // 18 the bottom
    }

    @Test
    fun flat_data_gets_a_minimum_span() {
        val points = listOf(pt(990.0, 20.0), pt(1000.0, 20.0))
        val (lo, hi) = chartRange(points, 60, 1000.0, listOf<(HistoryPoint) -> Double?>({ it.cabin }), minSpan = 4.0)
        assertEquals(4.0, hi - lo, 0.001)
        assertEquals(20.0, (lo + hi) / 2, 0.001)
    }

    @Test
    fun empty_window_has_no_points() {
        assertEquals(emptyList<Offset>(), chartPoints(emptyList(), 300, 1000.0, 300f, 100f) { it.cabin })
    }
}
