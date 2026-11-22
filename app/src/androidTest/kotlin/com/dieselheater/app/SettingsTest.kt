package com.dieselheater.app

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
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
        "theme" to JsonPrimitive("dark"), "pin" to JsonPrimitive(1234),
        "neon_glow" to JsonPrimitive("#ff2bd6"), "neon_accent" to JsonPrimitive("#00f0ff"),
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
        scrollTo("setting_tank_volume")
        rule.onNodeWithTag("setting_tank_volume").performClick()
        rule.onNodeWithText("30 L").performClick()
        // sent as a setting frame, and shown as done only once the status from the heater says so
        rule.waitUntil(15_000) { vm.snapshot.value.state?.settings?.get("tank_volume") == 6 }
        assertTrue(vm.log.value.any { it.dir == "tx" && it.note.contains("tank_volume=6") })
        rule.waitUntil(10_000) { vm.pendingFor("set:tank_volume") == null }
        scrollTo("setting_tank_volume")
        rule.onNodeWithTag("setting_tank_volume").assertTextContains("30 L", substring = true)
    }

    @Test
    fun neon_preset_applies_both_colours() {
        scrollTo("theme_neon")
        rule.onNodeWithTag("theme_neon").performClick()
        rule.waitUntil(10_000) { vm.config.value.string("theme") == "neon" }
        scrollTo("preset_Blade")
        rule.onNodeWithTag("preset_Blade").performClick()
        rule.waitUntil(10_000) { vm.config.value.string("neon_glow") == "#ff7a00" && vm.config.value.string("neon_accent") == "#00ffd0" }
        assertEquals("#ff7a00", savedConfig().neonGlow)
        assertEquals("#00ffd0", savedConfig().neonAccent)
    }

    @Test
    fun custom_colour_persists_across_restart() {
        scrollTo("theme_neon")
        rule.onNodeWithTag("theme_neon").performClick()
        rule.waitUntil(10_000) { vm.config.value.string("theme") == "neon" }
        rule.waitForIdle()
        scrollTo("colour_glow")
        rule.onNodeWithTag("colour_glow").performClick()
        scrollTo("hex_field")
        rule.onNodeWithTag("hex_field").performTextReplacement("#12ab34")
        rule.waitUntil(10_000) { vm.config.value.string("neon_glow") == "#12ab34" }
        assertEquals("#12ab34", savedConfig().neonGlow)
        // a new view model (as after the app was closed) reads the same colour
        cleanUp(vm)
        vm = newViewModel()
        rule.waitUntil(10_000) { vm.config.value.string("neon_glow") == "#12ab34" }
        assertEquals("#12ab34", vm.config.value.string("neon_glow"))
        assertEquals("#00f0ff", vm.config.value.string("neon_accent"))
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

    @Test
    fun picking_colourful_in_settings_applies_the_colourful_theme() {
        rule.onNodeWithTag("backdrop_colourful").assertDoesNotExist()
        scrollTo("theme_colourful")
        rule.onNodeWithTag("theme_colourful").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("backdrop_colourful").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("backdrop_colourful").assertIsDisplayed()
        assertEquals("colourful", vm.config.value.string("theme"))
        scrollTo("theme_dark")
        rule.onNodeWithTag("theme_dark").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("backdrop_colourful").fetchSemanticsNodes().isEmpty() }
    }
}
