package com.dieselheater.app

import android.Manifest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.rule.GrantPermissionRule
import com.dieselheater.app.ui.HeaterRoot
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.update.ReleaseParse
import com.dieselheater.app.update.ReleaseResult
import com.dieselheater.app.update.ReleaseSource
import com.dieselheater.app.update.parseRelease
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The Info tab, offline: a fake release source stands in for GitHub. */
@OptIn(ExperimentalTestApi::class)
class InfoTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS,
    )

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private lateinit var vm: HeaterViewModel

    private fun fake(json: String) = object : ReleaseSource {
        override suspend fun latest(): ReleaseResult = ReleaseResult.Ok(parseRelease(json))
    }

    @Before
    fun setUp() {
        vm = newViewModel()
        rule.setContent { HeaterRoot(vm, forceCalm = true) }
        rule.onNodeWithTag("tab_info").performClick()
    }

    @After
    fun tearDown() = cleanUp(vm)

    @Test
    fun shows_version_licence_and_no_heater() {
        rule.onNodeWithTag("info_version").assertTextContains(BuildConfig.VERSION_NAME, substring = true)
        rule.onNodeWithTag("info_build").assertTextContains(BuildConfig.VERSION_CODE.toString())
        rule.onNodeWithTag("info_heater_heater").assertTextContains("Not connected")
        rule.onNodeWithTag("info_licence").performScrollTo().assertTextContains("MIT", substring = true)
    }

    @Test
    fun notices_sheet_shows_the_notices_and_a_font_licence() {
        rule.onNodeWithTag("info_notices").performScrollTo().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("notices_text").fetchSemanticsNodes().isNotEmpty() }
        fun shown() = rule.onNodeWithTag("notices_text").fetchSemanticsNode().config.toString()
        try {
            rule.waitUntil(10_000) { shown().contains("kotlinx-serialization-json") }
        } catch (e: Throwable) {
            throw AssertionError("notices text was: " + shown().take(400), e)
        }
        org.junit.Assert.assertTrue(shown().contains("SIL Open Font License"))
        rule.onNodeWithTag("notices_close").performClick()
    }

    @Test
    fun a_newer_release_is_offered_with_its_notes() {
        vm.releaseSource = fake(
            """{"tag_name":"v99.0.0","draft":false,"body":"## What's new\n- Something good","assets":[
            {"name":"BluetoothDieselHeaterControl-99.0.0.apk","browser_download_url":"https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control/releases/download/v99.0.0/a.apk","size":2097152}]}""",
        )
        rule.onNodeWithTag("info_check").performScrollTo().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("info_available").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("info_available").assertTextContains("99.0.0", substring = true)
        rule.onNodeWithTag("info_notes").assertExists()
        rule.onNodeWithTag("info_download").performScrollTo().assertIsEnabled()
    }

    @Test
    fun the_same_version_is_up_to_date() {
        vm.releaseSource = fake(
            """{"tag_name":"v${BuildConfig.VERSION_NAME}","assets":[
            {"name":"BluetoothDieselHeaterControl-${BuildConfig.VERSION_NAME}.apk","browser_download_url":"https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control/releases/download/v99.0.0/a.apk","size":1}]}""",
        )
        rule.onNodeWithTag("info_check").performScrollTo().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("info_available").fetchSemanticsNodes().isEmpty() && vm.updater.state.value is com.dieselheater.app.update.UpdateState.UpToDate }
        rule.onNodeWithText("latest version", substring = true).assertExists()
    }

    @Test
    fun rate_limiting_and_being_offline_give_friendly_messages() {
        vm.releaseSource = object : ReleaseSource { override suspend fun latest() = ReleaseResult.RateLimited }
        rule.onNodeWithTag("info_check").performScrollTo().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("info_error").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("info_error").assertTextContains("limiting", substring = true)
        vm.releaseSource = object : ReleaseSource { override suspend fun latest() = ReleaseResult.Offline }
        rule.onNodeWithTag("info_check").performScrollTo().performClick()
        rule.waitUntil(10_000) {
            runCatching { rule.onNodeWithTag("info_error").assertTextContains("internet", substring = true) }.isSuccess
        }
    }
}
