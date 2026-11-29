package com.dieselheater.app

import android.Manifest
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.dieselheater.app.ui.HeaterRoot
import com.dieselheater.app.ui.HeaterViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Screenshot of the demo dashboard for checking the corner and cut-out padding on a device:
 * `-e shot corners-p9xl-portrait` writes /data/local/tmp/<shot>.png. Not an assertion test.
 */
class CornerShotsTest {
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
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Hold to start", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @After
    fun tearDown() = cleanUp(vm)

    @Test
    fun dashboard() {
        val name = InstrumentationRegistry.getArguments().getString("shot", "corners")
        rule.waitForIdle()
        Thread.sleep(1_000)
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/$name.png")
        java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
        pfd.close()
    }
}
