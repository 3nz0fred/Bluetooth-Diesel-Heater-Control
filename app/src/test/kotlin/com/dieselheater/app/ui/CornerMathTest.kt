package com.dieselheater.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.hypot

class CornerMathTest {
    @Test
    fun no_corner_needs_no_padding() {
        assertEquals(0f, CornerMath.arcInset(0f, 0f))
        assertEquals(0f, CornerMath.safePadding(0f, 10f, 0f))
    }

    @Test
    fun a_rect_flush_with_the_screen_edge_needs_the_whole_radius() {
        assertEquals(60f, CornerMath.arcInset(60f, 0f), 0.001f)
    }

    @Test
    fun clear_of_the_curve_beyond_one_radius() {
        assertEquals(0f, CornerMath.arcInset(60f, 60f))
        assertEquals(0f, CornerMath.arcInset(60f, 200f))
    }

    @Test
    fun large_radius_pads_the_estop_clear_of_the_arc() {
        val r = 120f
        val edge = 8f                                   // the button's top edge sits 8 below the screen top
        val pad = CornerMath.safePadding(r, edge, existing = 16f)
        val x = 16f + pad                               // the button's outer edge from the screen side
        // its corner point must lie inside the circle's arc: distance from the arc centre <= r
        assertTrue(hypot(r - x, r - edge) <= r + 0.01f)
        assertTrue(pad > 0f)
    }

    @Test
    fun existing_padding_is_credited() {
        val need = CornerMath.arcInset(100f, 20f)
        assertEquals(0f, CornerMath.safePadding(100f, 20f, existing = need + 1f))
        assertEquals(need - 5f, CornerMath.safePadding(100f, 20f, existing = 5f), 0.001f)
    }

    @Test
    fun a_bigger_radius_never_needs_less() {
        assertTrue(CornerMath.arcInset(80f, 10f) > CornerMath.arcInset(40f, 10f))
    }
}
