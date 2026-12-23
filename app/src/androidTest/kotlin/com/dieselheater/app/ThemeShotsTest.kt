package com.dieselheater.app

import android.Manifest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import java.io.FileInputStream

/**
 * Screenshots of the dashboard in every theme, into /data/local/tmp as `<device>-<theme>.png` where device is `fold`
 * on a wide display (smallest width >= 600 dp) and `phone` otherwise. Not an assertion test.
 */
@OptIn(ExperimentalTestApi::class)
class ThemeShotsTest {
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
    fun tearDown() {
        runBlocking {
            vm.saveConfigNow(mapOf("look_mode" to JsonPrimitive("dark"), "look_colour" to JsonPrimitive("ember")))
        }
        cleanUp(vm)
    }

    @Test
    fun every_theme() {
        val device = if (InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration.smallestScreenWidthDp >= 600) "fold" else "phone"
        for (theme in listOf("light-ember", "dark-ember", "dark-colourful", "black-ocean")) {
            runBlocking {
                vm.saveConfigNow(
                    mapOf("look_mode" to JsonPrimitive(theme.substringBefore('-')), "look_colour" to JsonPrimitive(theme.substringAfter('-'))),
                )
            }
            rule.waitForIdle()
            // The frame after a theme switch reaches the display some time after the composition goes idle
            // so capture until two shots in a row match.
            val shot = "/data/local/tmp/$device-$theme.png"
            var last = ""
            for (i in 0 until 15) {
                Thread.sleep(700)
                sh("screencap -p $shot")
                val now = sh("md5sum $shot")
                if (now == last) break
                last = now
            }
        }
    }

    private fun sh(cmd: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd)
        return FileInputStream(pfd.fileDescriptor).use { String(it.readBytes()) }.also { pfd.close() }
    }
}
