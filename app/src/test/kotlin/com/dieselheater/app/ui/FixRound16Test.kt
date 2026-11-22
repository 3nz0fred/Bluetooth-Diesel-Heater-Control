package com.dieselheater.app.ui

import androidx.compose.ui.graphics.Color
import com.dieselheater.app.ui.screens.SizeCache
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class FixRound16Test {
    @Test
    fun chart_cache_builds_once_per_size() {
        val cache = SizeCache<String>()
        var builds = 0
        val build = { builds++; "model$builds" }
        assertEquals("model1", cache.get(300f, 100f, build))
        assertEquals("model1", cache.get(300f, 100f, build))      // a redraw: nothing rebuilt
        assertEquals(1, builds)
        assertEquals("model2", cache.get(320f, 100f, build))      // a new size
        assertEquals(2, builds)
    }

    @Test
    fun neon_preview_cleared_after_its_own_save() {
        val a = Color(0xFFFF0000) to Color(0xFF00FF00)
        assertNull(neonPreviewAfterSave(a, a))
    }

    @Test
    fun neon_preview_kept_when_a_newer_drag_is_running() {
        val saved = Color(0xFFFF0000) to Color(0xFF00FF00)
        val newer = Color(0xFF123456) to Color(0xFF00FF00)
        assertEquals(newer, neonPreviewAfterSave(newer, saved))
        assertNull(neonPreviewAfterSave(null, saved))
    }
}
