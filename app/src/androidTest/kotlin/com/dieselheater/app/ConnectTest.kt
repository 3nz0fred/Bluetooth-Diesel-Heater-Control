package com.dieselheater.app

import android.Manifest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.rule.GrantPermissionRule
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

@OptIn(ExperimentalTestApi::class)
class ConnectTest {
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
    }

    @After
    fun tearDown() {
        runBlocking { vm.saveConfigNow(mapOf("auto_connect" to JsonPrimitive(true), "last_device" to JsonPrimitive(""), "last_device_name" to JsonPrimitive(""))) }
        cleanUp(vm)
    }

    private fun connectingLogged() = vm.log.value.any { it.note.startsWith("Connecting to") && it.note.contains(LAST) }

    @Test
    fun reconnect_on_launch_connects_to_the_last_heater() {
        runBlocking {
            vm.saveConfigNow(mapOf("auto_connect" to JsonPrimitive(true), "last_device" to JsonPrimitive(LAST), "last_device_name" to JsonPrimitive("Test heater")))
        }
        vm.autoConnectOnLaunch(bluetoothOn = { true })
        rule.waitUntil(15_000) { connectingLogged() }
    }

    @Test
    fun reconnect_on_launch_off_connects_to_nothing() {
        runBlocking {
            vm.saveConfigNow(mapOf("auto_connect" to JsonPrimitive(false), "last_device" to JsonPrimitive(LAST), "last_device_name" to JsonPrimitive("Test heater")))
        }
        vm.autoConnectOnLaunch(bluetoothOn = { true })
        Thread.sleep(3_000)
        rule.waitForIdle()
        assertTrue(!connectingLogged())
        assertEquals("idle", vm.snapshot.value.link)
    }

    @Test
    fun the_last_heater_is_offered_by_your_name_for_it() {
        runBlocking {
            vm.saveConfigNow(mapOf("auto_connect" to JsonPrimitive(false), "last_device" to JsonPrimitive(LAST), "last_device_name" to JsonPrimitive("BYD-1")))
            vm.saveHeaterName(LAST, "Van")
        }
        rule.onNodeWithText("Reconnect to Van", ignoreCase = true).performClick()
        rule.waitUntil(15_000) { connectingLogged() }
        assertEquals("BYD-1", vm.snapshot.value.device?.name)            // never connects under your name for it
        runBlocking { vm.saveHeaterName(LAST, "") }
    }

    @Test
    fun demo_button_connects_and_shows_dashboard() {
        rule.onNodeWithText("Try the demo heater", ignoreCase = true).performClick()
        rule.waitUntil(30_000) { vm.snapshot.value.let { it.link == "connected" && it.state != null } }      // E-STOP is there while connecting too
        rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Emergency stop").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(vm.snapshot.value.demo)
        assertEquals("connected", vm.snapshot.value.link)
        // the dashboard, not the connect screen: the start button is there
        rule.onNodeWithText("Hold to start", ignoreCase = true).assertExists()
    }
}

private const val LAST = "AA:BB:CC:DD:EE:01"
