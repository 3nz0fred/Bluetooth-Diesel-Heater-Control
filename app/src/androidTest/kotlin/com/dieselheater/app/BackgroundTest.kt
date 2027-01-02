package com.dieselheater.app

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.UiDevice
import com.dieselheater.app.service.LEAVE_DISCONNECT
import com.dieselheater.app.service.Notifications
import com.dieselheater.app.ui.HeaterRoot
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.string
import com.dieselheater.core.config.AppConfig
import com.dieselheater.core.controller.SavedProgramme
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.model.SystemMono
import com.dieselheater.core.programs.ProgramEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.FileInputStream
import java.util.Collections

/**
 * "Stay connected in the background" off: leaving the app (home / screen off, so the process goes to the background)
 * ends the connection and the foreground service, over the demo heater and the real service.
 */
@OptIn(ExperimentalTestApi::class)
class BackgroundTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS,
    )

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private lateinit var vm: HeaterViewModel
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val recorded: MutableList<Snapshot> = Collections.synchronizedList(ArrayList())
    private val recorder = CoroutineScope(Dispatchers.Default)

    private val defaults = mapOf(
        "look_colour" to JsonPrimitive("ember"),
        "background_connection" to JsonPrimitive(true),
        "background_leave_mode" to JsonPrimitive("finish"),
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
        recorder.launch { vm.snapshot.collect { recorded += it } }
    }

    @After
    fun tearDown() {
        recorder.cancel()
        runBlocking { vm.saveConfigNow(defaults) }        // before the process is next sent to the background
        cleanUp(vm)
    }

    private fun setLeave(stay: Boolean, mode: String = "finish") {
        runBlocking {
            vm.saveConfigNow(mapOf("background_connection" to JsonPrimitive(stay), "background_leave_mode" to JsonPrimitive(mode)))
        }
    }

    /** Polls without the Compose rule (the activity is stopped once the app has left the screen). */
    private fun awaitTrue(what: String, timeoutMs: Long = 30_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw AssertionError(
                "timed out waiting for: $what; link=${vm.snapshot.value.link}; process=${ProcessLifecycleOwner.get().lifecycle.currentState}; " +
                    "in front=${device.currentPackageName}; log=" + runBlocking { vm.withController { c -> c.log.value.takeLast(12).map { it.note } } },
            )
            Thread.sleep(20)
        }
    }

    private fun shell(cmd: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(cmd)
        return FileInputStream(pfd.fileDescriptor).use { String(it.readBytes()) }.also { pfd.close() }
    }

    private fun ongoingPresent() =
        app.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == Notifications.ONGOING_ID }

    private fun serviceIsForeground(): Boolean =
        shell("dumpsys activity services com.dieselheater.app").split("* ServiceRecord")
            .any { it.contains("HeaterService") && it.contains("isForeground=true") }

    private fun leave() {
        device.pressHome()
    }

    private fun startTurbo() {
        vm.startHeater()
        awaitTrue("running", 60_000) { vm.snapshot.value.state?.phase == "running" }
        vm.turbo(10.0)
        awaitTrue("turbo", 30_000) { vm.snapshot.value.program?.program == "turbo" && vm.snapshot.value.state?.setLevel == 10 }
    }

    /** What a dead process leaves: a turbo with no end time (a timed one is left running on purpose) for a heater that is not here, picked up again (link reconnecting). */
    private fun resumeOwedTurboOutOfRange() {
        runBlocking { vm.disconnectNow() }
        val mono = SystemMono.now()
        val engine = ProgramEngine { AppConfig.load("{}") }
        engine.startTurbo(HeaterState(powerOn = true, phase = "running", mode = "level", setLevel = 8), mono, null)
        (app as HeaterApp).stores.program.save(
            SavedProgramme(SavedProgramme.VERSION, "AA:BB:CC:DD:EE:99", "Test heater", System.currentTimeMillis() / 1000.0, mono, engine.saveState()),
        )
        assertTrue(runBlocking { vm.withController { it.resumeSaved() } })
        awaitTrue("reconnecting") { vm.snapshot.value.link == "reconnecting" }
        assertEquals("turbo", vm.snapshot.value.program?.program)
    }

    @Test
    fun switch_on_stays_connected_when_the_app_leaves() {
        assertTrue(serviceIsForeground())
        leave()
        Thread.sleep(3_000)                                  // longer than the 0.7 s the process waits before it counts as stopped
        assertEquals("connected", vm.snapshot.value.link)
        assertTrue(ongoingPresent())
        assertTrue(serviceIsForeground())
    }

    @Test
    fun switch_off_idle_demo_disconnects_and_the_service_stops_when_the_app_leaves() {
        setLeave(stay = false)
        assertTrue(serviceIsForeground())
        assertTrue(ongoingPresent())
        leave()
        awaitTrue("idle") { vm.snapshot.value.link == "idle" }
        awaitTrue("service out of the foreground") { !serviceIsForeground() }
        awaitTrue("notification gone") { !ongoingPresent() }
        assertFalse(vm.snapshot.value.exitPending)
    }

    @Test
    fun finish_it_first_keeps_the_service_while_an_ending_is_owed_until_abandoned() {
        setLeave(stay = false, mode = "finish")
        resumeOwedTurboOutOfRange()                           // the ending cannot be sent: nobody to send it to
        leave()
        awaitTrue("leaving, waiting for the heater") { vm.snapshot.value.exitPending }
        Thread.sleep(3_000)
        assertTrue("the service and notification stay while the ending is owed", vm.snapshot.value.exitPending && serviceIsForeground() && ongoingPresent())
        val button = app.getSystemService(android.app.NotificationManager::class.java).activeNotifications
            .firstNotNullOf { shown -> shown.notification.actions?.firstOrNull { it.title.toString().startsWith("Abandon") } }
        button.actionIntent.send()                            // the notification's own button, as a tap sends it
        awaitTrue("idle") { vm.snapshot.value.link == "idle" }
        awaitTrue("service out of the foreground") { !serviceIsForeground() }
        awaitTrue("notification gone") { !ongoingPresent() }
        assertFalse(vm.snapshot.value.exitPending)
    }

    @Test
    fun finish_it_first_with_the_heater_in_reach_ends_the_turbo_then_leaves() {
        setLeave(stay = false, mode = "finish")
        startTurbo()
        leave()
        awaitTrue("idle", 60_000) { vm.snapshot.value.link == "idle" }
        // The level was put back and the heater answered before it disconnected. Read from the log: `recorded` can miss
        // the last status when the disconnect follows within milliseconds. The log is published just after the state.
        awaitTrue("the disconnect is logged") { vm.log.value.any { it.note.startsWith("Disconnected") } }
        val log = vm.log.value
        val ended = log.indexOfLast { it.dir == "tx" && it.note == "finishing programme" }
        val answered = log.indexOfLast { it.dir == "rx" && it.note == "status" }
        val left = log.indexOfLast { it.note.startsWith("Disconnected") }
        assertTrue("turbo ended before disconnecting: $ended, $answered, $left", ended in 0 until answered && answered < left)
        assertNull("nothing left owed to the heater", (app as HeaterApp).stores.program.load())
        awaitTrue("service out of the foreground") { !serviceIsForeground() }
    }

    @Test
    fun disconnect_at_once_leaves_without_waiting_for_an_owed_ending() {
        setLeave(stay = false, mode = LEAVE_DISCONNECT)
        resumeOwedTurboOutOfRange()                           // the ending cannot be sent: nobody to send it to
        leave()
        awaitTrue("idle", 15_000) { vm.snapshot.value.link == "idle" }
        assertFalse("never waited for the heater", recorded.any { it.exitPending })
        awaitTrue("service out of the foreground") { !serviceIsForeground() }
        awaitTrue("notification gone") { !ongoingPresent() }
        assertEquals("the owed turbo stays saved", "turbo", (app as HeaterApp).stores.program.load()?.engine?.active?.kind)
        // back in the app: the saved programme is picked up again, so its ending goes out when the heater answers
        vm.returnedToApp()
        awaitTrue("resumed") { vm.snapshot.value.link == "reconnecting" && vm.snapshot.value.program?.program == "turbo" }
    }

    /**
     * An emergency stop is "sending" until the heater has stayed off for the watch window (8 s). Leaving at about 1 s
     * must not end the connection before that: the link goes idle only after the window, never at once.
     */
    private fun emergencyIsNeverAbandoned(mode: String) {
        setLeave(stay = false, mode = mode)
        vm.emergencyStop()
        awaitTrue("emergency sending") { vm.snapshot.value.program?.emergency == "sending" }
        val sentAt = System.currentTimeMillis()
        leave()
        Thread.sleep(3_000)                                   // the process has been stopped for over 2 s: still holding on
        assertTrue("abandoned the emergency stop ($mode)", vm.snapshot.value.link != "idle" && vm.snapshot.value.program?.emergency == "sending")
        assertTrue(serviceIsForeground() && ongoingPresent())
        awaitTrue("idle ($mode)", 60_000) { vm.snapshot.value.link == "idle" }
        assertTrue("left before the emergency stop had settled ($mode)", System.currentTimeMillis() - sentAt >= 7_000)
        awaitTrue("service out of the foreground") { !serviceIsForeground() }
    }

    @Test
    fun emergency_stop_still_being_sent_is_not_abandoned_by_disconnect_at_once() = emergencyIsNeverAbandoned(LEAVE_DISCONNECT)

    @Test
    fun emergency_stop_still_being_sent_is_not_abandoned_by_finish_it_first() = emergencyIsNeverAbandoned("finish")

    @Test
    fun settings_show_the_leave_option_only_when_the_switch_is_off_and_warn_about_disconnecting_at_once() {
        rule.onNodeWithTag("tab_settings").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Appearance", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("app_background").performScrollTo()
        assertTrue(rule.onAllNodesWithText("Disconnect at once").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("app_background").performClick()                  // switch off
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Disconnect at once").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("finish", vm.config.value.string("background_leave_mode"))
        assertTrue(rule.onAllNodesWithText("keeps running at its current level", substring = true).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("leave_Disconnect at once").performScrollTo().performClick()
        rule.waitUntil(10_000) { vm.config.value.string("background_leave_mode") == "disconnect" }
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText(
                "The heater keeps running at its current level — for example full power during turbo — until you open the app again; then the app finishes the programme.",
            ).fetchSemanticsNodes().isNotEmpty()
        }
        val saved = (app as HeaterApp).stores.config.load()
        assertFalse(saved.backgroundConnection)
        assertEquals("disconnect", saved.backgroundLeaveMode)
        rule.onNodeWithTag("app_background").performScrollTo().performClick()   // back on: the option goes away
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Disconnect at once").fetchSemanticsNodes().isEmpty() }
    }
}
