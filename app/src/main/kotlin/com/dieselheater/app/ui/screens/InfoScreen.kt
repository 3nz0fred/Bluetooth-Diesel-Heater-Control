package com.dieselheater.app.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.BuildConfig
import com.dieselheater.app.service.HeaterService
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.bool
import com.dieselheater.app.ui.components.ActionKind
import com.dieselheater.app.ui.components.TapButton
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.app.update.CHANGELOG_URL
import com.dieselheater.app.update.ISSUES_URL
import com.dieselheater.app.update.REPO_URL
import com.dieselheater.app.update.ReleaseInfo
import com.dieselheater.app.update.UpdateState
import com.dieselheater.app.update.plainNotice
import com.dieselheater.app.update.updateBlock
import com.dieselheater.core.controller.Snapshot

/** The Info tab's lines about the connected heater: name, address, protocol; or just "Not connected". */
fun heaterInfoLines(s: Snapshot): List<Pair<String, String>> {
    val d = s.device
    if (d == null || s.link !in setOf("connected", "reconnecting")) return listOf("Heater" to "Not connected")
    return listOf(
        "Name" to d.name.ifEmpty { "(no name)" },
        "Address" to if (s.demo) "Demo heater" else d.address,
        "Protocol" to (s.familyLabel ?: s.family ?: "Detecting…"),
    )
}

/**
 * The Info tab: the app's version and build, the connected heater, the updater, the licence with third-party notices
 * and links to the repository, changelog and issues.
 */
@Composable
fun InfoScreen(vm: HeaterViewModel, wide: Boolean) {
    val t = LocalHeaterTokens.current
    val snap by vm.snapshot.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text(
            "Info",
            Modifier.padding(bottom = 8.dp),
            style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = 0.sp),
        )
        if (wide) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppPanel()
                    HeaterPanel(snap)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    UpdatePanel(vm, snap)
                    AboutPanel(vm)
                }
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AppPanel()
                HeaterPanel(snap)
                UpdatePanel(vm, snap)
                AboutPanel(vm)
            }
        }
        Column(Modifier.padding(bottom = 72.dp)) {}
    }
}

@Composable
private fun InfoLine(label: String, value: String, tag: String) {
    val t = LocalHeaterTokens.current
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, Modifier.weight(0.38f), style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 14.sp))
        Text(value, Modifier.weight(0.62f).testTag(tag), style = TextStyle(color = t.text, fontFamily = t.fonts.body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp))
    }
}

@Composable
private fun AppPanel() {
    SettingsPanel("This app") {
        InfoLine("App", "Bluetooth Diesel Heater Control", "info_app")
        InfoLine("Version", BuildConfig.VERSION_NAME, "info_version")
        InfoLine("Build", BuildConfig.VERSION_CODE.toString(), "info_build")
        Text("Not affiliated with any heater manufacturer. Brand names are used only to describe compatibility.", Modifier.padding(top = 6.dp).testTag("info_disclaimer"), style = TextStyle(color = LocalHeaterTokens.current.muted, fontFamily = LocalHeaterTokens.current.fonts.body, fontSize = 13.sp))
    }
}

@Composable
private fun HeaterPanel(snap: Snapshot) {
    SettingsPanel("Heater") {
        heaterInfoLines(snap).forEach { (k, v) -> InfoLine(k, v, "info_heater_" + k.lowercase()) }
    }
}

