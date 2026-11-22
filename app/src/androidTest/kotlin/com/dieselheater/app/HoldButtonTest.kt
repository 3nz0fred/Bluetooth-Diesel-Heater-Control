package com.dieselheater.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.down
import androidx.compose.ui.test.up
import androidx.compose.ui.test.click
import androidx.compose.ui.test.center
import com.dieselheater.app.ui.components.HoldButton
import com.dieselheater.app.ui.theme.HeaterTheme
import com.dieselheater.app.ui.theme.ThemeChoice
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class HoldButtonTest {
    @get:Rule
    val rule = createComposeRule()

    private var fired = 0
    private var choice by mutableStateOf(ThemeChoice.DARK)
    private var enabled by mutableStateOf(true)

    @Before
    fun setUp() {
        fired = 0
        choice = ThemeChoice.DARK
        enabled = true
        // Frames are advanced by hand: the neon theme has endless animations and the clock must be ours.
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HeaterTheme(
                choice = choice,
                neonGlow = Color(0xFFFF2BD6),
                neonAccent = Color(0xFF00F0FF),
                calm = false,
            ) {
                HoldButton(label = "Hold to start", enabled = enabled, onConfirmed = { fired++ })
            }
        }
        rule.mainClock.advanceTimeByFrame()
    }

    @Test
    fun tap_does_not_fire() {
        rule.onNodeWithText("Hold to start", ignoreCase = true).performTouchInput { click() }
        rule.mainClock.advanceTimeBy(1_500)
        assertEquals(0, fired)
    }

    @Test
    fun hold_600ms_fires_once() {
        rule.onNodeWithText("Hold to start", ignoreCase = true).performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(560)
        assertEquals("not before the hold completes", 0, fired)
        rule.mainClock.advanceTimeBy(90)
        assertEquals(1, fired)
        rule.mainClock.advanceTimeBy(2_000)   // still holding: no repeat
        assertEquals(1, fired)
        rule.onNodeWithText("Hold to start", ignoreCase = true).performTouchInput { up() }
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals(1, fired)
    }

    @Test
    fun release_early_cancels() {
        rule.onNodeWithText("Hold to start", ignoreCase = true).performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(300)
        rule.onNodeWithText("Hold to start", ignoreCase = true).performTouchInput { up() }
        rule.mainClock.advanceTimeBy(1_500)
        assertEquals(0, fired)
    }

    @Test
    fun recomposition_mid_hold_fires_once() {
        rule.onNodeWithText("Hold to start", ignoreCase = true).performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(300)
        choice = ThemeChoice.NEON               // theme swapped mid-hold: new tokens, new fonts, new shape
        rule.mainClock.advanceTimeBy(350)       // 650 ms in
        assertEquals(1, fired)
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals(1, fired)
        rule.onNodeWithText("Hold to start", ignoreCase = true).performTouchInput { up() }
        assertEquals(1, fired)
    }

    @Test
    fun disabled_never_fires() {
        enabled = false
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithText("Hold to start", ignoreCase = true).performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(1_500)
        assertEquals(0, fired)
    }

    @Test
    fun disabled_looks_disabled() {
        // I3: a refused hold button used to look fully live. Its pixels must clearly differ from the enabled button's.
        val live = rule.onNodeWithText("Hold to start", ignoreCase = true).captureToImage().toPixelMap()
        enabled = false
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        val dim = rule.onNodeWithText("Hold to start", ignoreCase = true).captureToImage().toPixelMap()
        assertEquals(live.width, dim.width)
        var diff = 0L
        var n = 0
        for (y in 0 until live.height step 2) for (x in 0 until live.width step 2) {
            val a = live[x, y]
            val b = dim[x, y]
            diff += (Math.abs(a.red - b.red) * 255).toInt() + (Math.abs(a.green - b.green) * 255).toInt() + (Math.abs(a.blue - b.blue) * 255).toInt()
            n += 3
        }
        val mean = diff.toDouble() / n
        assertTrue("disabled and enabled look alike (mean channel difference $mean of 255)", mean > 10.0)
        rule.onNodeWithText("Hold to start", ignoreCase = true).onParent().assertIsNotEnabled()
    }

    @Test
    fun disabling_mid_hold_cancels() {
        rule.onNodeWithText("Hold to start", ignoreCase = true).performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(300)
        enabled = false                          // link dropped / command in flight mid-hold
        rule.mainClock.advanceTimeBy(400)        // past 600 ms
        assertEquals(0, fired)
        rule.onNodeWithText("Hold to start", ignoreCase = true).performTouchInput { up() }
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals(0, fired)
    }
}
