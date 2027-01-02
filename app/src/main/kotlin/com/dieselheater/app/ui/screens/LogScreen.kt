package com.dieselheater.app.ui.screens

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.BuildConfig
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.bool
import com.dieselheater.app.ui.components.ActionKind
import com.dieselheater.app.ui.components.Panel
import com.dieselheater.app.ui.components.TapButton
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.core.controller.LogEntry
import com.dieselheater.core.controller.Snapshot
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The export's file name, as Windows: `heater-log-YYYYMMDD-HHMMSS.txt` in [zone]. */
fun logFileName(now: Instant, zone: ZoneId): String =
    "heater-log-" + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT).format(now.atZone(zone)) + ".txt"

/** The most that goes into a share as plain text (an intent extra travels through a size-limited binder call). */
const val MAX_SHARE_CHARS = 100_000

/**
 * [text] for sharing: unchanged when it fits [maxChars], otherwise the header (up to the first blank line, or the first
 * line), a note, and the newest lines that fit. Export saves the whole log.
 */
fun shareText(text: String, maxChars: Int = MAX_SHARE_CHARS): String {
    if (text.length <= maxChars) return text
    val blank = text.indexOf("\n\n")
    val headEnd = if (blank in 0 until 2_000) blank + 2 else text.indexOf('\n').let { if (it < 0) 0 else it + 1 }
    val head = text.substring(0, headEnd) + "(Log shortened to the newest lines for sharing. Use Export for the whole log.)\n"
    val room = (maxChars - head.length).coerceAtLeast(0)
    var tail = text.substring(text.length - room)
    val nl = tail.indexOf('\n')
    if (nl in 0 until tail.length - 1 && text[text.length - room - 1] != '\n') tail = tail.substring(nl + 1)   // start on a whole line
    return head + tail
}

/**
 * Write the diagnostics text (the format of the Windows export: header lines, a blank line, one line per frame) to [uri]
 * with this app's real version and build number. Throws [IOException] when the file cannot be written.
 */
suspend fun writeLogExport(vm: HeaterViewModel, resolver: ContentResolver, uri: Uri) {
    val text = exportText(vm)
    withContext(Dispatchers.IO) {
        val out = resolver.openOutputStream(uri, "wt") ?: throw IOException("the file could not be opened")
        out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }
}

private suspend fun exportText(vm: HeaterViewModel): String = vm.withController {
    it.exportLogText(version = BuildConfig.VERSION_NAME, revision = BuildConfig.VERSION_CODE.toString(), zone = ZoneId.systemDefault())
}

private fun isPoll(e: LogEntry) = e.note == "status request" || e.note == "status"

private const val MAX_ROWS = 1500

const val LOG_OFF_TEXT = "Nothing is being recorded. Turn on \"Keep a log\" to record Bluetooth traffic."

/** True when the settings have the diagnostics log switched off. */
fun logOff(cfg: Map<String, kotlinx.serialization.json.JsonElement>): Boolean = !cfg.bool("diagnostics_log", true)

