package com.dieselheater.app

import android.Manifest
import android.net.Uri
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.dieselheater.app.ui.HeaterRoot
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.screens.writeLogExport
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class LogTest {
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
        runBlocking { vm.startDemoNow() }
        rule.waitUntil(30_000) { vm.snapshot.value.let { it.link == "connected" && it.state != null && it.fresh } }
        rule.waitUntil(30_000) { vm.log.value.any { it.dir == "tx" } && vm.log.value.any { it.dir == "rx" } }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Hold to start", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("tab_log").performClick()
    }

    @After
    fun tearDown() = cleanUp(vm)

    @Test
    fun log_screen_lists_frames_and_has_the_actions() {
        rule.waitUntil(10_000) { rule.onAllNodesWithText("TX").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("log_export").assertExists()
        rule.onNodeWithTag("log_share").assertExists()
        rule.onNodeWithTag("log_clear").performClick()
        rule.waitUntil(10_000) { vm.log.value.size < 5 }
    }

    @Test
    fun support_report_is_shown_before_it_is_shared() {
        rule.onNodeWithTag("support_report").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("READINGS NOW", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("support_text").assertExists()
        rule.onNodeWithTag("support_share").assertExists()
        rule.waitForIdle()
        Thread.sleep(500)
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/support-report.png").use { pfd ->
            java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
        }
        rule.onAllNodesWithText("Close")[0].performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("READINGS NOW", substring = true).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun export_writes_frames_in_windows_format() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(ctx.cacheDir, "export-test.txt").also { it.delete() }
        runBlocking { writeLogExport(vm, ctx.contentResolver, Uri.fromFile(file)) }
        val text = file.readText()
        val lines = text.split("\n")
        assertEquals(
            "Bluetooth Diesel Heater Control ${BuildConfig.VERSION_NAME} (revision ${BuildConfig.VERSION_CODE}) diagnostics log", lines[0],
        )
        assertTrue(lines[1].startsWith("Device: "))
        assertTrue(lines[2].startsWith("Protocol: "))
        assertTrue(lines[3].startsWith("State: "))
        assertEquals("", lines[4])
        val frame = Regex("""^\d\d:\d\d:\d\d\.\d{3}  (TX|RX|INFO|ERROR)\s*  .*$""")
        val entries = lines.drop(5).filter { it.isNotEmpty() }
        assertTrue(entries.isNotEmpty())
        assertTrue(entries.all { frame.matches(it) })
        assertTrue(entries.any { Regex("""^\S+  TX {5}([0-9a-f]{2} ?)+""").containsMatchIn(it) })
        assertTrue(entries.any { Regex("""^\S+  RX {5}([0-9a-f]{2} ?)+""").containsMatchIn(it) })
        assertTrue(text.endsWith("\n"))
        file.delete()
    }
}
