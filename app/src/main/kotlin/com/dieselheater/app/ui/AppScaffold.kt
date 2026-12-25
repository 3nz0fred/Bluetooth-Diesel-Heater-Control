package com.dieselheater.app.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.dieselheater.app.service.BatteryExemption
import com.dieselheater.core.hints.HINTS_DISMISSED_KEY
import com.dieselheater.core.hints.HINT_PROGRAMME_ENDING
import com.dieselheater.core.hints.shouldShowHint
import com.dieselheater.app.service.makerSteps
import com.dieselheater.app.ui.components.HeaterBackdrop
import com.dieselheater.app.ui.components.HeaterNavBar
import com.dieselheater.app.ui.components.HeaterNavRail
import com.dieselheater.app.ui.components.NavIcon
import com.dieselheater.app.ui.screens.ConnectScreen
import com.dieselheater.app.ui.screens.DashboardHeader
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.app.ui.screens.DashboardScreen
import com.dieselheater.app.ui.screens.HistoryScreen
import com.dieselheater.app.ui.screens.InfoScreen
import com.dieselheater.app.ui.screens.LogScreen
import com.dieselheater.app.ui.screens.SettingsScreen
import com.dieselheater.app.ui.theme.HeaterTheme
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.app.ui.theme.lookOf
import com.dieselheater.app.ui.components.ColourMath
import com.dieselheater.app.ui.scene.LocalScene
import com.dieselheater.app.ui.scene.ProvideScene
import com.dieselheater.app.ui.screens.LiveDashboard
import com.dieselheater.app.ui.theme.LocalCalm
import androidx.compose.foundation.isSystemInDarkTheme
import kotlinx.coroutines.flow.collectLatest

/** Window width classes (Material): compact < 600 dp, medium < 840 dp, expanded from there. */
enum class WidthClass {
    COMPACT, MEDIUM, EXPANDED;

    /** Navigation rail and two-pane screens, instead of a bottom bar and one column. */
    val wide: Boolean get() = this != COMPACT

    companion object {
        fun of(widthDp: Int): WidthClass = if (widthDp < 600) COMPACT else if (widthDp < 840) MEDIUM else EXPANDED
    }
}

private val Tabs = listOf(NavIcon.Heater to "Heater", NavIcon.History to "History", NavIcon.Settings to "Settings", NavIcon.Log to "Log", NavIcon.Info to "Info")

/**
 * The whole app UI: the look from the settings (`look_mode`, `look_colour`, `look_surface`, `look_custom`, `calm_visuals`), the backdrop and
 * the [AppScaffold]. [widthOverrideDp] pretends the window has that width (tests, previews); [forceCalm] stops
 * every decorative animation (tests that must go idle).
 */
@Composable
fun HeaterRoot(vm: HeaterViewModel, widthOverrideDp: Int? = null, forceCalm: Boolean = false) {
    val cfg by vm.config.collectAsState()
    val picking = vm.lookPreview                                  // the colour being picked, before it is saved
    val look = lookOf(
        cfg.string("look_mode", "system"), if (picking != null) "custom" else cfg.string("look_colour", "slate"), cfg.string("look_surface", "glass"),
        picking?.let(ColourMath::toHex) ?: cfg.string("look_custom", "#ff8a3d"), isSystemInDarkTheme(),
    )
    HeaterTheme(look, calm = forceCalm || cfg.bool("calm_visuals")) {
        SystemBars()
        ProvideScene(enabled = !LocalCalm.current) {
            HeaterBackdrop {
                AppScaffold(vm, widthOverrideDp)
            }
        }
    }
}

/** Light or dark status/navigation bar icons to suit the theme (the bars themselves are transparent: edge to edge). */
@Composable
private fun SystemBars() {
    val view = LocalView.current
    val dark = LocalHeaterTokens.current.isDark
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        val c = WindowCompat.getInsetsController(window, view)
        c.isAppearanceLightStatusBars = !dark
        c.isAppearanceLightNavigationBars = !dark
    }
}

/**
 * Bottom bar (Heater, History, Settings, Log) on a phone; a navigation rail and two-pane dashboard at medium and
 * expanded widths. The Heater tab is the dashboard when a heater is showing, otherwise the Connect screen. Snackbars
 * carry refused actions, confirmations and the controller's alerts; the battery explanation appears once, on the
 * first heater connect.
 */