@Composable
private fun UpdatePanel(vm: HeaterViewModel, snap: Snapshot) {
    val t = LocalHeaterTokens.current
    val ctx = LocalContext.current
    val state by vm.updater.state.collectAsState()
    val block = updateBlock(snap)
    val muted = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 13.sp)

    // "Download and install": once the file is downloaded and verified, hand it to Android's installer
    LaunchedEffect(state) {
        if (state is UpdateState.Ready && vm.updater.installWhenReady) {
            vm.updater.installWhenReady = false
            vm.installUpdate(ctx)
        }
    }

    SettingsPanel("Updates") {
        Text("Installed: ${BuildConfig.VERSION_NAME}", Modifier.padding(bottom = 6.dp), style = muted)
        val s = state
        Column(Modifier.testTag("update_status"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (s) {
                UpdateState.Idle -> {}
                UpdateState.Checking -> Text("Checking for updates…", style = muted)
                is UpdateState.UpToDate -> Text("You have the latest version.", style = TextStyle(color = t.ok, fontFamily = t.fonts.body, fontSize = 14.sp))
                is UpdateState.Available -> Available(vm, ctx, s.info, block, "Download and install")
                is UpdateState.Downloading -> {
                    val frac = if (s.total > 0) (s.done.toFloat() / s.total).coerceIn(0f, 1f) else null
                    Text("Downloading ${s.info.version}… ${frac?.let { "${(it * 100).toInt()}%" } ?: megabytes(s.done)}", style = muted)
                    if (frac != null) LinearProgressIndicator({ frac }, Modifier.fillMaxWidth(), color = t.accent, trackColor = t.muted.copy(alpha = 0.3f))
                    else LinearProgressIndicator(Modifier.fillMaxWidth(), color = t.accent, trackColor = t.muted.copy(alpha = 0.3f))
                    TapButton("Cancel", Modifier.fillMaxWidth().testTag("info_cancel"), kind = ActionKind.Burn) { vm.updater.cancel() }
                }
                is UpdateState.Ready -> {
                    Text("Version ${s.info.version} is downloaded and checked: it is signed with this app's own key.", style = TextStyle(color = t.text, fontFamily = t.fonts.body, fontSize = 14.sp))
                    TapButton("Install", Modifier.fillMaxWidth().testTag("info_install"), enabled = block == null) { vm.installUpdate(ctx) }
                    if (block != null) Text(block, Modifier.testTag("info_block"), style = TextStyle(color = t.dangerText, fontFamily = t.fonts.body, fontSize = 13.sp))
                }
                is UpdateState.Failed -> {
                    Text(s.message, Modifier.testTag("info_error"), style = TextStyle(color = t.dangerText, fontFamily = t.fonts.body, fontSize = 14.sp))
                    s.info?.let { Available(vm, ctx, it, block, "Try again", notes = false) }
                }
            }
        }
        TapButton(
            "Check for updates", Modifier.fillMaxWidth().padding(top = 8.dp).testTag("info_check"), kind = ActionKind.Turbo,
            enabled = state !is UpdateState.Checking && state !is UpdateState.Downloading,
        ) { vm.checkForUpdates() }
        if ("-beta." in BuildConfig.VERSION_NAME) {
            Text("Beta installed. Verify heater operation at its physical controller.", color = t.dangerText)
        }
        var confirmBeta by rememberSaveable { mutableStateOf(false) }
        SettingRow("Include beta updates", help = "Off selects Stable. Beta builds may have Bluetooth or control bugs. Switching back waits for a newer stable release.") {
            SettingSwitch(vm.betaUpdates, { enable ->
                if (!vm.updater.busy) {
                    if (enable) confirmBeta = true else vm.changeBetaUpdates(false)
                }
            }, "beta_updates", "Include beta updates")
        }
        if (confirmBeta) AlertDialog(
            onDismissRequest = { confirmBeta = false },
            title = { Text("Include beta updates?") },
            text = { Text("Preview builds may have Bluetooth or control bugs. Verify operation at the heater. Turning this off does not downgrade the app.") },
            confirmButton = { TextButton(onClick = { confirmBeta = false; vm.changeBetaUpdates(true) }) { Text("Enable beta") } },
            dismissButton = { TextButton(onClick = { confirmBeta = false }) { Text("Cancel") } },
        )
        val auto = vm.config.collectAsState().value.bool("update_check")
        SettingRow("Check automatically", help = "Looks on GitHub at most once a day, when the app opens. It never installs by itself.") {
            SettingSwitch(auto, { vm.saveConfig(mapOf("update_check" to kotlinx.serialization.json.JsonPrimitive(it))) }, "app_update_check", "Check for updates automatically")
        }
    }
}

