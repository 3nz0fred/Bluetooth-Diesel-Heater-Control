package com.dieselheater.app.ui.screens

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.isSystemInDarkTheme
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.dieselheater.app.BuildConfig
import com.dieselheater.app.service.BatteryExemption
import com.dieselheater.app.service.makerSteps
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.bool
import com.dieselheater.app.ui.components.ActionKind
import com.dieselheater.app.ui.components.ColourMath
import com.dieselheater.app.ui.components.ColourPicker
import com.dieselheater.app.ui.components.TapButton
import com.dieselheater.app.ui.int
import com.dieselheater.app.ui.launchSafely
import com.dieselheater.app.ui.appRows
import com.dieselheater.app.ui.live
import com.dieselheater.app.ui.pinProblem
import com.dieselheater.app.ui.settingText
import com.dieselheater.app.ui.makerIntent
import com.dieselheater.app.ui.string
import com.dieselheater.core.alerts.NOTIFY_ALERTS
import com.dieselheater.core.alerts.NOTIFY_FAULTS
import com.dieselheater.core.alerts.NOTIFY_FUEL
import com.dieselheater.core.alerts.NOTIFY_LINK
import com.dieselheater.core.alerts.NOTIFY_PROGRAMME
import com.dieselheater.core.alerts.NOTIFY_STATUS
import com.dieselheater.core.hints.HINTS_DISMISSED_KEY
import com.dieselheater.app.ui.theme.HeaterPalettes
import com.dieselheater.app.ui.theme.HeaterTokens
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.app.ui.theme.lookOf
import com.dieselheater.app.ui.theme.parseHexColor
import com.dieselheater.core.looks.Looks
import com.dieselheater.core.controller.CmdResult
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.model.SettingSpec
import com.dieselheater.core.model.Shown
import com.dieselheater.app.ui.choiceText
import com.dieselheater.core.usage.UsageSnapshot
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * The Settings tab: the heater's own settings (from what the heater says it has), then this app's: appearance (light or
 * dark, colour theme, panels, calm mode), connection, programmes, fuel, battery and the advanced details.
 * Everything is saved at once (through the view model, never on the main thread); a change the heater has to confirm
 * shows "Saving" until its status carries the value.
 */
@Composable
fun SettingsScreen(vm: HeaterViewModel, wide: Boolean) {
    val t = LocalHeaterTokens.current
    val snap by vm.snapshot.collectAsState()
    val cfg by vm.config.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text(
            "Settings",
            Modifier.padding(bottom = 8.dp),
            style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 20.sp),
        )
        if (wide) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HeaterSettings(vm, snap)
                    HeaterTimersCard(vm, snap)
                    SceneCard(vm, snap)
                    AppearanceSettings(vm, cfg)
                    if (appRows(snap).programmes) ProgrammeSettings(vm, cfg)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ConnectionSettings(vm, cfg, snap)
                    NotificationSettings(vm, cfg)
                    FuelSettings(vm, snap, cfg)
                    BatterySettings()
                    AdvancedSettings(vm, cfg, snap)
                    About()
                }
            }
        } else {
            SettingsCards(vm, snap)
        }
    }
}

/** The cards of a phone, one below the other. */
@Composable
internal fun SettingsCards(vm: HeaterViewModel, snap: Snapshot) {
    val cfg by vm.config.collectAsState()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HeaterSettings(vm, snap)
        HeaterTimersCard(vm, snap)
        SceneCard(vm, snap)
        AppearanceSettings(vm, cfg)
        ConnectionSettings(vm, cfg, snap)
        NotificationSettings(vm, cfg)
        if (appRows(snap).programmes) ProgrammeSettings(vm, cfg)
        FuelSettings(vm, snap, cfg)
        BatterySettings()
        AdvancedSettings(vm, cfg, snap)
        About()
    }
}

private fun Map<String, JsonElement>.double(key: String, default: Double): Double =
    (this[key] as? JsonPrimitive)?.doubleOrNull ?: default

// ------------------------------------------------------------------------------------------------ the heater's settings

@Composable
private fun HeaterSettings(vm: HeaterViewModel, snap: Snapshot) {
    val caps = snap.caps
    val state = snap.state
    SettingsPanel("Heater") {
        val (installer, specs) = caps?.settings?.filter { it.key != "tank_volume" }.orEmpty().partition { it.group == "installer" }
        val locked = snap.controlsLocked != null
        val none = specs.isEmpty() && installer.isEmpty() && (locked || caps?.pinChange.isNullOrEmpty() && caps?.factoryReset != true)
        when {
            caps == null || state == null || snap.link != "connected" -> Note("Connect to a heater to change its settings.")
            snap.stopOnly != null -> Note(snap.stopOnly!!)
            none -> Note("This heater has no settings to change over Bluetooth.")
            else -> {
                specs.forEach { spec -> HeaterSettingRow(vm, snap.shown, spec, state.settings[spec.key], snap.live) }
                if (!locked && caps.pinChange.isNotEmpty()) PinRow(vm, caps.pinChange, snap.live)
                if (!locked && caps.factoryReset) ResetRow(vm, snap.live)
                if (installer.isNotEmpty()) InstallerSettings { installer.forEach { HeaterSettingRow(vm, snap.shown, it, state.settings[it.key], snap.live) } }
            }
        }
    }
}

private val OwnUnits = setOf("temp_unit", "altitude_unit")

