package com.dieselheater.app

import android.Manifest
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.screens.Banners
import com.dieselheater.app.ui.screens.ControlsSection
import com.dieselheater.app.ui.screens.DashboardHeader
import com.dieselheater.app.ui.screens.HeaterTimersCard
import com.dieselheater.app.ui.screens.SceneCard
import com.dieselheater.app.ui.screens.SettingsCards
import com.dieselheater.app.ui.theme.HeaterTheme
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.core.controller.Snapshot
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Each kind of heater, as its own protocol code reports it (tools/gen_heaters.py): only what it can do is on screen. */
class SupportedScreensTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS,
    )

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private val heaters: Map<String, Snapshot> = Json { ignoreUnknownKeys = true }
        .decodeFromString(javaClass.getResource("/heaters.json")!!.readText())
    private lateinit var vm: HeaterViewModel
    private var shown by mutableStateOf<Snapshot?>(null)
    private var settings by mutableStateOf(false)

    @Before
    fun setUp() {
        vm = newViewModel()
        rule.setContent {
            HeaterTheme(com.dieselheater.app.ui.theme.lookOf("dark", "ember", "glass", "#ff8a3d", true), calm = true) {
                val s = shown
                if (s != null) key(s.family, s.stopOnly, settings, s.link) {
                    Column(Modifier.fillMaxSize().background(LocalHeaterTokens.current.bg).verticalScroll(rememberScrollState())) {
                        if (settings) SettingsCards(vm, s)
                        else { DashboardHeader(vm, s); Banners(s, vm); ControlsSection(vm, s) }
                    }
                }
            }
        }
    }

    @After
    fun tearDown() = cleanUp(vm)

    private fun show(name: String, page: Boolean = false, snap: Snapshot = heaters.getValue(name)) {
        shown = snap
        settings = page
        rule.waitForIdle()
        Thread.sleep(400)                          // or the picture can still show the heater before this one
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("screencap -p /data/local/tmp/has-$name-${if (page) "settings" else "main"}.png")
        java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
        pfd.close()
    }

    private fun has(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun says(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** The app's own rows that are shown: fan-only trial, PIN, Neo password, address, clock. */
    private fun rows() = listOf("app_fan_only", "pin_field", "neo_field", "mac_field", "app_auto_sync_clock").filter(::has)

    @Test
    fun a_heater_can_be_given_your_own_name() {
        val a = heaters.getValue("plain").let { it.copy(device = it.device!!.copy(address = "AA:BB:CC:DD:EE:01", name = "BYD-1")) }
        fun names() = (vm.config.value["heater_names"] as kotlinx.serialization.json.JsonObject).mapValues { (it.value as kotlinx.serialization.json.JsonPrimitive).content }
        kotlinx.coroutines.runBlocking { vm.saveHeaterName("AA:BB:CC:DD:EE:02", "Workshop") }
        show("plain", snap = a)
        rule.onNodeWithTag("name_heater").performClick()
        assertEquals(true, says("still calls itself BYD-1"))
        rule.onNodeWithTag("name_field").performTextReplacement("Van")
        rule.onNodeWithText("Save name").performClick()
        rule.waitUntil(5_000) { names().size == 2 }
        assertEquals(mapOf("AA:BB:CC:DD:EE:01" to "Van", "AA:BB:CC:DD:EE:02" to "Workshop"), names())      // the other heater keeps its own
        show("named", snap = a.copy(ownName = "Van"))
        assertEquals(true, says("Van"))
        rule.onNodeWithTag("name_heater").performClick()
        show("plain", snap = a.copy(device = a.device!!.copy(address = "AA:BB:CC:DD:EE:02"), ownName = "Workshop"))
        assertEquals(false, has("name_field"))                 // another heater: the question is no longer about it
        rule.onNodeWithTag("name_heater").performClick()
        rule.onNodeWithTag("name_field").performTextReplacement("")
        rule.onNodeWithText("Save name").performClick()
        rule.waitUntil(5_000) { names().size == 1 }
        show("plain", snap = a.copy(demo = true))
        assertEquals(false, has("name_heater"))
        kotlinx.coroutines.runBlocking { vm.saveHeaterName("AA:BB:CC:DD:EE:01", "") }
    }

    @Test
    fun settings_are_only_the_heaters_own() {
        val expected = mapOf(
            "plain" to listOf("pin_field"),
            "enc" to listOf("app_fan_only", "pin_field", "app_auto_sync_clock"),
            "v21" to listOf("pin_field", "mac_field", "app_auto_sync_clock"),
            "neo" to listOf("neo_field"),
            "cronus" to emptyList(),
        )
        for ((name, rows) in expected) {
            show(name, page = true)
            assertEquals(name, rows.toSet(), rows().toSet())
        }
    }

    @Test
    fun an_older_heater_has_no_settings_of_its_own_but_can_be_shown_in_other_units() {
        show("plain", page = true)
        assertEquals(false, has("setting_language") || has("setting_sync_clock") || has("setting_tank_volume"))
        rule.onNodeWithTag("units_US (°F, ft, US gal)").assertExists()
        rule.onNodeWithTag("clock_12-hour (1:05 PM)").assertExists()
        rule.onNodeWithTag("label_fuel_switch").assertExists()
        rule.onNodeWithTag("label_soot_switch").assertExists()
        rule.onNodeWithTag("factory_reset").assertDoesNotExist()
        rule.onNodeWithTag("change_pin").performScrollTo().performClick()
        rule.onNodeWithTag("pin_new").performTextReplacement("12")
        rule.onNodeWithTag("pin_send").performClick()
        rule.onNodeWithText("The PIN must be four digits.").assertExists()
        rule.onNodeWithTag("pin_new").performTextReplacement("4321")
        rule.onNodeWithTag("pin_again").performTextReplacement("4322")
        rule.onNodeWithTag("pin_send").performClick()
        rule.onNodeWithText("The two PINs are not the same.").assertExists()
    }

    @Test
    fun a_heater_that_can_only_be_read_has_no_controls() {
        show("cronus")
        assertEquals(false, has("power_button") || has("turbo_button") || has("burn_button") || has("prime_button"))
        assertEquals(false, says("E-STOP") || says("Burn off") || says("Thermostat"))
        assertEquals(true, says("Readings only"))
    }

    @Test
    fun a_fault_is_explained_and_starting_is_blocked() {
        show("hg")
        rule.onNodeWithTag("power_button").assertExists()
        show("hg_fault")
        assertEquals(true, says(heaters.getValue("hg_fault").stopOnly!!))
        assertEquals(false, has("setting_sync_clock"))
    }

    /** The same make at another address: what was being asked about the first heater must not be answered for the second. */
    private fun switchHeater() {
        shown = shown!!.copy(device = shown!!.device!!.copy(address = "AA:BB:CC:DD:EE:01"))
        rule.waitForIdle()
    }

    @Test
    fun an_open_question_closes_when_the_heater_changes() {
        fun check(heater: String, page: Boolean, open: String, dialog: String) {
            show(heater, page)
            if (open.startsWith("setting_neo")) rule.onNodeWithTag("installer_settings").performScrollTo().performClick()
            rule.onNodeWithTag(open).performScrollTo().performClick()
            assertEquals("$open opens", true, has(dialog))
            switchHeater()
            assertEquals("$open closes", false, has(dialog))
        }
        check("v21", true, "factory_reset", "ask_yes")
        check("v21", true, "change_pin", "pin_new")
        check("neo", true, "setting_neo_pump_max_plus", "ask_yes")
        check("fdik", false, "fuel_pump_button", "ask_yes")
    }

    /** What can still be pressed, by tag or text. */
    private fun pressable(): Set<String> = rule.onAllNodes(hasClickAction().and(isEnabled())).fetchSemanticsNodes().map { n ->
        n.config.getOrNull(SemanticsProperties.TestTag) ?: n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ")
            ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: "?"
    }.toSet()

    /** Out of range, only Disconnect, the emergency stop and the app's own settings can be pressed. */
    @Test
    fun nothing_is_sent_to_a_heater_that_is_out_of_range() {
        show("cronus-lost", page = true, snap = heaters.getValue("cronus").copy(link = "reconnecting", fresh = false, statusAge = 9.0))
        val appsOwn = pressable()                                          // it has no setting of its own and no controls
        for ((name, snap) in heaters) {
            val lost = snap.copy(link = "reconnecting", fresh = false, statusAge = 9.0, state = snap.state?.apply { phase = "running"; powerOn = true })
            show("$name-lost", snap = lost)
            assertEquals(name, setOfNotNull("Disconnect", "E-STOP".takeIf { snap.controlsLocked == null }), pressable())
            assertEquals(name, true, says("Connection lost"))
            show("$name-lost", page = true, snap = lost)
            assertEquals("$name settings", appsOwn, pressable())
        }
    }

    /** An ending still owed can be given up while the heater is out of range, but only after a warning. */
    @Test
    fun giving_up_on_an_owed_ending_asks_first() {
        val owed = com.dieselheater.core.programs.ProgramStatus("turbo", null, null, 0.0, 1800.0, null, null, null)
        show("fdik-owed", snap = heaters.getValue("fdik").copy(link = "reconnecting", fresh = false, statusAge = 9.0, program = owed))
        rule.onNodeWithText("Disconnect").performClick()
        assertEquals(true, says("Turbo's end hasn't reached the heater yet"))
        rule.onNodeWithText("Stay connected").performClick()
        assertEquals(false, says("Turbo's end hasn't reached the heater yet"))
        assertEquals(true, says("E-STOP"))
    }

    /** While the app is still putting a setting back, or has given up on it, the heater can be stopped as usual. */
    @Test
    fun stop_stays_in_reach_while_an_ending_is_owed() {
        for (finishing in listOf("restore", "stop", "failed")) for ((name, snap) in heaters) {
            if (snap.controlsLocked != null || snap.caps?.modes.isNullOrEmpty()) continue
            val owed = com.dieselheater.core.programs.ProgramStatus(null, null, null, null, null, null, finishing, null)
            show("$name-$finishing", snap = snap.copy(link = "connected", fresh = true, program = owed, state = snap.state?.apply { phase = "running"; powerOn = true }))
            rule.onNodeWithTag("power_button").performScrollTo().assertIsEnabled()
            assertEquals("$name $finishing", true, says("Stop") && says("E-STOP"))
        }
    }

    /** Every setting of every heater is on the page, has its place elsewhere, or waits for its switch. */
    @Test
    fun no_heater_loses_a_setting() {
        val elsewhere = setOf("tank_volume", "neo_tank", "reset_fuel", "fuel_pump")
        for ((name, snap) in heaters) {
            if (snap.stopOnly != null || snap.caps == null || snap.state == null) continue
            show(name, page = true)
            if (has("installer_settings")) rule.onNodeWithTag("installer_settings").performScrollTo().performClick()
            rule.waitForIdle()
            val waits = mapOf("startup_temp_diff" to "auto_start_stop", "shutdown_temp_diff" to "auto_start_stop", "co_limit" to "co_shutoff")
            for (spec in snap.caps!!.settings) {
                if (spec.key in elsewhere || snap.state!!.settings[waits[spec.key]] == 0 && has("setting_${waits[spec.key]}")) continue
                assertEquals("$name ${spec.key}", true, has("setting_${spec.key}") || has("setting_${spec.key}_plus"))
            }
        }
    }

    @Test
    fun installer_settings_wait_until_asked_for() {
        show("neo", page = true)
        assertEquals(false, has("setting_neo_pump_max"))
        rule.onNodeWithTag("installer_settings").performScrollTo().performClick()
        rule.onNodeWithTag("setting_neo_pump_max_plus").performScrollTo().assertIsEnabled().performClick()
        rule.onNodeWithTag("ask_yes").assertExists()                       // it asks before it sends
    }

    @Test
    fun scenes_are_shown_where_the_heater_holds_them() {
        show("hc", page = true)
        rule.onNodeWithText("Holds 20 °C, give or take 3°.").assertExists()
        rule.onNodeWithTag("scene_1_temp_plus").performScrollTo().performClick()
        val heating = heaters.getValue("hc").state!!.phase in setOf("self_test", "ignition", "running")
        rule.onNodeWithTag("scene_1_use").run { if (heating) assertIsEnabled() else assertIsNotEnabled() }
        show("mvp1", page = true)
        assertEquals(false, has("scene_1_save"))
    }

    @Test
    fun every_heater_has_a_main_page() {
        for (name in heaters.keys) {
            show(name)
            assertEquals(name, heaters.getValue(name).caps!!.modes.isNotEmpty(), has("power_button"))
            assertEquals(name, heaters.getValue(name).caps!!.supportsPriming, has("prime_button"))
            assertEquals(name, heaters.getValue(name).caps!!.settings.any { it.key == "fuel_pump" }, has("fuel_pump_button"))
        }
    }
}
