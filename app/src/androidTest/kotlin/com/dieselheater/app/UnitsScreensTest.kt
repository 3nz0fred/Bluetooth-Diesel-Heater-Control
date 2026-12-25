package com.dieselheater.app

import android.Manifest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.dieselheater.app.ui.HeaterRoot
import com.dieselheater.app.ui.HeaterViewModel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Units, the 12-hour clock and the labels on the heater picture, over the demo heater. Pictures go to /data/local/tmp/u_*.png. */
class UnitsScreensTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS,
    )

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private lateinit var vm: HeaterViewModel
    private val defaults = mapOf(
        "units" to JsonPrimitive(""), "clock_12h" to JsonPrimitive(false), "label_fuel" to JsonPrimitive(true), "label_soot" to JsonPrimitive(true),
        "calm_visuals" to JsonPrimitive(true),
    )

    private fun start(calm: Boolean) {
        vm = newViewModel()
        rule.setContent { HeaterRoot(vm, forceCalm = calm) }
        runBlocking {
            vm.saveConfigNow(defaults + ("calm_visuals" to JsonPrimitive(calm)))
            vm.startDemoNow()
        }
        rule.waitUntil(30_000) { vm.snapshot.value.let { it.link == "connected" && it.state != null && it.fresh && it.usage != null } }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Hold to start", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @After
    fun tearDown() {
        runBlocking { vm.saveConfigNow(defaults) }
        cleanUp(vm)
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        Thread.sleep(1_200)
        rule.waitForIdle()
        Thread.sleep(300)
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/u_$name.png")
        java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
        pfd.close()
    }

    private fun has(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun picture(text: String) = rule.onAllNodes(hasContentDescription(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun set(vararg v: Pair<String, JsonPrimitive>) = runBlocking { vm.saveConfigNow(mapOf(*v)) }

    @Test
    fun choosing_units_and_clock_changes_the_words_and_sends_nothing() {
        start(calm = true)
        shot("calm")
        rule.onNodeWithTag("tab_settings").performClick()
        rule.onNodeWithContentDescription("Emergency stop").assertIsDisplayed()
        val sent = { vm.log.value.count { it.dir == "tx" && it.note != "status request" } }
        val before = sent()
        rule.onNodeWithTag("units_US (°F, ft, US gal)").performScrollTo().performClick()
        rule.onNodeWithTag("clock_12-hour (1:05 PM)").performScrollTo().performClick()
        rule.waitUntil(5_000) { vm.snapshot.value.shown.let { it.volumeUnit == "gal_us" && it.clock12h } }
        shot("app")
        assertTrue(has("Restart below target by (°F)") && has("Altitude correction (ft)") && has("5.4"))
        assertTrue(has("Unknown").not())
        rule.onNodeWithTag("setting_startup_temp_diff_plus").performScrollTo()
        shot("heater")
        rule.onNodeWithTag("timer_0_start").performScrollTo()
        assertTrue(has(" AM") || has(" PM"))
        shot("timers")
        rule.onNodeWithTag("timer_0_start").performClick()
        shot("dialog")
        rule.onAllNodesWithText("Cancel")[0].performClick()
        rule.onNodeWithTag("tank_field").performScrollTo()
        assertTrue(has("5.3 gal") && has("gallons per hour"))
        shot("fuel")
        assertEquals(before, sent())
        rule.onNodeWithTag("tab_history").performClick()
        shot("history")
        rule.onNodeWithTag("tab_log").performClick()
        shot("log")
        rule.onNodeWithTag("tab_heater").performClick()
        rule.waitForIdle()
        assertTrue(picture("Fuel 100 % · 5.28 gal") && picture("Soot 0 %"))
        set("label_fuel" to JsonPrimitive(false))
        rule.waitUntil(5_000) { !picture("Fuel 100 %") && picture("Soot 0 %") }
        set("label_fuel" to JsonPrimitive(true), "label_soot" to JsonPrimitive(false))
        rule.waitUntil(5_000) { picture("Fuel 100 %") && !picture("Soot 0 %") }
        set("label_soot" to JsonPrimitive(true))
        rule.onNodeWithTag("chart_dashboard").performScrollTo()
        shot("calm_end")
    }

    @Test
    fun the_live_picture_carries_both_estimates() {
        start(calm = false)
        if (rule.onAllNodesWithTag("section_1").fetchSemanticsNodes().isEmpty()) return            // no live picture on this device
        assertTrue(picture("fuel 100 % · 20.0 L") && picture("soot 0 %"))
        runBlocking { vm.withController { it.power(true) } }
        rule.waitUntil(120_000) { vm.snapshot.value.state?.phase == "running" }
        shot("live")
        rule.onNodeWithTag("section_1").performClick()
        shot("live_tank")
        rule.onNodeWithTag("section_2").performClick()
        shot("live_soot")
        assertTrue(rule.onAllNodesWithContentDescription("Emergency stop").fetchSemanticsNodes().isNotEmpty())
    }
}