@Composable
private fun PinRow(vm: HeaterViewModel, how: String, live: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    SettingRow("Heater PIN", help = "Gives the heater a new PIN. Phones and other apps will need it too.") {
        TapButton("Change PIN", Modifier.width(120.dp).testTag("change_pin"), enabled = live, kind = ActionKind.Turbo) { open = true }
    }
    if (open) PinDialog(vm, how) { open = false }
}

@Composable
private fun PinDialog(vm: HeaterViewModel, how: String, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var asking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val field: @Composable (String, String, String, (String) -> Unit) -> Unit = { value, label, tag, change ->
        OutlinedTextField(
            value, { change(it.filter { c -> c in '0'..'9' }.take(4)) }, Modifier.fillMaxWidth().testTag(tag), label = { Text(label) },
            singleLine = true, enabled = !asking,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        )
    }
    AlertDialog(
        onDismissRequest = { if (!asking) onClose() },
        title = { Text("Change the heater's PIN") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(how)
                field(pin, "New PIN, 4 digits", "pin_new") { pin = it }
                field(again, "The same again", "pin_again") { again = it }
                (if (asking) "Asking the heater…" else problem)?.let { Text(it, Modifier.testTag("pin_problem")) }
            }
        },
        confirmButton = {
            TextButton({
                problem = pinProblem(pin, again)
                if (problem == null) scope.launch {
                    asking = true
                    problem = vm.changePinNow(pin)
                    asking = false
                    if (problem == null) onClose()
                }
            }, Modifier.testTag("pin_send"), enabled = !asking) { Text("Change PIN") }
        },
        dismissButton = { TextButton(onClose, enabled = !asking) { Text("Cancel") } },
    )
}

@Composable
private fun ResetRow(vm: HeaterViewModel, live: Boolean) {
    var ask by rememberSaveable { mutableStateOf(false) }
    SettingRow("Factory reset", help = "Puts every setting of the heater back, the PIN included.") {
        TapButton("Reset", Modifier.width(96.dp).testTag("factory_reset"), enabled = live, kind = ActionKind.Burn) { ask = true }
    }
    if (ask) AskFirst(
        "Reset the heater?",
        "All its settings and timers go back to how it left the factory, and its PIN to 1234. This can't be undone.",
        "Reset the heater", onNo = { ask = false },
    ) { ask = false; vm.factoryReset() }
}

@Composable
private fun AskFirst(title: String, text: String, yes: String, onNo: () -> Unit, onYes: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNo, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(onYes, Modifier.testTag("ask_yes")) { Text(yes) } },
        dismissButton = { TextButton(onNo) { Text("Cancel") } },
    )
}

/** Values that must match the parts fitted: out of the way until asked for. */
@Composable
private fun InstallerSettings(rows: @Composable () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    TapButton(if (open) "Hide installer settings" else "Installer settings", Modifier.fillMaxWidth().testTag("installer_settings"), kind = ActionKind.Turbo) { open = !open }
    if (!open) return
    Note("These set up the burner for the parts fitted. A wrong value can overheat the heater or fill it with fuel. Note each value before you change it.")
    rows()
}

@Composable
private fun HeaterSettingRow(vm: HeaterViewModel, shown: Shown, spec: SettingSpec, current: Int?, live: Boolean) {
    val pend = vm.pendingFor("set:${spec.key}")
    val value = (pend?.value as? Int) ?: current
    val label = shown.label(spec).replace(" to PC", " to phone")
    val help = spec.help.ifEmpty { if (spec.experimental) "Not confirmed on every heater model." else if (spec.key in OwnUnits) "What the heater itself uses. Units, under This app, sets what this app shows." else null }
    // the timer starts the heater by itself: its help is the warning, shown as one
    val warn = spec.key == "timer_enabled"
    fun now(v: Int) = when {
        spec.kind != "action" -> vm.setHeaterSetting(spec.key, v, label)
        spec.key == "sync_clock" -> vm.run("sync the clock", "Heater clock set to this phone's time.") { it.setSetting(spec.key, 0) }
        else -> vm.run("do that", "$label: sent to the heater.") { it.setSetting(spec.key, 0) }
    }
    var ask by rememberSaveable(spec.key) { mutableStateOf<Int?>(null) }
    fun send(v: Int) = if (spec.confirm.isEmpty()) now(v) else ask = v
    ask?.let { v -> AskFirst(label, spec.confirm, spec.button.ifEmpty { "Change it" }, onNo = { ask = null }) { ask = null; now(v) } }
    SettingRow(label, help = help, experimental = spec.experimental, warn = warn, saving = pend != null) {
        when (spec.kind) {
            "choice" -> {
                var open by rememberSaveable(spec.key) { mutableStateOf(false) }
                val options = spec.options.orEmpty().map { (v, name) -> v to shown.text(name) }
                ValueButton(choiceText(spec, value, shown) + if (pend != null) " …" else "", "setting_${spec.key}", live) { open = true }
                if (open) ChoiceSheet(label, options, value, onPick = { open = false; send(it) }, onDismiss = { open = false })
            }
            "bool" -> SettingSwitch((value ?: 0) != 0, { send(if (it) 1 else 0) }, "setting_${spec.key}", label, enabled = live)
            "int" -> {
                val lo = spec.min ?: -9999
                val hi = spec.max ?: 9999
                fun bump(d: Int) {
                    val base = value ?: 0.coerceIn(lo, hi)
                    val next = (base + d * spec.step).coerceIn(lo, hi)
                    if (next != value) send(next)
                }
                Stepper(
                    settingText(spec, value, shown), { bump(-1) }, { bump(1) }, "setting_${spec.key}", label.lowercase(),
                    canMinus = live && (value == null || value > lo), canPlus = live && (value == null || value < hi),
                )
            }
            "time" -> {
                var open by rememberSaveable(spec.key) { mutableStateOf(false) }
                ValueButton(value?.let(shown::time) ?: "--:--", "setting_${spec.key}", live) { open = true }
                if (open) TimeDialog(label, value ?: 0, shown.clock12h, onPick = { open = false; send(it) }, onDismiss = { open = false })
            }
            "action" -> TapButton(spec.button.ifEmpty { "Sync now" }, Modifier.width(110.dp).testTag("setting_${spec.key}"), enabled = live, kind = ActionKind.Turbo) { send(0) }
            else -> Text("Not supported", style = TextStyle(color = LocalHeaterTokens.current.muted, fontSize = 12.sp))
        }
    }
}

