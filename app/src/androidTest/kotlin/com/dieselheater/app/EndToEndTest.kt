package com.dieselheater.app

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.center
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.dieselheater.app.service.Notifications
import com.dieselheater.app.ui.HeaterRoot
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.string
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.FileInputStream
import java.util.regex.Pattern

/**
 * One whole run of the demo heater through the real screens and the real foreground service: start, heat, turbo,
 * stop, shutdown, standby, start again, Neon (Acid), the ongoing notification (Stop and Emergency stop, never a
 * Start), emergency stop, then disconnect (the service leaves the foreground, the notification goes) and connect
 * again (both come back).
 *
 * Swiping the app from Recents kills this very process (the test runs inside it), so that last step is checked from
 * the host in the release smoke run instead (see the task 17 report).
 */
@OptIn(ExperimentalTestApi::class)
class EndToEndTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS,
    )

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private lateinit var vm: HeaterViewModel
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Before
    fun setUp() {
        vm = newViewModel()
        rule.setContent { HeaterRoot(vm, forceCalm = true) }
        runBlocking { vm.startDemoNow() }
        rule.waitUntil(30_000) { vm.snapshot.value.let { it.link == "connected" && it.state != null && it.fresh } }
        rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Emergency stop").fetchSemanticsNodes().isNotEmpty() }
    }

    @After
    fun tearDown() {
        runBlocking { vm.saveConfigNow(mapOf("look_colour" to JsonPrimitive("ember"))) }
        cleanUp(vm)
    }

    private fun phase() = vm.snapshot.value.state?.phase

    private fun hold(tag: String, ms: Long = 700) {
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag(tag).performTouchInput { down(center) }
            rule.mainClock.advanceTimeBy(ms)
            rule.onNodeWithTag(tag).performTouchInput { up() }
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    private fun shell(cmd: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(cmd)
        return FileInputStream(pfd.fileDescriptor).use { String(it.readBytes()) }.also { pfd.close() }
    }

    private fun ongoing() =
        app.getSystemService(NotificationManager::class.java).activeNotifications.firstOrNull { it.id == Notifications.ONGOING_ID }

    private fun ongoingPresent() = ongoing() != null

    /** Titles of the buttons of the ongoing notification (empty when it has none or is absent). */
    private fun ongoingActions(): List<String> = ongoing()?.notification?.actions?.map { it.title.toString() } ?: emptyList()

    /** True when `dumpsys` shows the HeaterService record as a foreground service (bound-only or absent is false). */
    private fun serviceIsForeground(): Boolean {
        val out = shell("dumpsys activity services com.dieselheater.app")
        return out.split("* ServiceRecord").any { it.contains("HeaterService") && it.contains("isForeground=true") }
    }

    private fun waitFor(what: String, timeoutMs: Long = 15_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return
            Thread.sleep(250)
        }
        throw AssertionError("timed out waiting for $what")
    }

    @Test
    fun old_stop_buttons_cannot_control_new_demo_session() {
        fun startAndReadButtons(): Map<String, android.app.PendingIntent> {
            assertTrue(vm.snapshot.value.demo)
            assertTrue(runBlocking { vm.withController { it.power(true) } }.ok)
            waitFor("demo heating with Stop actions", 60_000) {
                phase() == "running" && ongoingActions().containsAll(listOf("Stop", "Emergency stop"))
            }
            return checkNotNull(ongoing()).notification.actions.associate {
                it.title.toString() to it.actionIntent
            }
        }
        val first = startAndReadButtons()
        assertFalse("a notification must never offer ignition", "Start" in first)
        first.getValue("Stop").send()
        waitFor("current Stop to finish", 120_000) { phase() == "standby" }
        runBlocking { vm.disconnectNow() }
        waitFor("old notification to go") { !ongoingPresent() }
        runBlocking { vm.startDemoNow() }
        rule.waitUntil(30_000) { vm.snapshot.value.let { it.link == "connected" && it.fresh } }
        val second = startAndReadButtons()
        for (label in listOf("Stop", "Emergency stop")) {
            assertFalse(first.getValue(label) == second.getValue(label))
            first.getValue(label).send()
            waitFor("refusal for old $label") {
                app.getSystemService(NotificationManager::class.java).activeNotifications.any {
                    it.notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString() ==
                        "$label didn't go through"
                }
            }
            assertEquals("running", phase())
            assertTrue(vm.snapshot.value.program?.emergency == null)
        }
        second.getValue("Emergency stop").send()
        waitFor("current Emergency stop", 30_000) { vm.snapshot.value.program?.emergency == "confirmed" }
    }

    @Test
    fun stale_notification_cannot_disconnect_new_session() {
        val shortcuts = app.getSystemService(android.content.pm.ShortcutManager::class.java)
        assertTrue(shortcuts.manifestShortcuts.isEmpty() && shortcuts.dynamicShortcuts.isEmpty())
        fun disconnectButton() = ongoing()?.notification?.actions
            ?.firstOrNull { it.title.toString() == "Disconnect" }?.actionIntent
        waitFor("initial Disconnect action") { disconnectButton() != null }
        val old = checkNotNull(disconnectButton())
        runBlocking { vm.disconnectNow() }
        waitFor("old notification to go") { !ongoingPresent() }
        runBlocking { vm.startDemoNow() }
        waitFor("new Disconnect action", 30_000) {
            vm.snapshot.value.link == "connected" && vm.snapshot.value.fresh && disconnectButton() != null
        }
        val current = checkNotNull(disconnectButton())
        assertFalse("each session has its own pending intent", old == current)
        old.send()
        waitFor("stale notification refusal") {
            app.getSystemService(NotificationManager::class.java).activeNotifications.any {
                it.notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString() ==
                    "Disconnect didn't go through"
            }
        }
        assertEquals("connected", vm.snapshot.value.link)
        current.send()
        waitFor("current notification disconnect") { vm.snapshot.value.link == "idle" && !ongoingPresent() }
    }

    @Test
    fun launcher_icon_is_adaptive_with_a_themed_layer() {
        val info = app.packageManager.getApplicationInfo(app.packageName, 0)
        assertTrue("the app declares a launcher icon", info.icon != 0)
        val icon = app.packageManager.getApplicationIcon(app.packageName)
        assertTrue("the launcher icon is adaptive: $icon", icon is android.graphics.drawable.AdaptiveIconDrawable)
        assertTrue("it has a monochrome layer for themed icons", (icon as android.graphics.drawable.AdaptiveIconDrawable).monochrome != null)
    }

    @Test
    fun demo_full_run() {
        // 1. start (hold) and heat
        rule.onNodeWithText("Hold to start", ignoreCase = true).assertExists()
        hold("power_button")
        rule.waitUntil(60_000) { phase() == "running" }

        // 2. turbo 15 minutes
        rule.onNodeWithTag("turbo_button").performClick()
        rule.onNodeWithText("15 minutes").performClick()
        rule.waitUntil(30_000) { vm.snapshot.value.program?.program == "turbo" && vm.snapshot.value.state?.setLevel == 10 }

        // 3. stop (a tap): level restored, shutdown sequence, standby
        rule.onNodeWithTag("power_button").performClick()
        rule.waitUntil(30_000) { phase() == "cooldown" || phase() == "standby" }
        rule.waitUntil(120_000) { phase() == "standby" }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Hold to start", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }

        // 4. start again, switch to the Ocean colours through Settings
        hold("power_button")
        rule.waitUntil(60_000) { phase() in listOf("self_test", "ignition", "running") }
        rule.onNodeWithTag("tab_settings").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Appearance", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("look_colour_ocean").performScrollTo().performClick()
        rule.waitUntil(10_000) { vm.config.value.string("look_colour") == "ocean" }
        rule.onNodeWithTag("tab_heater").performClick()

        // 5. the ongoing notification: Stop and Emergency stop, never a Start (the heater is on)
        waitFor("Stop and Emergency stop on the ongoing notification") { ongoingActions() == listOf("Stop", "Emergency stop") }
        assertTrue("no Start button: ${ongoingActions()}", ongoingActions().none { it.contains("start", ignoreCase = true) })
        assertTrue("the service is foreground while heating", serviceIsForeground())
        val device = UiDevice.getInstance(instrumentation)
        // alerts left by earlier tests would crowd the shade (the ongoing card ends up collapsed or off screen)
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.activeNotifications.filter { it.id != Notifications.ONGOING_ID }.forEach { nm.cancel(it.id) }
        device.openNotification()
        try {
            val emergency = By.text(Pattern.compile("(?i)emergency stop"))
            var shown = device.wait(Until.hasObject(emergency), 6_000)
            for (attempt in 1..3) {
                if (shown) break
                // the system's own notices can leave ours collapsed, and a drag does not always take: open it and look again
                val card = device.findObject(By.pkg("com.android.systemui").text(Pattern.compile("(?i).*(heating|standby|igniting|self-test|sunster|demo).*")))
                card?.let { val b = it.visibleBounds; device.swipe(b.centerX(), b.centerY(), b.centerX(), b.centerY() + 300, 15) }
                shown = device.wait(Until.hasObject(emergency), 6_000)
            }
            assertTrue("shade shows Emergency stop", shown)
            assertTrue("shade shows Stop", device.hasObject(By.text(Pattern.compile("(?i)stop"))))
            assertFalse("shade shows no Start", device.hasObject(By.text(Pattern.compile("(?i)start"))))
        } finally {
            device.pressBack()
        }

        // 6. emergency stop (one tap, no confirm)
        rule.onNodeWithContentDescription("Emergency stop").performClick()
        rule.waitUntil(30_000) { vm.snapshot.value.program?.emergency == "confirmed" }
        rule.waitUntil(120_000) { phase() == "standby" }

        // 7. disconnect: the service leaves the foreground and the notification goes
        runBlocking { vm.disconnectNow() }
        waitFor("the ongoing notification to go") { !ongoingPresent() }
        waitFor("the service to stop being foreground") { !serviceIsForeground() }

        // 8. connect the demo again: the foreground service and its notification are back
        runBlocking { vm.startDemoNow() }
        rule.waitUntil(30_000) { vm.snapshot.value.let { it.link == "connected" && it.state != null } }
        waitFor("the foreground service") { serviceIsForeground() }
        waitFor("the ongoing notification") { ongoingPresent() }
        assertEquals(listOf("Disconnect"), ongoingActions())
    }
}
