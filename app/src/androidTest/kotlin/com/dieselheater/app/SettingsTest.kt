package com.dieselheater.app

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.rule.GrantPermissionRule
import com.dieselheater.app.ui.HeaterRoot
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.int
import com.dieselheater.app.ui.string
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The settings screen over the demo heater, through the real service. */
@OptIn(ExperimentalTestApi::class)
class SettingsTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS,
    )

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private lateinit var vm: HeaterViewModel

    private val defaults = mapOf(
        "look_colour" to JsonPrimitive("ember"), "pin" to JsonPrimitive(1234),
        "look_mode" to JsonPrimitive("dark"), "look_surface" to JsonPrimitive("glass"), "look_custom" to JsonPrimitive("#ff8a3d"), "track_fuel_soot" to JsonPrimitive(true),
    )

    @Before
    fun setUp() {
        vm = newViewModel()
        rule.setContent { HeaterRoot(vm, forceCalm = true) }
        runBlocking {
            vm.saveConfigNow(defaults)
            vm.startDemoNow()
        }
        rule.waitUntil(30_000) { vm.snapshot.value.let { it.link == "connected" && it.state != null && it.fresh } }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Hold to start", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("tab_settings").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Appearance", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @After
    fun tearDown() {
        runBlocking { vm.saveConfigNow(defaults) }
        cleanUp(vm)
    }

    private fun scrollTo(tag: String) = rule.onNodeWithTag(tag).performScrollTo()

    private fun savedConfig() = (ApplicationProvider.getApplicationContext<Application>() as HeaterApp).stores.config.load()

    @Test
    fun changing_tank_volume_sends_and_confirms() {
        assertEquals(4, vm.snapshot.value.state?.settings?.get("tank_volume"))       // the demo heater starts with 20 L
        scrollTo("tank_preset_30 L")
        rule.onNodeWithTag("tank_preset_30 L").performClick()
        // sent as a setting frame, and shown as done only once the status from the heater says so
        rule.waitUntil(15_000) { vm.snapshot.value.state?.settings?.get("tank_volume") == 6 }
        assertTrue(vm.log.value.any { it.dir == "tx" && it.note.contains("tank_volume=6") })
        rule.waitUntil(10_000) { vm.snapshot.value.usage?.tankL == 30.0 }
    }

    @Test
    fun look_choices_are_saved() {
        for ((tag, key, value) in listOf(
            Triple("look_mode_Black", "look_mode", "black"), Triple("look_colour_ocean", "look_colour", "ocean"), Triple("look_surface_Flat", "look_surface", "flat"),
        )) {
            scrollTo(tag)
            rule.onNodeWithTag(tag).performClick()
            rule.waitUntil(10_000) { vm.config.value.string(key) == value }
        }
        val saved = savedConfig()
        assertEquals(listOf("black", "ocean", "flat"), listOf(saved.lookMode, saved.lookColour, saved.lookSurface))
        rule.onNodeWithText("Easy to read", substring = true).assertExists()
    }

    @Test
    fun surprise_me_saves_a_new_custom_colour_each_time() {
        var last = vm.config.value.string("look_custom")
        repeat(2) {
            scrollTo("look_surprise")
            rule.onNodeWithTag("look_surprise").performClick()
            rule.waitUntil(10_000) { vm.config.value.string("look_custom") != last }
            assertEquals("custom", vm.config.value.string("look_colour"))
            last = vm.config.value.string("look_custom")
        }
        assertEquals(last, savedConfig().lookCustom)
    }

    @Test
    fun custom_colour_persists_across_restart() {
        scrollTo("look_colour_custom")
        rule.onNodeWithTag("look_colour_custom").performClick()
        rule.waitUntil(10_000) { vm.config.value.string("look_colour") == "custom" }
        rule.waitForIdle()
        scrollTo("hex_field")
        rule.onNodeWithTag("hex_field").performTextReplacement("#12ab34")
        rule.waitUntil(10_000) { vm.config.value.string("look_custom") == "#12ab34" }
        assertEquals("#12ab34", savedConfig().lookCustom)
        // a new view model (as after the app was closed) reads the same colour
        cleanUp(vm)
        vm = newViewModel()
        rule.waitUntil(10_000) { vm.config.value.string("look_custom") == "#12ab34" }
    }

    @Test
    fun turning_tracking_off_shows_a_full_tank_and_hides_its_settings() {
        scrollTo("track_switch")
        rule.onNodeWithTag("refill_button").assertExists()
        rule.onNodeWithTag("track_switch").performClick()
        rule.waitUntil(10_000) { vm.snapshot.value.usage?.tracking == false }
        assertEquals(100.0, vm.snapshot.value.usage!!.fuelPct, 0.0)
        assertEquals(0.0, vm.snapshot.value.usage!!.sootPct, 0.0)
        rule.waitForIdle()
        rule.onNodeWithTag("refill_button").assertDoesNotExist()
        rule.onNodeWithTag("reset_soot").assertDoesNotExist()
        rule.onNodeWithTag("tab_heater").performClick()
        rule.onNodeWithText("Fuel tracking is off", substring = true).assertExists()
        rule.onNodeWithTag("refilled_button").assertDoesNotExist()
    }

    @Test
    fun pin_change_reconnects_with_notice() {
        scrollTo("pin_field")
        rule.onNodeWithTag("pin_field").performTextReplacement("4321")
        scrollTo("advanced_save")
        rule.onNodeWithTag("advanced_save").performClick()
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Reconnecting to the heater", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(4321, vm.config.value.int("pin"))
        assertEquals(4321, savedConfig().pin)
        // the demo heater only answers the factory PIN, so it cannot be reached with the new one...
        rule.waitUntil(30_000) { vm.snapshot.value.let { !(it.link == "connected" && it.fresh) } }
        // ...and putting the right one back reconnects it, again with the notice (once the first notice has gone from the screen)
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Reconnecting to the heater", substring = true).fetchSemanticsNodes().isEmpty() }
        scrollTo("pin_field")
        rule.onNodeWithTag("pin_field").performTextReplacement("1234")
        scrollTo("advanced_save")
        rule.onNodeWithTag("advanced_save").performClick()
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Reconnecting to the heater", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(60_000) { vm.snapshot.value.let { it.link == "connected" && it.fresh } }
        assertEquals(1234, vm.config.value.int("pin"))
    }
}