@Composable
fun AppScaffold(vm: HeaterViewModel, widthOverrideDp: Int? = null) {
    val snap by vm.snapshot.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    val t = LocalHeaterTokens.current

    LaunchedEffect(vm) {
        vm.messages.collectLatest { m ->                // the newest replaces what is showing: "Emergency stop sent" must not queue
            snackbar.showSnackbar(m.text, duration = if (m.error) SnackbarDuration.Long else SnackbarDuration.Short)
        }
    }

    // imePadding: under forced edge-to-edge (targetSdk 35+) the keyboard would otherwise cover the fields at the bottom of Settings
    val corners = rememberCornerInsets()
    CompositionLocalProvider(LocalCornerInsets provides corners) {
    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().displayCutoutPadding().imePadding()) {
        val width = WidthClass.of(widthOverrideDp ?: maxWidth.value.toInt())
        val content: @Composable () -> Unit = {
            Box(Modifier.fillMaxSize()) {
                if (tab == 0) HeaterTab(vm, width) else Column(Modifier.fillMaxSize()) {
                    if (showsHeater(snap)) DashboardHeader(vm, snap)         // Emergency stop is on every tab
                    Box(Modifier.weight(1f)) {
                        when (tab) {
                            1 -> HistoryScreen(vm, width.wide)
                            2 -> SettingsScreen(vm, width.wide)
                            3 -> LogScreen(vm, width.wide)
                            else -> InfoScreen(vm, width.wide)
                        }
                    }
                }
                SnackbarHost(
                    snackbar,
                    Modifier.align(Alignment.BottomCenter).absolutePadding(left = 8.dp + corners.bottomLeft, right = 8.dp + corners.bottomRight, top = 8.dp, bottom = 8.dp),
                )
            }
        }
        if (width.wide) {
            Row(Modifier.fillMaxSize()) {
                HeaterNavRail(Tabs, tab, { tab = it }, Modifier.testTag("nav_rail"))
                Box(Modifier.weight(1f).fillMaxSize()) { content() }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) { content() }
                HeaterNavBar(Tabs, tab, { tab = it }, Modifier.testTag("nav_bar"))
            }
        }
    }
    }

    if (vm.batteryPrompt) BatteryPrompt(onDone = vm::dismissBatteryPrompt)

    // the app finished a turbo or burn-off by itself: explain it once, now that the app is in front
    val hintPending by vm.endingHintPending.collectAsState()
    val cfg by vm.config.collectAsState()
    if (!vm.batteryPrompt && cfg.isNotEmpty() && shouldShowHint(hintPending, cfg.string(HINTS_DISMISSED_KEY), HINT_PROGRAMME_ENDING)) {
        EndingHintDialog(
            onOk = { vm.dismissEndingHint(false) },
            onNever = { vm.dismissEndingHint(true) },
            onOpenSettings = { vm.dismissEndingHint(false); tab = 2 },
        )
    }
}

/** There is a heater to show readings of, and to stop. */
private fun showsHeater(snap: Snapshot) = snap.state != null && snap.statusAge != null && snap.link in setOf("connected", "reconnecting")

@Composable
private fun HeaterTab(vm: HeaterViewModel, width: WidthClass) {
    val snap by vm.snapshot.collectAsState()
    when {
        !showsHeater(snap) -> ConnectScreen(vm)
        LocalScene.current != null -> LiveDashboard(vm, twoPane = width.wide)
        else -> DashboardScreen(vm, twoPane = width.wide)
    }
}

/**
 * First heater connect: why the app wants to run in the background, the Android exemption request, and (on the
 * phones that need it) the maker's extra steps. Every intent is tried inside try/catch; a maker screen that does not
 * exist falls back to this app's details page.
 */
@Composable
private fun BatteryPrompt(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val maker = remember { makerSteps(Build.MANUFACTURER) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Keep the heater connected") },
        text = {
            Column {
                Text(
                    "The heater is controlled from your pocket, so Android must not put this app to sleep while it runs a " +
                        "programme such as turbo or the shutdown burn-off. Allow it to ignore battery optimisation."
                )
                if (maker != null) {
                    Text("\n${maker.maker}:", Modifier.padding(top = 4.dp))
                    maker.steps.forEachIndexed { i, step -> Text("${i + 1}. $step") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { launchSafely(ctx, BatteryExemption.requestIntent(ctx), BatteryExemption.appDetailsIntent(ctx)); onDone() }) {
                Text("Allow")
            }
        },
        dismissButton = {
            Row {
                if (maker?.intentHint != null) {
                    TextButton(onClick = { launchSafely(ctx, makerIntent(maker.intentHint!!), BatteryExemption.appDetailsIntent(ctx)) }) {
                        Text("Open phone settings")
                    }
                }
                TextButton(onClick = onDone) { Text("Not now") }
            }
        },
    )
}

internal fun makerIntent(hint: String): Intent {
    val (pkg, cls) = hint.split('/', limit = 2)
    return Intent().setComponent(ComponentName(pkg, cls)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/** Start [intent]; if the screen is missing or refuses us, start [fallback] (this app's details page) instead. */
internal fun launchSafely(ctx: Context, intent: Intent, fallback: Intent) {
    com.dieselheater.app.service.HeaterService.expectSystemFlow()
    try {
        ctx.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        tryStart(ctx, fallback)
    } catch (e: SecurityException) {
        tryStart(ctx, fallback)
    }
}

private fun tryStart(ctx: Context, intent: Intent) {
    try {
        ctx.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        com.dieselheater.app.service.HeaterService.cancelSystemFlow()      // nothing opened: not a system flow
    } catch (e: SecurityException) {
        com.dieselheater.app.service.HeaterService.cancelSystemFlow()
    }
}
