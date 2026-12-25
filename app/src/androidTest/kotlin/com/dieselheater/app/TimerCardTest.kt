package com.dieselheater.app

import android.Manifest
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.screens.HeaterTimersCard
import com.dieselheater.app.ui.screens.ModeSection
import com.dieselheater.app.ui.theme.HeaterTheme
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.model.Timer
import com.dieselheater.core.model.TimerSpec
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The heater's own timers and the longest list of modes, on readings made up from the demo heater's. */
class TimerCardTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS,
    )

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private lateinit var vm: HeaterViewModel
    private var shown by mutableStateOf<Snapshot?>(null)

    @Before
    fun setUp() {
        vm = newViewModel()
        rule.setContent {
            HeaterTheme(com.dieselheater.app.ui.theme.lookOf("dark", "ember", "glass", "#ff8a3d", true), calm = true) {
                run {
                    val t = com.dieselheater.app.ui.theme.LocalHeaterTokens.current
                    Column(Modifier.fillMaxSize().background(t.bg).verticalScroll(rememberScrollState()).padding(14.dp)) {
                        shown?.let { ModeSection(vm, it); HeaterTimersCard(vm, it) }
                    }
                }
            }
        }
        runBlocking { vm.startDemoNow() }
        rule.waitUntil(30_000) { vm.snapshot.value.let { it.link == "connected" && it.state != null && it.fresh } }
    }

    @After
    fun tearDown() = cleanUp(vm)

    private fun show(spec: TimerSpec, timers: List<Timer>?) {
        val s = vm.snapshot.value
        shown = s.copy(
            state = s.state!!.copyDeep().also { it.timers = timers; it.mode = "start_stop" },
            caps = s.caps!!.copy(timers = spec, modes = listOf("level", "temperature", "start_stop", "ventilation", "cleaning")),
        )
        rule.waitForIdle()
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        Thread.sleep(500)
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/$name.png")
        java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
        pfd.close()
    }

    @Test
    fun a_week_is_checked_before_it_can_be_saved() {
        val week = List(7) { Timer(enabled = it == 0, days = 1 shl it, on = 390, off = if (it == 0) 465 else 390) }
        show(TimerSpec(7, perDay = true, once = true), week)
        rule.onNodeWithText("Auto start/stop").assertIsDisplayed()
        shot("timers-week")
        assertEquals(0, rule.onAllNodesWithTag("timer_save").fetchSemanticsNodes().size)       // nothing changed yet
        rule.onNodeWithTag("timer_1_on").performScrollTo().performClick()                      // same start and stop time
        rule.onNodeWithTag("timer_save").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Tuesday: the start and stop times must differ.").assertIsDisplayed()
        rule.onNodeWithTag("timer_1_on").performScrollTo().performClick()
        rule.onNodeWithTag("timer_save").performScrollTo().assertIsEnabled()
        rule.onNodeWithTag("timer_undo").performClick()
        rule.waitForIdle()
        assertNull(vm.timerDraft)
    }

    @Test
    fun a_timer_with_days_mode_and_run_time() {
        val spec = TimerSpec(3, chooseDays = true, runTime = true, runStep = 30, modes = listOf("level", "temperature"))
        show(spec, listOf(Timer(true, 31, 390, minutes = 60, mode = "level", value = 5)))
        shot("timers-days")
        rule.onNodeWithTag("timer_0_run_plus").performScrollTo().performClick()
        rule.onNodeWithTag("timer_0_day_5").performScrollTo().performClick()
        rule.onNodeWithTag("timer_0_value_plus").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf(Timer(true, 63, 390, minutes = 90, mode = "level", value = 6)), vm.timerDraft!!.items)
        rule.onNodeWithTag("timer_add").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(2, vm.timerDraft!!.items.size)
        assertEquals(false, vm.timerDraft!!.items[1].enabled)
        rule.onNodeWithTag("timer_1_remove").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, vm.timerDraft!!.items.size)
        shown = shown!!.copy(device = shown!!.device!!.copy(address = "another"))              // never sent to another heater
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithTag("timer_save").fetchSemanticsNodes().size)
    }
}
