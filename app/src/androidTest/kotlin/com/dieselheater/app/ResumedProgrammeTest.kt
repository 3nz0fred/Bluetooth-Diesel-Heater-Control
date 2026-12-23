package com.dieselheater.app

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.rule.GrantPermissionRule
import com.dieselheater.app.ui.HeaterRoot
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.core.config.AppConfig
import com.dieselheater.core.controller.SavedProgramme
import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.model.SystemMono
import com.dieselheater.core.programs.ProgramEngine
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * I1: Android killed the app mid-turbo and it was restarted out of range. The Heater tab must show the programme,
 * keep the emergency stop one tap away, and warn before "Stop trying" drops the owed ending.
 */
@OptIn(ExperimentalTestApi::class)
class ResumedProgrammeTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS,
    )

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private lateinit var vm: HeaterViewModel

    @Before
    fun setUp() {
        vm = newViewModel()
        rule.setContent { HeaterRoot(vm, forceCalm = true) }
        // what a dead process left behind: a turbo with 10 minutes to go, for a heater that is not here
        val app = ApplicationProvider.getApplicationContext<Application>() as HeaterApp
        val mono = SystemMono.now()
        val engine = ProgramEngine { AppConfig.load("{}") }
        engine.startTurbo(HeaterState(powerOn = true, phase = "running", mode = "level", setLevel = 8), mono, 10.0)
        app.stores.program.save(
            SavedProgramme(SavedProgramme.VERSION, "AA:BB:CC:DD:EE:99", "Test heater", System.currentTimeMillis() / 1000.0, mono, engine.saveState()),
        )
        assertTrue(runBlocking { vm.withController { it.resumeSaved() } })
        rule.waitUntil(15_000) { vm.snapshot.value.link == "reconnecting" }
    }

    @After
    fun tearDown() = cleanUp(vm)

    @Test
    fun resumed_programme_is_visible_with_an_emergency_stop() {
        assertNull(vm.snapshot.value.state)                              // nothing known about the heater yet
        rule.waitUntil(10_000) { rule.onAllNodesWithText("resumed turbo", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("owed_programme").assertExists()
        rule.onNodeWithContentDescription("Emergency stop").assertExists()
    }

    @Test
    fun emergency_stop_is_queued_from_the_connect_screen() {
        rule.onNodeWithContentDescription("Emergency stop").performClick()
        try {
            rule.waitUntil(10_000) { vm.snapshot.value.program?.emergency == "sending" }
        } catch (e: Throwable) {
            val s = vm.snapshot.value
            throw AssertionError("link=${s.link} program=${s.program} error=${s.error}; log: " + vm.log.value.takeLast(12).joinToString(" | ") { it.note }, e)
        }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Emergency stop armed", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun stop_trying_warns_before_dropping_the_owed_ending() {
        rule.onNodeWithText("Stop trying").performClick()
        rule.onNodeWithText("Turbo's end hasn't reached the heater yet", substring = true).assertExists()
        assertEquals("reconnecting", vm.snapshot.value.link)             // nothing was dropped
        rule.onNodeWithText("Stay connected").performClick()
        rule.waitForIdle()
        assertEquals("reconnecting", vm.snapshot.value.link)
        assertEquals("turbo", vm.snapshot.value.program?.program)
        assertTrue(rule.onAllNodesWithContentDescription("Emergency stop").fetchSemanticsNodes().isNotEmpty())
    }
}
