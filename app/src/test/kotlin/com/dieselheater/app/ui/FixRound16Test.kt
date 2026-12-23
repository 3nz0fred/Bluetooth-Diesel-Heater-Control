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
    fun colour_preview_cleared_after_its_own_save() {
        assertNull(previewAfterSave(Color.Red, Color.Red))
    }

    @Test
    fun colour_preview_kept_when_a_newer_drag_is_running() {
        assertEquals(Color.Green, previewAfterSave(Color.Green, Color.Red))
        assertNull(previewAfterSave(null, Color.Red))
    }
}