@Composable
internal fun ValueButton(text: String, tag: String, enabled: Boolean, onClick: () -> Unit) {
    val t = LocalHeaterTokens.current
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.heightIn(min = 44.dp).clip(shape).border(1.dp, t.line, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp).semantics(mergeDescendants = true) {}.testTag(tag),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text, style = TextStyle(color = if (enabled) t.text else t.muted, fontFamily = t.fonts.body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp))
        Text("▾", style = TextStyle(color = t.muted, fontSize = 12.sp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChoiceSheet(title: String, options: List<Pair<Int, String>>, selected: Int?, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val t = LocalHeaterTokens.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.padding(horizontal = 16.dp).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 18.sp))
            options.forEach { (v, label) ->
                TapButton(label, Modifier.fillMaxWidth().testTag("option_$v"), kind = if (v == selected) ActionKind.Main else ActionKind.Turbo) { onPick(v) }
            }
            TapButton("Cancel", Modifier.fillMaxWidth(), kind = ActionKind.Burn) { onDismiss() }
        }
    }
}

/** A time of day in minutes since midnight (the heater's own clock). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeDialog(title: String, minutes: Int, clock12h: Boolean, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val state = rememberTimePickerState((minutes / 60) % 24, minutes % 60, is24Hour = !clock12h)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimePicker(state) },
        confirmButton = { TextButton({ onPick(state.hour * 60 + state.minute) }) { Text("Set") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

// ------------------------------------------------------------------------------------------------ appearance

private val Modes = listOf("system" to "System", "light" to "Light", "dark" to "Dark", "black" to "Black")
private val Surfaces = listOf("glass" to "Glass", "flat" to "Flat")

/** The look: light or dark, a colour theme on top of it, and how the panels are drawn. Every combination is kept readable by [Looks]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceSettings(vm: HeaterViewModel, cfg: Map<String, JsonElement>) {
    val t = LocalHeaterTokens.current
    val mode = cfg.string("look_mode", "dark")
    val colour = cfg.string("look_colour", "ember")
    val surface = cfg.string("look_surface", "glass")
    val custom = vm.lookPreview ?: parseHexColor(cfg.string("look_custom", "#ff8a3d"), Color(0xFFFF8A3D))
    val systemDark = isSystemInDarkTheme()
    DisposableEffect(Unit) { onDispose { vm.discardLookPreview() } }
    SettingsPanel("Appearance") {
        ChoiceChips(Modes, mode, "look_mode_") { vm.saveConfig(mapOf("look_mode" to JsonPrimitive(it))) }
        FlowRow(
            Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            (Looks.THEMES.map { it.key to it.name } + ("custom" to "Custom")).forEach { (key, name) ->
                val p = remember(key, mode, surface, systemDark, if (key == "custom") custom else null) {
                    HeaterPalettes.of(lookOf(mode, key, surface, ColourMath.toHex(custom), systemDark))
                }
                ColourTile(name, p, key == colour, "look_colour_$key") { vm.saveConfig(mapOf("look_colour" to JsonPrimitive(key))) }
            }
        }
        if (colour == "custom") ColourPicker(custom, vm::previewLook, vm::saveLook, Modifier.padding(bottom = 8.dp))
        TapButton("Surprise me", Modifier.fillMaxWidth().padding(bottom = 10.dp).testTag("look_surprise"), kind = ActionKind.Burn) {
            vm.saveLook(parseHexColor(Looks.hex(Looks.random(Math::random)), t.accent))
        }
        ChoiceChips(Surfaces, surface, "look_surface_") { vm.saveConfig(mapOf("look_surface" to JsonPrimitive(it))) }
        val readings = remember(t) { Looks.check(t.palette) }
        val low = readings.filter { it.ratio < it.need }
        Note(
            if (low.isEmpty()) "Easy to read. Text contrast is at least %.1f:1 in this look.".format(java.util.Locale.ROOT, Math.floor(readings.first().ratio * 10) / 10)
            else "Hard to read: " + low.joinToString { it.label.lowercase() },
        )
        SettingRow("Calm mode", help = "The classic dial with a still drawing of the heater. Nothing moves, and it uses the least power.") {
            SettingSwitch(cfg.bool("calm_visuals"), { vm.saveConfig(mapOf("calm_visuals" to JsonPrimitive(it))) }, "calm_switch", "Calm mode")
        }
    }
}

/** A colour theme, shown in its own colours for the current mode. */
@Composable
private fun ColourTile(name: String, p: HeaterTokens, selected: Boolean, tag: String, onClick: () -> Unit) {
    val t = LocalHeaterTokens.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.width(76.dp).clip(shape).border(if (selected) 2.dp else 1.dp, if (selected) t.accentText else t.line, shape)
            .clickable(role = Role.RadioButton, onClick = onClick).testTag(tag)
            .semantics(mergeDescendants = true) { this.selected = selected }.padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.fillMaxWidth().height(38.dp).clip(RoundedCornerShape(8.dp))) {
            drawRect(Brush.linearGradient(listOf(p.glow, p.bg)))
            drawRoundRect(p.raised, Offset(size.width * 0.12f, size.height * 0.52f), Size(size.width * 0.76f, size.height * 0.3f), CornerRadius(6f, 6f))
            drawCircle(p.accent, size.height * 0.17f, Offset(size.width * 0.3f, size.height * 0.28f))
            drawCircle(p.accent2, size.height * 0.1f, Offset(size.width * 0.6f, size.height * 0.28f))
        }
        Text(
            name, Modifier.padding(top = 4.dp, bottom = 2.dp), maxLines = 1,
            style = TextStyle(color = t.text, fontFamily = t.fonts.body, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, fontSize = 11.sp, letterSpacing = (-0.2).sp),
        )
    }
}