private fun androidx.compose.foundation.lazy.LazyListState.atBottom(): Boolean {
    val info = layoutInfo
    return info.totalItemsCount == 0 || (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 1
}

/**
 * The Log tab: every frame sent (TX) and received (RX) with its note, live, newest at the bottom (it follows them
 * until you scroll up). Export saves the same text file the Windows app writes, Share sends it as text, Clear empties
 * the list.
 */
@Composable
fun LogScreen(vm: HeaterViewModel, wide: Boolean) {
    val t = LocalHeaterTokens.current
    val log by vm.log.collectAsState()
    val snap by vm.snapshot.collectAsState()
    val off = logOff(vm.config.collectAsState().value)
    var showPolls by rememberSaveable { mutableStateOf(true) }
    var factsOpen by rememberSaveable { mutableStateOf(false) }
    var report by rememberSaveable { mutableStateOf<String?>(null) }
    val shown = remember(log, showPolls) { (if (showPolls) log else log.filterNot(::isPoll)).takeLast(MAX_ROWS) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) vm.exportLog(ctx.contentResolver, uri)       // on the view model's scope: leaving the tab does not cut it short
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.atBottom() }.collect { (scrolling, bottom) -> if (scrolling) follow = bottom }
    }
    LaunchedEffect(shown.size, shown.lastOrNull()?.seq) {
        if (follow && shown.isNotEmpty()) listState.scrollToItem(shown.lastIndex)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Log",
            style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = 0.sp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TapButton("Export", Modifier.weight(1f).testTag("log_export"), kind = ActionKind.Turbo, enabled = !off) {
                com.dieselheater.app.service.HeaterService.expectSystemFlow()
                export.launch(logFileName(Instant.now(), ZoneId.systemDefault()))
            }
            TapButton("Share", Modifier.weight(1f).testTag("log_share"), kind = ActionKind.Turbo, enabled = !off) {
                scope.launch { share(vm, ctx) }
            }
            TapButton("Clear", Modifier.weight(1f).testTag("log_clear"), kind = ActionKind.Burn, enabled = !off) {
                vm.run("clear the log") { c -> c.clearLog(); com.dieselheater.core.controller.CmdResult(true) }
            }
        }
        TapButton("Support report", Modifier.fillMaxWidth().testTag("support_report"), kind = ActionKind.Turbo) {
            scope.launch { report = supportText(vm) }
        }
        report?.let { text -> SupportReportDialog(text, onShare = { shareReport(vm, ctx, text) }, onDismiss = { report = null }) }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Tick("Keep a log", !off, "app_diagnostics_log") { vm.saveConfig(mapOf("diagnostics_log" to kotlinx.serialization.json.JsonPrimitive(off))) }
            Tick("Include status polling", showPolls, "log_polls") { showPolls = !showPolls }
        }
        DiagnosticsFactsPanel(snap, open = factsOpen, onToggle = { factsOpen = !factsOpen })
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(if (off) LOG_OFF_TEXT else "Nothing logged yet. Frames appear here once a heater is connected.", style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 14.sp))
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("log_list"), state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 56.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                items(shown, key = { it.seq }) { LogRow(it, snap.shown) }
            }
        }
    }
}

@Composable
private fun Tick(label: String, on: Boolean, tag: String, onClick: () -> Unit) {
    val t = LocalHeaterTokens.current
    Row(Modifier.heightIn(min = 40.dp).toggleable(on, role = Role.Checkbox) { onClick() }.testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, null, colors = CheckboxDefaults.colors(checkedColor = t.accent, checkmarkColor = t.onAccent, uncheckedColor = t.muted))
        Text(label, Modifier.padding(start = 8.dp), style = TextStyle(color = t.text, fontFamily = t.fonts.body, fontSize = 14.sp))
    }
}

private suspend fun share(vm: HeaterViewModel, ctx: android.content.Context) {
    val text = try {
        shareText(exportText(vm))
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        vm.message("Couldn't prepare the log: ${e.message ?: e.javaClass.simpleName}", error = true)
        return
    }
    send(vm, ctx, text, "Heater log", "the log", "No app is available to share the log with. Use Export instead.")
}

