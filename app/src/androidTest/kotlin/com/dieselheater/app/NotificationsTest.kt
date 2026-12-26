package com.dieselheater.app

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.rule.GrantPermissionRule
import com.dieselheater.app.service.HeaterService
import com.dieselheater.app.ui.HeaterRoot
import com.dieselheater.app.ui.HeaterViewModel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The Notifications section of Settings and the one-time "why did it go back" hint, through the real service. */
@OptIn(ExperimentalTestApi::class)
class NotificationsTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS,
    )

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private lateinit var vm: HeaterViewModel

    private val defaults = mapOf(
        "look_colour" to JsonPrimitive("ember"), "notify_alerts" to JsonPrimitive(true), "notify_status" to JsonPrimitive(true),
        "notify_fuel" to JsonPrimitive(true), "low_fuel_pct" to JsonPrimitive(15), "hints_dismissed" to JsonPrimitive(""),
    )

    @Before
    fun setUp() {
        HeaterService.clearEndingHint()
        vm = newViewModel()
        rule.setContent { HeaterRoot(vm, forceCalm = true) }
        runBlocking {
            vm.saveConfigNow(defaults)
            vm.startDemoNow()
        }
        rule.waitUntil(30_000) { vm.snapshot.value.let { it.link == "connected" && it.state != null && it.fresh } }
        rule.onNodeWithTag("tab_settings").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Appearance", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @After
    fun tearDown() {
        HeaterService.clearEndingHint()
        runBlocking { vm.saveConfigNow(defaults) }
        cleanUp(vm)
    }

    private fun savedConfig() = (ApplicationProvider.getApplicationContext<Application>() as HeaterApp).stores.config.load()

    @Test
    fun notifications_section_switches_save_and_safety_alerts_are_always_on() {
        rule.onNodeWithTag("notify_master").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("notify_always").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("low_fuel_20 %").performScrollTo().assertIsEnabled().performClick()
        rule.waitUntil(10_000) { savedConfig().toMap().getValue("low_fuel_pct").toString().startsWith("20") }
        rule.onNodeWithTag("low_fuel_Off").performScrollTo().performClick()
        rule.waitUntil(10_000) { !savedConfig().toMap().getValue("notify_fuel").toString().contains("true") }
        rule.onNodeWithTag("notify_master").performScrollTo().performClick()
        rule.waitUntil(10_000) { savedConfig().toMap().getValue("notify_alerts") == JsonPrimitive(false) }
        rule.onNodeWithTag("low_fuel_20 %").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("notify_faults").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("notify_always").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("notify_status").performScrollTo().performClick()
        rule.waitUntil(10_000) { savedConfig().toMap().getValue("notify_status") == JsonPrimitive(false) }
        rule.onNodeWithText("minimal and silent", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("notify_open_system").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun hint_dialog_explains_and_dont_show_again_sticks() {
        HeaterService.raiseEndingHint()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("hint_title").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Why did the heater go back to its previous setting?").assertIsDisplayed()
        rule.onNodeWithTag("hint_ok").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("hint_title").fetchSemanticsNodes().isEmpty() }
        assertTrue(savedConfig().hintsDismissed.isEmpty())

        HeaterService.raiseEndingHint()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("hint_title").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("hint_never").performClick()
        rule.waitUntil(10_000) { savedConfig().hintsDismissed == "programme_ending" }
        HeaterService.raiseEndingHint()
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithTag("hint_title").fetchSemanticsNodes().size)

        HeaterService.clearEndingHint()
        runBlocking { vm.saveConfigNow(mapOf("hints_dismissed" to JsonPrimitive(""))) }
        rule.waitUntil(10_000) { savedConfig().hintsDismissed.isEmpty() }
        HeaterService.raiseEndingHint()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("hint_title").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("hint_open_settings").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("hint_title").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText("Stay connected in the background").performScrollTo().assertIsDisplayed()
    }
}