@Composable
private fun Available(vm: HeaterViewModel, ctx: Context, info: ReleaseInfo, block: String?, label: String, notes: Boolean = true) {
    val t = LocalHeaterTokens.current
    Text(
        "Version ${info.version} is available" + if (info.sizeBytes > 0) " (${megabytes(info.sizeBytes)})" else "",
        Modifier.testTag("info_available"),
        style = TextStyle(color = t.accentText, fontFamily = t.fonts.body, fontWeight = FontWeight.Bold, fontSize = 15.sp),
    )
    if (notes && info.notes.isNotBlank()) {
        Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()).testTag("info_notes")) {
            Text(plainNotice(info.notes), style = TextStyle(color = t.text, fontFamily = t.fonts.body, fontSize = 13.sp))
        }
    }
    TapButton(label, Modifier.fillMaxWidth().testTag("info_download"), enabled = block == null) { vm.downloadUpdate(ctx, info) }
    if (block != null) Text(block, Modifier.testTag("info_block"), style = TextStyle(color = t.dangerText, fontFamily = t.fonts.body, fontSize = 13.sp))
}

private fun megabytes(bytes: Long): String = "%.1f MB".format(java.util.Locale.ROOT, bytes / 1_048_576.0)

@Composable
private fun AboutPanel(vm: HeaterViewModel) {
    val t = LocalHeaterTokens.current
    val ctx = LocalContext.current
    var showNotices by rememberSaveable { mutableStateOf(false) }
    SettingsPanel("Licence and links") {
        Text(
            "Free and open source under the MIT licence.", Modifier.padding(bottom = 8.dp).testTag("info_licence"),
            style = TextStyle(color = t.text, fontFamily = t.fonts.body, fontSize = 14.sp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TapButton("Third-party notices", Modifier.fillMaxWidth().testTag("info_notices"), kind = ActionKind.Turbo) { showNotices = true }
            TapButton("Repository", Modifier.fillMaxWidth().testTag("info_repo"), kind = ActionKind.Turbo) { openLink(ctx, vm, REPO_URL) }
            TapButton("Changelog", Modifier.fillMaxWidth().testTag("info_changelog"), kind = ActionKind.Turbo) { openLink(ctx, vm, CHANGELOG_URL) }
            TapButton("Report a problem", Modifier.fillMaxWidth().testTag("info_issues"), kind = ActionKind.Turbo) { openLink(ctx, vm, ISSUES_URL) }
        }
    }
    if (showNotices) NoticesDialog { showNotices = false }
}

/** Open [url] in the browser; the trip out of the app is a system flow, not "leaving". */
private fun openLink(ctx: Context, vm: HeaterViewModel, url: String) {
    HeaterService.expectSystemFlow()
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        HeaterService.cancelSystemFlow()
        vm.message("No app can open links. The address is $url", error = true)
    } catch (e: SecurityException) {
        HeaterService.cancelSystemFlow()
        vm.message("Couldn't open the link: ${e.message ?: "not allowed"}", error = true)
    }
}

private val FontLicences = listOf("OFL-inter.txt" to "Inter")

/** THIRD_PARTY_NOTICES (copied into the assets at build time) and the font licence texts, in one scrollable sheet. */
@Composable
private fun NoticesDialog(onDismiss: () -> Unit) {
    val t = LocalHeaterTokens.current
    val ctx = LocalContext.current
    val text = remember { readNotices(ctx) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Third-party notices") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(text, Modifier.testTag("notices_text"), style = TextStyle(color = t.text, fontFamily = FontFamily.Monospace, fontSize = 11.sp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("notices_close")) { Text("Close") } },
    )
}

/** The notices and font licences are about 16 KB of assets: read them once, here. */
private fun readNotices(ctx: Context): String = try {
    val a = ctx.assets
    buildString {
        append(plainNotice(a.open("THIRD_PARTY_NOTICES.md").use { it.readBytes().toString(Charsets.UTF_8) }))
        for ((file, name) in FontLicences) {
            append("\n\n------------------------------\n$name font licence\n\n")
            append(a.open("licenses/$file").use { it.readBytes().toString(Charsets.UTF_8) }.trim())
        }
    }
} catch (e: java.io.IOException) {
    "The notices could not be read. They are in the repository: $REPO_URL"
}