private suspend fun supportText(vm: HeaterViewModel): String? = try {
    vm.withController {
        it.supportReport(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString(),
            "Android ${android.os.Build.VERSION.RELEASE}, ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
    }
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Exception) {
    vm.message("Couldn't make the report: ${e.message ?: e.javaClass.simpleName}", error = true)
    null
}

private fun shareReport(vm: HeaterViewModel, ctx: android.content.Context, text: String) =
    send(vm, ctx, text, "Heater support report", "the report", "No app is available to share the report with.")

/** Shown before it goes anywhere: what is shared is exactly what was read. */
@Composable
internal fun SupportReportDialog(text: String, onShare: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Support report") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Nothing is sent until you share it. Read it first.")
                Text(text, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).testTag("support_text"),
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp))
            }
        },
        confirmButton = { TextButton(onClick = onShare, modifier = Modifier.testTag("support_share")) { Text("Share") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private fun send(vm: HeaterViewModel, ctx: android.content.Context, text: String, subject: String, what: String, noApp: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, subject)
        .putExtra(Intent.EXTRA_TEXT, text)
    com.dieselheater.app.service.HeaterService.expectSystemFlow()
    try {
        ctx.startActivity(Intent.createChooser(send, "Share $what").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        com.dieselheater.app.service.HeaterService.cancelSystemFlow()
        vm.message(noApp, error = true)
    } catch (e: SecurityException) {
        com.dieselheater.app.service.HeaterService.cancelSystemFlow()
        vm.message("Couldn't share $what: ${e.message ?: "not allowed"}", error = true)
    }
}

@Composable
private fun LogRow(e: LogEntry, units: com.dieselheater.core.model.Shown) {
    val t = LocalHeaterTokens.current
    val colour = when (e.dir) {
        "tx" -> t.accentText
        "rx" -> t.ok
        "error" -> t.dangerText
        else -> t.muted
    }
    val mono = FontFamily.Monospace
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                units.stamp(Instant.ofEpochMilli((e.t * 1000).toLong()).atZone(ZoneId.systemDefault()).toLocalTime(), 'm'),
                style = TextStyle(color = t.muted, fontFamily = mono, fontSize = 11.sp),
            )
            Text(
                when (e.dir) { "tx" -> "TX"; "rx" -> "RX"; "error" -> "ERROR"; else -> "INFO" },
                Modifier.width(52.dp).padding(start = 8.dp),
                style = TextStyle(color = colour, fontFamily = mono, fontWeight = FontWeight.Bold, fontSize = 11.sp),
            )
            Text(
                e.note,
                Modifier.weight(1f),
                style = TextStyle(color = if (e.dir == "error") t.dangerText else t.text, fontFamily = mono, fontSize = 11.sp),
            )
        }
        if (e.hex.isNotEmpty()) {
            Text(e.hex, Modifier.padding(start = 2.dp), style = TextStyle(color = colour, fontFamily = mono, fontSize = 10.sp))
        }
    }
}

/** Key-value facts shown in the collapsible Diagnostics facts panel (matches the web diagnostics summary). */
internal fun diagnosticsFacts(snap: Snapshot): List<Pair<String, String>> = buildList {
    val connection = when {
        snap.link == "idle" && snap.scanning -> "Scanning"
        snap.link == "idle" -> "Not connected"
        snap.link == "connecting" -> "Connecting"
        snap.link == "detecting" -> "Identifying protocol"
        snap.link == "connected" -> "Connected"
        snap.link == "reconnecting" -> "Reconnecting"
        else -> snap.link.ifEmpty { "--" }
    }
    add("Connection" to connection)
    add("Device" to (snap.device?.name?.ifEmpty { "(no name)" } ?: "--"))
    add("Address" to (if (snap.demo) "Demo heater" else snap.device?.address?.ifEmpty { "--" } ?: "--"))
    add("Protocol" to (snap.familyLabel ?: snap.family ?: "--"))
    add("Last reading" to (snap.statusAge?.let { "%.1f s ago".format(it) } ?: "--"))
    snap.state?.let { s ->
        add("Phase" to (if (s.phaseRaw != null) "${s.phase} (${s.phaseRaw})" else s.phase))
        add("Fault code" to (s.errorCode?.toString() ?: "--"))
        for ((k, v) in s.info) add(k to v)
    }
}

@Composable
private fun DiagnosticsFactsPanel(snap: Snapshot, open: Boolean, onToggle: () -> Unit) {
    val t = LocalHeaterTokens.current
    val facts = remember(snap) { diagnosticsFacts(snap) }
    Panel(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 40.dp)
                .clickable(role = Role.Button, onClick = onToggle)
                .testTag("diagnostics_facts_toggle"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "Diagnostics facts",
                style = TextStyle(
                    color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold,
                    fontSize = 14.sp, letterSpacing = 0.sp,
                ),
            )
            Text(if (open) "Hide" else "Show", style = TextStyle(color = t.accentText, fontFamily = t.fonts.body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp))
        }
        if (open) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                facts.forEach { (k, v) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(k, Modifier.padding(end = 12.dp), style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp))
                        Text(v, style = TextStyle(color = t.text, fontFamily = FontFamily.Monospace, fontSize = 12.sp))
                    }
                }
            }
        }
    }
}
