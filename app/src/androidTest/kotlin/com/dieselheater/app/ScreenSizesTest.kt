package com.dieselheater.app

import android.Manifest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.dieselheater.app.ui.HeaterRoot
import com.dieselheater.app.ui.HeaterViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Emergency stop is whole and on screen on every tab, no word is cut or broken in two, and Stop can be reached, whatever the screen and text size the device is set to
 * (`wm size`, `wm density`, `settings put system font_scale`). `-e shot small` also saves /data/local/tmp/<shot>-<look>-<tab>.png.
 */
class ScreenSizesTest {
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
    }

    @After
    fun tearDown() = cleanUp(vm)

    private fun shot(name: String) {
        val prefix = InstrumentationRegistry.getArguments().getString("shot") ?: return
        Thread.sleep(700)
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/$prefix-$name.png")
        java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
        pfd.close()
    }

    /** Texts with a word split over two lines, or cut off. */
    private fun brokenWords(): List<String> = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
        .fetchSemanticsNodes().mapNotNull { node ->
            val out = ArrayList<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
            val r = out.firstOrNull() ?: return@mapNotNull null
            val text = r.layoutInput.text.text
            val split = (0 until r.lineCount - 1).any { i -> r.getLineEnd(i).let { it in 1 until text.length && text[it - 1].isLetterOrDigit() && text[it].isLetterOrDigit() } }
            val cut = r.getLineEnd(r.lineCount - 1) < text.trimEnd().length || (0 until r.lineCount).any(r::isLineEllipsized) || node.size.height < r.multiParagraph.height * 0.8f
            if (split) "broken '$text'" else if (cut) "cut '$text'" else null
        }.distinct()

    private fun stopIsInReach(calm: Boolean) {
        rule.setContent { HeaterRoot(vm, forceCalm = calm) }
        val look = if (calm) "calm" else "live"
        runBlocking {
            vm.saveConfigNow(mapOf("calm_visuals" to kotlinx.serialization.json.JsonPrimitive(calm)))
            vm.startDemoNow()
        }
        rule.waitUntil(30_000) { vm.snapshot.value.let { it.link == "connected" && it.state != null && it.fresh } }
        runBlocking { vm.withController { it.power(true) } }
        rule.waitUntil(60_000) { vm.snapshot.value.state?.phase == "running" }
        val bad = ArrayList<String>()
        for (tab in listOf("heater", "history", "settings", "log", "info")) {
            rule.onNodeWithTag("tab_$tab").performClick()
            rule.waitForIdle()
            shot("$look-$tab")
            val root = rule.onAllNodes(isRoot())[0].getUnclippedBoundsInRoot()
            val b = rule.onNode((hasText("Emergency stop", substring = true, ignoreCase = true) or
                hasContentDescription("Emergency stop", substring = true, ignoreCase = true)) and hasClickAction()).getUnclippedBoundsInRoot()
            if (tab != "log") bad += brokenWords().map { "$tab: $it" }          // the log's raw bytes break anywhere
            if (b.left < root.left || b.right > root.right || b.top < root.top || b.bottom > root.bottom) bad += "$tab: $b outside $root"
        }
        println("words $look: $bad")
        assertTrue(bad.joinToString("; "), bad.isEmpty())
        rule.onNodeWithTag("tab_heater").performClick()
        rule.onNodeWithTag("power_button").performScrollTo()
        shot("$look-stop")
        rule.onNodeWithTag("power_button").performClick()
        rule.waitUntil(20_000) { vm.snapshot.value.state?.phase != "running" }
    }

    @Test
    fun with_the_still_picture() = stopIsInReach(calm = true)

    @Test
    fun with_the_moving_picture() = stopIsInReach(calm = false)
}