// ------------------------------------------------------------------------------------------------ connection and programmes

const val LEAVE_FINISH_HELP = "A shutdown, or a turbo with no end time, is finished first. A timed turbo or burn-off is not: the heater stays at full power until you open the app again, even if the time has run out."
const val LEAVE_DISCONNECT_WARNING = "The heater keeps running at its current level — for example full power during turbo — until you open the app again; then the app finishes the programme."

@Composable
private fun ConnectionSettings(vm: HeaterViewModel, cfg: Map<String, JsonElement>, snap: Snapshot) {
    val poll = cfg.double("poll_interval_s", 1.0)
    val rows = appRows(snap)
    SettingsPanel("This app") {
        SettingRow("Units", help = "For everything this app shows. The heater keeps its own.", stacked = true) {
            ChoiceChips(listOf("" to "Same as the heater", "metric" to "Metric (°C, m, litres)", "imperial" to "Imperial (°F, ft, UK gal)", "us" to "US (°F, ft, US gal)"),
                cfg.string("units"), "units_") { vm.saveConfig(mapOf("units" to JsonPrimitive(it))) }
        }
        SettingRow("Clock", help = "How this app shows times. Timers start at the same moment either way.", stacked = true) {
            ChoiceChips(listOf(false to "24-hour (13:05)", true to "12-hour (1:05 PM)"), cfg.bool("clock_12h"), "clock_") {
                vm.saveConfig(mapOf("clock_12h" to JsonPrimitive(it)))
            }
        }
        SettingRow("Reconnect on launch", help = "Connects to the last heater when the app opens.") {
            SettingSwitch(cfg.bool("auto_connect"), { vm.saveConfig(mapOf("auto_connect" to JsonPrimitive(it))) }, "app_auto_connect", "Reconnect on launch")
        }
        if (rows.clockSync) SettingRow("Sync heater clock automatically", help = "Sets the heater's clock from this phone on connecting and every hour, so its timer starts on time.") {
            SettingSwitch(cfg.bool("auto_sync_clock"), { vm.saveConfig(mapOf("auto_sync_clock" to JsonPrimitive(it))) }, "app_auto_sync_clock", "Sync heater clock automatically")
        }
        val stay = cfg.bool("background_connection", true)
        SettingRow(
            "Stay connected in the background",
            help = if (stay) "Keeps the heater connected, with a notification, when you leave the app."
            else "When you leave the app, or the screen turns off, the heater is disconnected and the notification goes, so other apps can use it. Opening the app connects again.",
        ) {
            SettingSwitch(stay, { vm.saveConfig(mapOf("background_connection" to JsonPrimitive(it))) }, "app_background", "Stay connected in the background")
        }
        val keepLog = cfg.bool("diagnostics_log", true)
        SettingRow(
            "Keep a diagnostics log",
            help = if (keepLog) "Records Bluetooth frames and events for the Log tab, to help find problems. Alerts, history and programmes don't depend on it."
            else "Nothing is recorded or kept, and the log is cleared. Alerts, history and programmes still work.",
        ) {
            SettingSwitch(keepLog, { vm.saveConfig(mapOf("diagnostics_log" to JsonPrimitive(it))) }, "app_diagnostics_log", "Keep a diagnostics log")
        }
        val autoUpdate = cfg.bool("update_check")
        SettingRow(
            "Check for updates automatically",
            help = if (autoUpdate) "Looks on GitHub for a newer version, at most once a day, when the app opens. It never installs by itself."
            else "Off: the app only looks for updates when you tap Check for updates on the Info tab.",
        ) {
            SettingSwitch(autoUpdate, { vm.saveConfig(mapOf("update_check" to JsonPrimitive(it))) }, "app_update_check", "Check for updates automatically")
        }
        if (!stay) {
            val mode = cfg.string("background_leave_mode", "finish")
            SettingRow(
                "If a programme is running when you leave", stacked = true,
                help = if (mode == "disconnect") LEAVE_DISCONNECT_WARNING else LEAVE_FINISH_HELP,
                warn = mode == "disconnect",
            ) {
                ChoiceChips(
                    listOf("finish" to "Finish it first", "disconnect" to "Disconnect at once"),
                    if (mode == "disconnect") "disconnect" else "finish",
                    "leave_",
                ) { vm.saveConfig(mapOf("background_leave_mode" to JsonPrimitive(it))) }
            }
        }
        SettingRow("Refresh every", help = "How often the app asks the heater for new readings.", stacked = true) {
            ChoiceChips(
                listOf(0.5 to "0.5 s", 1.0 to "1 s", 2.0 to "2 s", 5.0 to "5 s"),
                listOf(0.5, 1.0, 2.0, 5.0).firstOrNull { Math.abs(it - poll) < 1e-6 },
                "poll_",
            ) { vm.saveConfig(mapOf("poll_interval_s" to JsonPrimitive(it))) }
        }
        if (rows.fanOnly) SettingRow(
            "Try fan-only on this heater", experimental = true,
            help = "Adds Fan only to the heating modes. Not every board supports it; the app tells you if yours doesn't switch.",
        ) {
            SettingSwitch(cfg.bool("fan_only_opt_in"), { vm.saveConfig(mapOf("fan_only_opt_in" to JsonPrimitive(it))) }, "app_fan_only", "Try fan-only")
        }
        SettingRow(
            "Reset hints", stacked = true,
            help = "Some explanations appear only once, with a \"Don't show this again\" button. This shows every one you dismissed again.",
        ) {
            TapButton("Reset hints", Modifier.fillMaxWidth().testTag("reset_hints"), enabled = cfg.string(HINTS_DISMISSED_KEY).isNotBlank(), kind = ActionKind.Turbo) { vm.resetHints() }
        }
    }
}

