package com.dieselheater.app

import android.Manifest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.center
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.test.rule.GrantPermissionRule
import com.dieselheater.app.ui.HeaterRoot
import com.dieselheater.app.ui.HeaterViewModel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The demo heater, through the real service, driven through the real screens. */
@OptIn(ExperimentalTestApi::class)
class DashboardTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS,
    )

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private lateinit var vm: HeaterViewModel
    private var widthDp by mutableStateOf<Int?>(null)
    private var calm by mutableStateOf(true)

    @Before
    fun setUp() {
        vm = newViewModel()
        vm.dismissEndingHint(false)                      // an earlier test may have left it waiting; it would cover the screen
        rule.setContent { HeaterRoot(vm, widthOverrideDp = widthDp, forceCalm = calm) }
        runBlocking { vm.startDemoNow() }
        rule.waitUntil(30_000) { vm.snapshot.value.let { it.link == "connected" && it.state != null && it.fresh } }
        rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Emergency stop").fetchSemanticsNodes().isNotEmpty() }
    }

    @After
    fun tearDown() = cleanUp(vm)

    private fun phase() = vm.snapshot.value.state?.phase
    private fun powerFrames() = vm.log.value.count { it.dir == "tx" && it.note.contains("power on") }
    private fun commandFrames() = vm.log.value.count { it.dir == "tx" && !it.note.contains("status") }

    /** Hold the button for [ms] of test time; [during] runs mid-hold. */
    private fun hold(tag: String, ms: Long = 700, during: () -> Unit = {}) {
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag(tag).performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(300)
        during()
        rule.mainClock.advanceTimeBy(ms - 300)
        rule.onNodeWithTag(tag).performTouchInput { up() }
        rule.mainClock.autoAdvance = true
    }

    private fun startHeaterAndWaitRunning() {
        hold("power_button")
        rule.waitUntil(60_000) { phase() == "running" }
    }

    @Test
    fun start_requires_hold() {
        rule.onNodeWithText("Hold to start", ignoreCase = true).assertExists()
        rule.onNodeWithTag("power_button").performClick()          // a tap (a pocket touch) must not start it
        Thread.sleep(1_500)
        rule.waitForIdle()
        assertEquals("standby", phase())
        assertEquals(0, powerFrames())
        hold("power_button")
        rule.waitUntil(15_000) { phase() != "standby" }
        assertEquals(1, powerFrames())
    }

    @Test
    fun stop_runs_shutdown_sequence_to_standby() {
        startHeaterAndWaitRunning()
        rule.onNodeWithTag("power_button").performClick()          // Stop is a tap
        rule.waitUntil(15_000) { phase() == "cooldown" }
        rule.waitUntil(90_000) { phase() == "standby" }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Hold to start", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun turbo_then_stop_restores_previous_level() {
        startHeaterAndWaitRunning()
        val before = vm.snapshot.value.state?.setLevel
        assertEquals(5, before)
        rule.onNodeWithTag("turbo_button").performClick()          // heater on: a sheet asks for the time
        rule.onNodeWithText("15 minutes").performClick()
        rule.waitUntil(30_000) { vm.snapshot.value.program?.program == "turbo" && vm.snapshot.value.state?.setLevel == 10 }
        rule.onNodeWithTag("power_button").performClick()          // Stop during turbo: level back first, then stop
        rule.waitUntil(30_000) { phase() == "cooldown" || phase() == "standby" }
        rule.waitUntil(30_000) { vm.snapshot.value.state?.setLevel == before }
        assertEquals(before, vm.snapshot.value.state?.setLevel)
    }

    @Test
    fun turbo_sheet_closes_when_the_heater_stops() {
        // M5: with the sheet open the heater stops (panel, fault...): a tap on "30 minutes" must not start it at full power
        startHeaterAndWaitRunning()
        rule.onNodeWithTag("turbo_button").performClick()
        rule.onNodeWithText("30 minutes").assertExists()
        val frames = powerFrames()
        runBlocking { vm.withController { it.emergencyStop() } }       // stands in for any way the heater stops
        rule.waitUntil(30_000) { phase() == "cooldown" || phase() == "standby" }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("30 minutes").fetchSemanticsNodes().isEmpty() }
        assertEquals(frames, powerFrames())
    }

    @Test
    fun emergency_stop_confirms() {
        hold("power_button")
        rule.waitUntil(15_000) { phase() in listOf("self_test", "ignition", "running") }
        rule.onNodeWithContentDescription("Emergency stop").performClick()    // one tap, no confirm dialog
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Emergency stop sent", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(30_000) { vm.snapshot.value.program?.emergency == "confirmed" }
        assertTrue(phase() in listOf("cooldown", "standby"))
    }

    @Test
    fun theme_change_while_pending_sends_nothing() {
        // the theme changes in the middle of a hold: the hold neither cancels nor repeats, so one frame goes out
        hold("power_button") {
            runBlocking { vm.saveConfigNow(mapOf("look_colour" to JsonPrimitive("ocean"))) }
            rule.mainClock.advanceTimeByFrame()
        }
        rule.waitUntil(15_000) { phase() != "standby" }
        Thread.sleep(1_000)
        assertEquals(1, powerFrames())
        // and a theme change on its own sends no frame at all
        val frames = commandFrames()
        runBlocking { vm.saveConfigNow(mapOf("look_colour" to JsonPrimitive("ember"))) }
        Thread.sleep(1_000)
        assertEquals(frames, commandFrames())
    }

    @Test
    fun dial_is_centred_on_wide_screens() {
        widthDp = 400                                    // one pane, also when the test device is a foldable
        rule.waitForIdle()
        val dial = rule.onNodeWithTag("dial").getBoundsInRoot()
        val root = rule.onRoot().getBoundsInRoot()
        val dialCentre = (dial.left.value + dial.right.value) / 2f
        val rootCentre = (root.left.value + root.right.value) / 2f
        assertEquals(rootCentre, dialCentre, 1f)
    }

    /** What TalkBack is given: the picture must not cover the controls that lie over it. */
    @Test
    fun screen_readers_reach_the_controls_over_the_live_picture() {
        runBlocking { vm.saveConfigNow(mapOf("calm_visuals" to JsonPrimitive(false))) }   // new installs start in Calm mode
        calm = false
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        rule.waitUntil(15_000) { device.hasObject(By.descStartsWith("Live picture")) }
        val modes = By.text("Thermostat")
        for (what in listOf(By.textContains("old to start"), By.textContains("Turbo"), By.descStartsWith("Room temperature"), By.desc("Emergency stop"), modes)) {
            // on a small screen the modes are on the next screenful
            if (what === modes && !device.hasObject(what)) rule.onNodeWithTag("live_scroll").performTouchInput { swipeUp(startY = height * 0.45f, endY = height * 0.15f, durationMillis = 60) }
            try {
                rule.waitUntil(3_000) {
                    // Compose only announces scrolling to a real screen reader, so this tool's copy of the screen goes stale
                    InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
                    device.hasObject(what)
                }
            } catch (e: Throwable) {
                throw AssertionError("not reachable: $what", e)
            }
        }
    }

    /** The extra readings must not push Start and Stop off a short screen (this emulator's). */
    @Test
    fun start_button_is_on_screen_over_the_live_picture() {
        runBlocking { vm.saveConfigNow(mapOf("calm_visuals" to JsonPrimitive(false))) }
        calm = false
        rule.waitUntil(15_000) { rule.onAllNodesWithTag("reading_facts").fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        val button = rule.onNodeWithTag("power_button").getBoundsInRoot()
        val nav = rule.onNodeWithTag("nav_bar").getBoundsInRoot()
        assertTrue("start button ends at ${button.bottom}, the tab bar starts at ${nav.top}", button.bottom <= nav.top)
    }

    /** However hard the swipe over the live picture, it goes on by one section. */
    @Test
    fun one_swipe_shows_the_next_section() {
        widthDp = 400
        runBlocking { vm.saveConfigNow(mapOf("calm_visuals" to JsonPrimitive(false))) }
        calm = false
        rule.waitUntil(15_000) { rule.onAllNodesWithTag("section_1").fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        fun scrolled() = rule.onNodeWithTag("live_scroll").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        fun swipe(up: Boolean, ms: Long) {
            rule.onNodeWithTag("live_scroll").performTouchInput {
                if (up) swipeUp(startY = height * 0.45f, endY = height * 0.15f, durationMillis = ms) else swipeDown(startY = height * 0.15f, endY = height * 0.45f, durationMillis = ms)
            }
            rule.waitForIdle()
        }
        val stops = mutableListOf(scrolled().value())
        while (stops.last() < scrolled().maxValue() - 2 && stops.size < 9) { swipe(up = true, ms = 60); stops += scrolled().value() }
        assertEquals("the swipes reach the last section: $stops", scrolled().maxValue(), stops.last(), 2f)
        // four sections, and one swipe more when the first is taller than the screen
        assertTrue("one section a swipe: $stops", stops.size in 4..5 && stops.zipWithNext().all { (a, b) -> b > a + 100 })
        swipe(up = false, ms = 60)
        assertEquals("$stops", stops[stops.size - 2], scrolled().value(), 2f)
    }

    @Test
    fun start_button_is_on_screen_without_scrolling() {
        widthDp = 400
        rule.waitForIdle()
        val button = rule.onNodeWithTag("power_button").getBoundsInRoot()
        val nav = rule.onNodeWithTag("nav_bar").getBoundsInRoot()
        assertTrue("start button ends at ${button.bottom}, the tab bar starts at ${nav.top}", button.bottom <= nav.top)
        assertTrue("start button is ${button.bottom - button.top} tall", (button.bottom - button.top).value >= 44f)
    }

    @Test
    fun two_pane_on_expanded_width() {
        widthDp = 400
        rule.waitForIdle()
        rule.onNodeWithTag("dashboard_one_pane").assertExists()
        rule.onNodeWithTag("nav_bar").assertExists()
        widthDp = 900
        rule.waitForIdle()
        rule.onNodeWithTag("dashboard_two_pane").assertExists()
        rule.onNodeWithTag("nav_rail").assertExists()
    }

    @Test
    fun theme_change_after_release_while_command_pending_sends_one_frame() {
        hold("power_button")
        // released, the start is still pending: the theme changes now and nothing more is sent
        runBlocking { vm.saveConfigNow(mapOf("look_colour" to JsonPrimitive("colourful"))) }
        rule.waitForIdle()
        rule.waitUntil(15_000) { phase() != "standby" }
        Thread.sleep(1_000)
        assertEquals(1, powerFrames())
        runBlocking { vm.saveConfigNow(mapOf("look_colour" to JsonPrimitive("ember"))) }
    }

    @Test
    fun cooldown_shows_the_cooling_card() {
        hold("power_button")
        rule.waitUntil(60_000) { phase() == "running" }
        rule.onNodeWithTag("power_button").performClick()
        rule.waitUntil(15_000) { phase() == "cooldown" }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Cooling down", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }
}
