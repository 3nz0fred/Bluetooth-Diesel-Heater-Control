package com.dieselheater.app

import android.Manifest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Takes the screenshots of the History, Settings and Log tabs (Neon, the demo heater running) into /data/local/tmp
 * (`adb pull /data/local/tmp/history-neon.png`). Not an assertion test: it only has to get as far as the screen.
 */
@OptIn(ExperimentalTestApi::class)
class ScreenshotsTest {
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
        runBlocking {
            vm.saveConfigNow(mapOf("theme" to JsonPrimitive("neon"), "neon_glow" to JsonPrimitive("#ff2bd6"), "neon_accent" to JsonPrimitive("#00f0ff")))
            vm.startDemoNow()
        }
        rule.waitUntil(30_000) { vm.snapshot.value.let { it.link == "connected" && it.state != null && it.fresh } }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Hold to start", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @After
    fun tearDown() {
        runBlocking { vm.saveConfigNow(mapOf("theme" to JsonPrimitive("dark"))) }
        cleanUp(vm)
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        // the shell writes it where it survives the test app being uninstalled: adb pull /data/local/tmp/<name>.png
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/$name.png")
        java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
        pfd.close()
    }

    @Test
    fun history_neon() {
        runBlocking { vm.withController { it.power(true) } }          // a heating curve rather than a flat line
        rule.waitUntil(120_000) { vm.history.value.let { h -> h.size > 90 && h.last().t - h.first().t > 90 } }
        rule.onNodeWithTag("tab_history").performClick()
        Thread.sleep(1_500)
        shot("history-neon")
    }

    @Test
    fun settings_theme() {
        rule.onNodeWithTag("tab_settings").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Appearance", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("colour_accent").performScrollTo()
        Thread.sleep(500)
        shot("settings-theme")
    }

    /** The dashboard during a cool-down: Turbo, Burn off and Hold to start are refused and must look it (docs/screenshots/dashboard-dark.png). */
    @Test
    fun dashboard_dark_cooldown() {
        runBlocking { vm.saveConfigNow(mapOf("theme" to JsonPrimitive("dark"))) }
        runBlocking { vm.withController { it.power(true) } }
        rule.waitUntil(120_000) { vm.snapshot.value.state?.phase == "running" }
        runBlocking { vm.withController { it.emergencyStop() } }       // straight to the cool-down, no burn-off wait
        rule.waitUntil(60_000) { vm.snapshot.value.state?.phase == "cooldown" }
        Thread.sleep(1_500)
        shot("dashboard-dark")
    }

    @Test
    fun log() {
        Thread.sleep(4_000)
        rule.onNodeWithTag("tab_log").performClick()
        Thread.sleep(1_500)
        shot("log")
    }
}