private data class NotifyCategory(val key: String, val title: String, val help: String)

private val NOTIFY_CATEGORIES = listOf(
    NotifyCategory(NOTIFY_LINK, "Connection lost or restored", "Lost the heater during a programme, an ending sent after you were back in range, a programme resumed after the app was closed."),
    NotifyCategory(NOTIFY_FAULTS, "Heater faults and low voltage", "The heater reports a fault, or the supply voltage is low."),
    NotifyCategory(NOTIFY_FUEL, "Low fuel", "The tank estimate is down to your low-fuel level."),
    NotifyCategory(NOTIFY_PROGRAMME, "Programme finished or failed", "A turbo, burn-off or shutdown finished, or could not put the heater back."),
)

const val STATUS_NOTIFICATION_HELP_ON = "The notification shown while the app is connected, with the Stop and Disconnect buttons."
const val STATUS_NOTIFICATION_HELP_OFF =
    "Android requires a notification while the app runs a programme or stays connected in the background, so it can't be removed. It is now minimal and silent: collapsed, with no sound or status-bar icon."

@Composable
private fun NotificationSettings(vm: HeaterViewModel, cfg: Map<String, JsonElement>) {
    val t = LocalHeaterTokens.current
    val ctx = LocalContext.current
    val master = cfg.bool(NOTIFY_ALERTS, true)
    SettingsPanel("Notifications") {
        SettingRow(
            "Show notifications",
            help = if (master) "Alerts appear as notifications, and as a message in the app while it is open. Choose which below."
            else "Off: the alerts below stay quiet. The always-on safety alerts still show.",
        ) {
            SettingSwitch(master, { vm.saveConfig(mapOf(NOTIFY_ALERTS to JsonPrimitive(it))) }, "notify_master", "Show notifications")
        }
        for (c in NOTIFY_CATEGORIES) {
            SettingRow(c.title, help = c.help) {
                SettingSwitch(cfg.bool(c.key, true), { vm.saveConfig(mapOf(c.key to JsonPrimitive(it))) }, "notify_${c.key.removePrefix("notify_")}", c.title, enabled = master)
            }
        }
        SettingRow("Carbon monoxide high", help = "Always on: carbon monoxide can be dangerous.") { AlwaysOn(t, "notify_always_co") }
        SettingRow("Emergency stop confirmed or not confirmed", help = "Always on: you need to know whether the heater really stopped.") { AlwaysOn(t, "notify_always_emergency") }
        val status = cfg.bool(NOTIFY_STATUS, true)
        SettingRow("Status notification", help = if (status) STATUS_NOTIFICATION_HELP_ON else STATUS_NOTIFICATION_HELP_OFF) {
            SettingSwitch(status, { vm.saveConfig(mapOf(NOTIFY_STATUS to JsonPrimitive(it))) }, "notify_status", "Status notification")
        }
        TapButton("Open Android notification settings", Modifier.fillMaxWidth().padding(top = 4.dp).testTag("notify_open_system"), kind = ActionKind.Turbo) {
            val details = BatteryExemption.appDetailsIntent(ctx)
            val intent = android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
            launchSafely(ctx, intent, details)        // marks the system screen as expected, so it isn't taken for leaving the app
        }
    }
}

@Composable
private fun AlwaysOn(t: HeaterTokens, tag: String) {
    Text(
        "Always on", Modifier.testTag(tag),
        style = TextStyle(color = t.ok, fontFamily = t.fonts.body, fontWeight = FontWeight.Bold, fontSize = 13.sp),
    )
}

@Composable
private fun ProgrammeSettings(vm: HeaterViewModel, cfg: Map<String, JsonElement>) {
    val minutes = cfg.int("burn_off_minutes", 10)
    val turbo = cfg.int("turbo_minutes", 30)
    SettingsPanel("Programmes") {
        Note("Burn-off runs the heater at full power to clear soot. Keep the app open while it runs: if Android stops the app, it puts the heater back to your setting (or stops it, for a shutdown) when it returns.")
        SettingRow("Burn-off length (1–60 min)") {
            Stepper(
                "$minutes min",
                { vm.saveConfig(mapOf("burn_off_minutes" to JsonPrimitive(minutes - 1))) },
                { vm.saveConfig(mapOf("burn_off_minutes" to JsonPrimitive(minutes + 1))) },
                "burn_minutes", "the burn-off length", canMinus = minutes > 1, canPlus = minutes < 60,
            )
        }
        SettingRow("Custom burn-off minutes", help = "Enter 1 to 60 minutes directly.", stacked = true) {
            CommitField("$minutes", "Burn-off minutes (1–60)", "burn_custom_field") { s ->
                val v = parseNumber(s)?.toInt()
                if (v == null || v !in 1..60) vm.message("Burn-off length must be between 1 and 60 minutes.", error = true)
                else vm.saveConfig(mapOf("burn_off_minutes" to JsonPrimitive(v)))
            }
        }
        SettingRow("Burn off after each start", help = "Once the heater is fully lit, full power for the set time, then back to your setting.") {
            SettingSwitch(cfg.bool("burn_off_on_start"), { vm.saveConfig(mapOf("burn_off_on_start" to JsonPrimitive(it))) }, "burn_on_start", "Burn off after each start")
        }
        SettingRow("Burn off before each stop", help = "Stop runs full power for the set time first, then shuts down. \"Stop now\" skips it.") {
            SettingSwitch(cfg.bool("burn_off_on_stop"), { vm.saveConfig(mapOf("burn_off_on_stop" to JsonPrimitive(it))) }, "burn_on_stop", "Burn off before each stop")
        }
        SettingRow("Turbo runs for", help = "Then the heater goes back to your previous setting.", stacked = true) {
            ChoiceChips(
                listOf(15 to "15 min", 30 to "30 min", 60 to "1 hour", 0 to "Until changed"),
                turbo.takeIf { it in listOf(15, 30, 60, 0) },
                "turbo_",
            ) { vm.saveConfig(mapOf("turbo_minutes" to JsonPrimitive(it))) }
            CommitField(if (turbo > 0) "$turbo" else "", "Custom turbo minutes (1–240)", "turbo_custom_field", Modifier.padding(top = 6.dp)) { s ->
                val v = parseNumber(s)?.toInt()
                if (v == null || v !in 1..240) vm.message("Turbo duration must be between 1 and 240 minutes.", error = true)
                else vm.saveConfig(mapOf("turbo_minutes" to JsonPrimitive(v)))
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ fuel

@Composable
private fun FuelSettings(vm: HeaterViewModel, snap: Snapshot, cfg: Map<String, JsonElement>) {
    val t = LocalHeaterTokens.current
    val u = snap.usage
    val units = snap.shown
    val word = units.volumeWord
    val tracking = cfg.bool("track_fuel_soot", true)
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    SettingsPanel("Fuel and run time") {
        SettingRow(
            "Track fuel and soot",
            help = "Off: the tank stays full and the burner clean, nothing is estimated and there are no low fuel warnings. Your saved figures are kept for when you turn it back on.",
        ) {
            SettingSwitch(tracking, { vm.saveConfig(mapOf("track_fuel_soot" to JsonPrimitive(it))) }, "track_switch", "Track fuel and soot")
        }
        if (tracking) {
            SettingRow("Show fuel on the heater picture", help = "The estimated fuel left, beside the tank.") {
                SettingSwitch(cfg.bool("label_fuel", true), { vm.saveConfig(mapOf("label_fuel" to JsonPrimitive(it))) }, "label_fuel_switch", "Show fuel on the heater picture")
            }
            SettingRow("Show soot on the heater picture", help = "The estimated soot build-up, beside the burner.") {
                SettingSwitch(cfg.bool("label_soot", true), { vm.saveConfig(mapOf("label_soot" to JsonPrimitive(it))) }, "label_soot_switch", "Show soot on the heater picture")
            }
        }
        if (u == null) {
            Note("Connect to a heater to track its fuel and run time.")
        } else {
            if (tracking) {
                Text(
                    "${units.volume(u.fuelLeftL)} left  ·  ${Math.round(u.fuelPct)} % of ${units.size(u.tankL)}",
                    Modifier.padding(top = 2.dp),
                    style = TextStyle(color = if (u.low) t.dangerText else t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 15.sp),
                )
                Note(
                    "Counted from heat output while the app is connected." +
                        (if (Math.abs(u.factor - 1) > 0.01) " Calibrated by ${Math.round(u.factor * 100)} % from your refills." else ""),
                )
                RefillRow(vm, units)
                SettingRow("Set fuel left", help = "Correct the estimate after looking in the tank, in $word.", stacked = true) {
                    CommitField(units.sizeNumber(u.fuelLeftL), "${word.replaceFirstChar(Char::uppercase)} in the tank", "fuel_left_field") { s ->
                        val v = parseNumber(s)
                        if (v == null || v < 0) vm.message("Fuel left must be a number of $word.", error = true)
                        else vm.run("set the fuel left", "Fuel left set to ${units.volume(minOf(units.fromVolume(v), u.tankL))}.") { it.setFuelLeft(units.fromVolume(v)) }
                    }
                }
            }
            val (least, most) = units.limits(0.5, 200.0).let { (a, b) -> units.sizeNumber(units.fromVolume(a)) to units.sizeNumber(units.fromVolume(b)) }
            SettingRow("Tank size", help = "Choose a preset or enter any custom capacity from $least to $most ${units.volumeName}. Syncs with the heater when supported.", stacked = true) {
                ChoiceChips(
                    listOf(5.0, 10.0, 15.0, 20.0, 25.0, 30.0, 40.0, 50.0).map { it to units.size(it) },
                    listOf(5.0, 10.0, 15.0, 20.0, 25.0, 30.0, 40.0, 50.0).firstOrNull { Math.abs(it - u.tankL) < 0.05 },
                    "tank_preset_",
                ) { vm.setTank(it) }
                CommitField(units.sizeNumber(u.tankL), "Custom tank size ($least–$most ${units.volumeName})", "tank_field", Modifier.padding(top = 6.dp)) { s ->
                    val v = parseNumber(s)?.let(units::fromVolume)
                    if (v == null || v < 0.5 || v > 200.0) vm.message("Tank size must be between $least and $most $word.", error = true)
                    else vm.setTank(v)
                }
            }
            SettingRow("Fuel type", help = "Adjusts runtime estimate, fuel weight, and soot profile.", stacked = true) {
                ChoiceChips(
                    listOf(
                        "diesel" to "Diesel",
                        "red_diesel" to "Red Diesel",
                        "winter_diesel" to "Winter",
                        "kerosene" to "Kerosene",
                        "hvo" to "HVO",
                    ),
                    u.fuelType,
                    "fuel_type_",
                ) { vm.setFuelType(it) }
            }
            if (tracking) {
                SettingRow("Soot buildup (estimate)", help = "${Math.round(u.sootPct)} % · " + if (u.sootDue) "burn-off due" else "chamber & glow screen") {
                    TapButton("Cleaned", Modifier.width(96.dp).testTag("reset_soot"), kind = ActionKind.Turbo) { vm.resetSoot() }
                }
                SettingRow("Fuel use ($word per hour)", help = "At level 1 and at the highest level. Typical 8 kW heater: ${units.rateNumber(0.16)} to ${units.rateNumber(0.52)}.", stacked = true) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        fun save(lo: Double?, hi: Double?) {
                            if (lo == null || hi == null || lo <= 0 || hi <= 0) vm.message("Fuel use must be numbers of $word per hour.", error = true)
                            else vm.run("set the fuel use") { it.setRates(lo, hi) }
                        }
                        CommitField(units.rateNumber(u.lphMin), "Level 1", "lph_min_field", Modifier.weight(1f)) { save(parseNumber(it)?.let(units::fromVolume), u.lphMax) }
                        CommitField(units.rateNumber(u.lphMax), "Level 10", "lph_max_field", Modifier.weight(1f)) { save(u.lphMin, parseNumber(it)?.let(units::fromVolume)) }
                    }
                }
            }
        }
        if (tracking) SettingRow("Low fuel warning at", stacked = true) {
            val low = cfg.int("low_fuel_pct", 15)
            ChoiceChips(listOf(10 to "10 %", 15 to "15 %", 20 to "20 %", 25 to "25 %"), low.takeIf { it in listOf(10, 15, 20, 25) }, "low_fuel_") {
                vm.saveConfig(mapOf("low_fuel_pct" to JsonPrimitive(it)))
            }
        }
        if (u != null) {
            SettingRow("Total heating time", help = "%.1f hours on this heater".format(java.util.Locale.ROOT, u.totalRunS / 3600.0)) {
                TapButton("Reset", Modifier.width(96.dp).testTag("reset_run_total"), kind = ActionKind.Burn) { confirmReset = true }
            }
        }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset the total heating time?") },
            text = { Text("The total for this heater goes back to zero. This can't be undone.") },
            confirmButton = { TextButton({ confirmReset = false; vm.run("reset the total") { it.resetRunTotal() } }) { Text("Reset") } },
            dismissButton = { TextButton({ confirmReset = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RefillRow(vm: HeaterViewModel, units: Shown) {
    var added by rememberSaveable { mutableStateOf("") }
    SettingRow("I've refilled the tank", help = "Enter how much you added to calibrate the estimate (optional).", stacked = true) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                added, { added = it }, Modifier.weight(1f).testTag("refill_litres"), label = { Text("${units.volumeWord.replaceFirstChar(Char::uppercase)} added") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            TapButton("Refilled", Modifier.width(110.dp).testTag("refill_button"), kind = ActionKind.Burn) {
                vm.refill(parseNumber(added)?.takeIf { it > 0 }?.let(units::fromVolume))
                added = ""
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ battery

private tailrec fun android.content.Context.lifecycleOwner(): LifecycleOwner? = when (this) {
    is LifecycleOwner -> this
    is android.content.ContextWrapper -> baseContext.lifecycleOwner()
    else -> null
}

@Composable
private fun BatterySettings() {
    val t = LocalHeaterTokens.current
    val ctx = LocalContext.current
    var exempt by remember { mutableStateOf(BatteryExemption.isExempt(ctx)) }
    // the phone's own screen may have changed it: look again when the app comes back
    DisposableEffect(ctx) {
        val owner = ctx.lifecycleOwner()
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) exempt = BatteryExemption.isExempt(ctx) }
        owner?.lifecycle?.addObserver(obs)
        onDispose { owner?.lifecycle?.removeObserver(obs) }
    }
    val maker = remember { makerSteps(Build.MANUFACTURER) }
    val details = BatteryExemption.appDetailsIntent(ctx)
    SettingsPanel("Battery") {
        SettingRow(
            "Running in the background",
            help = if (exempt) "Android lets the app keep running, so a turbo, burn-off or shutdown is not cut short."
            else "Battery optimisation is on for this app. Android may stop it while a turbo, burn-off or shutdown is running.",
        ) {
            Text(
                if (exempt) "Allowed" else "Restricted",
                Modifier.testTag("battery_state"),
                style = TextStyle(color = if (exempt) t.ok else t.dangerText, fontFamily = t.fonts.body, fontWeight = FontWeight.Bold, fontSize = 14.sp),
            )
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!exempt) {
                TapButton("Allow", Modifier.weight(1f).testTag("battery_fix"), kind = ActionKind.Main) {
                    launchSafely(ctx, BatteryExemption.requestIntent(ctx), details)
                }
            }
            TapButton("App settings", Modifier.weight(1f).testTag("battery_app_settings"), kind = ActionKind.Turbo) {
                launchSafely(ctx, details, details)
            }
        }
        if (maker != null) {
            Text(
                "${maker.maker}: extra steps for this phone", Modifier.padding(top = 8.dp),
                style = TextStyle(color = t.text, fontFamily = t.fonts.body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
            )
            maker.steps.forEachIndexed { i, s ->
                Text("${i + 1}. $s", Modifier.padding(top = 2.dp), style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp))
            }
            val hint = maker.intentHint
            if (hint != null) {
                TapButton("Open phone settings", Modifier.fillMaxWidth().padding(top = 6.dp).testTag("battery_maker_open"), kind = ActionKind.Turbo) {
                    launchSafely(ctx, makerIntent(hint), details)
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ advanced

@Composable
private fun AdvancedSettings(vm: HeaterViewModel, cfg: Map<String, JsonElement>, snap: Snapshot) {
    val rows = appRows(snap)
    if (!rows.pin && !rows.neoPassword && !rows.address) return
    val scope = rememberCoroutineScope()
    val pinStored = "%04d".format(cfg.int("pin", 1234))
    val neoStored = cfg.string("neo_password", "100000000")
    val macStored = cfg.string("mac_override")
    var pin by remember(pinStored) { mutableStateOf(pinStored) }
    var neo by remember(neoStored) { mutableStateOf(neoStored) }
    var mac by remember(macStored) { mutableStateOf(macStored) }
    var show by rememberSaveable { mutableStateOf(false) }
    val mask = if (show) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation()
    val changed = pin != pinStored || neo != neoStored || mac.trim() != macStored

    fun save() {
        val p = pin.trim()
        val n = neo.trim()
        val pinNo = p.toLongOrNull()
        val neoNo = n.toLongOrNull()
        when {
            p.isEmpty() || !p.all { it.isDigit() } || pinNo == null || pinNo > 9999 -> vm.message("The PIN must be a number from 0 to 9999.", error = true)
            n.isEmpty() || !n.all { it.isDigit() } || neoNo == null || neoNo > 0xFFFFFFFFL -> vm.message("The Neo password must be a whole number.", error = true)
            else -> {
                val patch = LinkedHashMap<String, JsonElement>()
                if (p != pinStored) patch["pin"] = JsonPrimitive(pinNo)
                if (n != neoStored) patch["neo_password"] = JsonPrimitive(neoNo)
                if (mac.trim() != macStored) patch["mac_override"] = JsonPrimitive(mac.trim())
                if (patch.isNotEmpty()) scope.launch { vm.saveConfigNow(patch) }       // a changed detail reconnects, and says so
            }
        }
    }

    SettingsPanel("Advanced") {
        if (rows.pin) SettingRow("PIN this app uses", help = "What this app signs in with. Factory PIN is 1234 (Hcalory: 0000).", stacked = true) {
            OutlinedTextField(
                pin, { pin = it.filter(Char::isDigit).take(4) }, Modifier.width(140.dp).testTag("pin_field"), label = { Text("PIN") }, singleLine = true,
                visualTransformation = mask,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            )
        }
        if (rows.neoPassword) SettingRow("Sunster Neo password", help = "Only for Neo (DZ06) heaters. Factory value is 100000000.", stacked = true) {
            OutlinedTextField(
                neo, { neo = it.filter(Char::isDigit).take(10) }, Modifier.fillMaxWidth().testTag("neo_field"), label = { Text("Password") }, singleLine = true,
                visualTransformation = mask,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            )
        }
        if (rows.address) SettingRow(
            "Heater Bluetooth address",
            help = "Sunster V2.1 heaters encrypt with their address. Set it here if the app reports a different one, e.g. DC:32:62:35:28:D3.",
            stacked = true,
        ) {
            OutlinedTextField(
                mac, { mac = it }, Modifier.fillMaxWidth().testTag("mac_field"), label = { Text("Address") }, placeholder = { Text("Automatic") }, singleLine = true,
            )
        }
        TextButton({ show = !show }, Modifier.testTag("show_secrets")) { Text(if (show) "Hide PIN and password" else "Show PIN and password") }
        Note("Changing the PIN, password or address reconnects to the heater.")
        TapButton("Save", Modifier.fillMaxWidth().testTag("advanced_save"), enabled = changed, kind = ActionKind.Main) { save() }
    }
}

@Composable
private fun About() {
    val t = LocalHeaterTokens.current
    Text(
        "Bluetooth Diesel Heater Control ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
        Modifier.padding(bottom = 72.dp),
        style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp),
    )
}
