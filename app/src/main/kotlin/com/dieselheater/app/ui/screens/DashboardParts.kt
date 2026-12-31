package com.dieselheater.app.ui.screens

import com.dieselheater.core.alerts.LOW_VOLTAGE_12V
import com.dieselheater.core.alerts.LOW_VOLTAGE_24V
import com.dieselheater.core.alerts.SYSTEM_24V_ABOVE
import com.dieselheater.core.alerts.plausibleVoltage
import com.dieselheater.core.usage.UsageSnapshot
import com.dieselheater.app.ui.hasExchanger
import com.dieselheater.app.ui.heatingLevels
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.DialMath
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.bool
import com.dieselheater.app.ui.components.ActionKind
import com.dieselheater.app.ui.components.AnimatedFuelTank
import com.dieselheater.app.ui.components.AnimatedSootGauge
import com.dieselheater.app.ui.components.HoldButton
import com.dieselheater.app.ui.components.Panel
import com.dieselheater.app.ui.components.ProgramCard
import com.dieselheater.app.ui.components.ReadingTile
import com.dieselheater.app.ui.components.TapButton
import com.dieselheater.core.usage.FUEL_PROFILES
import com.dieselheater.app.ui.int
import com.dieselheater.app.ui.isOn
import com.dieselheater.app.ui.controllable
import com.dieselheater.app.ui.canPickTurbo
import com.dieselheater.app.ui.free
import com.dieselheater.app.ui.hasLevel
import com.dieselheater.app.ui.readingsOnly
import com.dieselheater.app.ui.modeName
import com.dieselheater.app.ui.splitReadings
import com.dieselheater.app.ui.stale
import com.dieselheater.app.ui.scene.LocalScene
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.core.controller.Snapshot
import androidx.compose.runtime.collectAsState

/** The right-hand pane (and the lower half of the phone's column). */
@Composable
internal fun ControlsSection(vm: HeaterViewModel, snap: Snapshot, still: Boolean = false) {
    val cfg by vm.config.collectAsState()
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // first, so Start and Stop are on screen without scrolling on a small phone
        ActionButtons(vm, snap, turboMinutes = cfg.int("turbo_minutes", 30), burnMinutes = cfg.int("burn_off_minutes", 10))
        programCardModel(snap)?.let { ProgramCard(it.status, connected = snap.link == "connected", cooling = it.cooling, phase = snap.state?.phase, mode = snap.state?.mode) }
        ReadingTiles(snap)
        if (still) Panel(Modifier.fillMaxWidth()) { DashboardStill(snap, Modifier) }
        if (hasExtras(snap)) Panel(Modifier.fillMaxWidth()) { ExtraReadings(snap, labelled = true, small = false) }
        ModeSection(vm, snap)
        FuelCard(vm, snap)
        SootCard(vm, snap)
        RoomTrend(vm, snap)
    }
}

/** What the programme card shows: [status], and whether it is the plain "Cooling down" card. */
internal class CardModel(val status: com.dieselheater.core.programs.ProgramStatus, val cooling: Boolean)

/**
 * app.js `renderProgram`: the emergency stop, a running programme, a failed ending, then (unless the heater is cooling)
 * an ending in progress, and during cool-down the "Cooling down" card with its progress.
 */
internal fun programCardModel(snap: Snapshot): CardModel? {
    val p = snap.program ?: return null
    val phase = snap.state?.phase
    return when {
        p.emergency != null || p.program != null || p.finishing == "failed" -> CardModel(p, false)
        phase == "cooldown" || phase == "shutting_down" -> CardModel(p, true)
        p.finishing != null -> CardModel(p, false)
        else -> null
    }
}

// ------------------------------------------------------------------------------------------------ readings

private fun fmtDur(seconds: Double?): String {
    if (seconds == null) return "--"
    val s = Math.max(0, Math.round(seconds).toInt())
    val h = s / 3600
    val m = (s % 3600) / 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s % 60) else "%d:%02d".format(m, s % 60)
}

private fun fmtHours(h: Double?): String {
    if (h == null) return "--"
    val m = Math.round(h * 60).toInt()
    return if (m >= 60) "%d h %02d m".format(m / 60, m % 60) else "$m min"
}

/** The supply tile text: "--" for a missing or impossible (e.g. 0 V) reading. */
fun formatSupply(v: Double?): String = plausibleVoltage(v)?.let { "%.1f V".format(it) } ?: "--"

private data class ReadingItem(val label: String, val value: String, val warn: Boolean = false)

/** True when a plausible supply voltage is below the limit of its system: 11.8 V, or 23.6 V once it has been above 16 V ([is24]). */
internal fun isLowSupplyVoltage(v: Double?, is24: Boolean = false): Boolean =
    plausibleVoltage(v)?.let { it < if (is24 || it > SYSTEM_24V_ABOVE) LOW_VOLTAGE_24V else LOW_VOLTAGE_12V } ?: false

@Composable
internal fun lowSupply(snap: Snapshot): Boolean {
    val v = snap.state?.voltage
    var is24 by rememberSaveable(snap.device?.address) { mutableStateOf(false) }
    if (v != null && v > SYSTEM_24V_ABOVE) is24 = true
    return isLowSupplyVoltage(v, is24)
}

@Composable
private fun ReadingTiles(snap: Snapshot) {
    val s = snap.state ?: return
    val unit = snap.shown.tempUnit
    val stale = snap.stale || snap.link == "reconnecting"
    Panel(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (snap.hasExchanger) ReadingTile("Exchanger", s.caseTemp?.let { DialMath.formatTemp(it, unit) + "°" } ?: "--", stale, Modifier.weight(1f), plain = true)
            ReadingTile("Supply", formatSupply(s.voltage), stale, Modifier.weight(1f), warn = lowSupply(snap), plain = true)
            if (snap.usage?.tracking != false) ReadingTile(
                "Fuel est.", snap.usage?.let { snap.shown.volume(it.fuelLeftL) } ?: "--", stale, Modifier.weight(1f),
                warn = snap.usage?.low == true, plain = true,
            )
        }
    }
}

/** Everything beyond the main three, but for what the drawing's own labels show. */
private fun extraItems(snap: Snapshot, live: List<Pair<String, String>>, soot: Boolean): List<ReadingItem> = buildList {
    val s = snap.state ?: return@buildList
    s.coPpm?.let { co -> add(ReadingItem("CO level", "${Math.round(co)} ppm", warn = co >= 50.0)) }
    snap.shown.altitude?.let { add(ReadingItem("Altitude", "$it ${snap.shown.altitudeUnit}")) }
    if (s.remainingMin != null) add(ReadingItem("Run time left", "%d:%02d h".format(s.remainingMin!! / 60, s.remainingMin!! % 60)))
    snap.usage?.let { u ->
        val untimed = s.phase == "unknown" && u.totalRunS == 0.0       // a heater that never says when it heats can't be timed
        add(ReadingItem(if (u.sessionEst) "Heating time (est.)" else "Heating time", if (untimed) "--" else fmtDur(u.sessionRunS)))
        add(ReadingItem("Total run time", if (untimed) "--" else "%.1f h".format(u.totalRunS / 3600)))
        if (u.tracking && soot) add(ReadingItem("Soot est.", "${Math.round(u.sootPct)} %", warn = u.sootDue))
        if (u.tracking) add(ReadingItem("Time left (est.)", if (isOn(s)) fmtHours(u.hoursLeft) else "--"))
    }
    live.forEach { (name, value) -> add(ReadingItem(name, snap.shown.text(value))) }
}

internal fun hasExtras(snap: Snapshot, labelled: Boolean = true): Boolean =
    splitReadings(snap.state?.info.orEmpty(), labelled).let { it.facts.isNotEmpty() || extraItems(snap, it.live, soot = false).isNotEmpty() }

/** The extra readings in columns, then the things that rarely change on a line of their own. [labelled]: see [splitReadings]. */
@Composable
internal fun ExtraReadings(snap: Snapshot, labelled: Boolean, small: Boolean) {
    val t = LocalHeaterTokens.current
    val stale = snap.stale || snap.link == "reconnecting"
    val split = splitReadings(snap.state?.info.orEmpty(), labelled)
    val items = extraItems(snap, split.live, soot = small)       // the calm page has the soot card itself
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fit = maxWidth / LocalDensity.current.fontScale
        val columns = if (small && fit >= 310.dp) 4 else if (fit >= 240.dp) 3 else 2
        Column(verticalArrangement = Arrangement.spacedBy(if (small) 5.dp else 8.dp)) {
            items.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { item -> ReadingTile(item.label, item.value, stale, Modifier.weight(1f), warn = item.warn, plain = true, small = small) }
                    repeat(columns - row.size) { Box(Modifier.weight(1f)) }
                }
            }
            if (split.facts.isNotEmpty()) Text(
                split.facts.joinToString("  ·  ") { "${it.first} ${snap.shown.text(it.second)}" }, Modifier.fillMaxWidth().testTag("reading_facts"),
                style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 11.sp, fontFeatureSettings = "tnum"),
            )
        }
    }
}

// ------------------------------------------------------------------------------------------------ actions

/**
 * Start (hold) / Stop (tap), Turbo and Burn off. A start is a press-and-hold so a touch in a pocket cannot light the
 * heater: Turbo and Burn off also start it when it is off, so they need the hold then. Stop is a tap; a second tap
 * during the shutdown burn-off means "stop now".
 */
@Composable
internal fun ActionButtons(vm: HeaterViewModel, snap: Snapshot, turboMinutes: Int, burnMinutes: Int) {
    // Dispose pointer holds and accessibility callbacks when the active heater changes.
    androidx.compose.runtime.key(snap.device?.address, snap.link) {
        HeaterActionButtons(vm, snap, turboMinutes, burnMinutes)
    }
}

@Composable
private fun HeaterActionButtons(vm: HeaterViewModel, snap: Snapshot, turboMinutes: Int, burnMinutes: Int) {
    val t = LocalHeaterTokens.current
    val s = snap.state ?: return
    if (snap.readingsOnly) return
    val live = snap.controllable
    val free = snap.free
    val prog = snap.program
    val emergency = prog?.emergency != null
    val shutdown = prog?.program == "shutdown"
    val pendingPower = vm.pendingFor("power")
    val on = (pendingPower?.value as? Boolean) ?: isOn(s)
    val turboOn = prog?.program == "turbo"
    val burnOn = prog?.program == "burn_off"
    val pendingPrime = vm.pendingFor("prime")
    val priming = (pendingPrime?.value as? Boolean) ?: (s.phase == "priming")
    val canPrime = free && !emergency && prog?.program == null && prog?.finishing == null &&
        (s.errorCode ?: 0) in snap.caps?.primeFaults.orEmpty() + 0 && !on && s.phase in setOf("off", "standby")
    // never offer full power while stopping, cooling, fan-only, priming, or mid start/stop
    val blocked = emergency || shutdown || pendingPower != null || priming ||
        s.phase in setOf("cooldown", "ventilation", "priming", "shutting_down", "cleaning", "waiting") ||
        s.mode == "start_stop"
    var turboOwner by rememberSaveable { mutableStateOf<String?>(null) }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val power = Modifier.weight(1.4f).testTag("power_button")
        when {
            pendingPower != null -> TapButton(if (on) "Starting…" else "Stopping…", power, enabled = false) {}
            on && shutdown -> TapButton("Stop now", power, enabled = live && !emergency, confirmHaptic = true) { vm.stopHeater() }
            on -> TapButton("■  Stop", power, enabled = live && !emergency, confirmHaptic = true) { vm.stopHeater() }
            else -> HoldButton("Hold to start", power, enabled = free && !emergency && !priming) { vm.startHeater() }
        }
        val quick = Modifier.weight(1f)
        if (snap.programmesSupported || turboOn) when {
            turboOn -> TapButton(
                "End turbo" + (prog?.remainingS?.let { " " + clock(it) } ?: ""), quick.testTag("turbo_button"), enabled = live, kind = ActionKind.Turbo,
            ) { vm.cancelProgram("end turbo") }
            on -> TapButton("⚡ Turbo", quick.testTag("turbo_button"), enabled = free && !blocked, kind = ActionKind.Turbo) { turboOwner = snap.device?.address }
            else -> HoldButton("⚡ Turbo", quick.testTag("turbo_button"), enabled = free && !blocked, kind = ActionKind.Turbo) { vm.turbo(null) }
        }
        if (snap.programmesSupported || burnOn) when {
            burnOn -> TapButton(
                "End burn-off" + (prog?.remainingS?.let { " " + clock(it) } ?: ""), quick.testTag("burn_button"), enabled = live, kind = ActionKind.Burn,
            ) { vm.cancelProgram("end the burn-off") }
            on -> TapButton("Burn off", quick.testTag("burn_button"), enabled = free && !blocked, kind = ActionKind.Burn) { vm.burnOff() }
            else -> HoldButton("Burn off", quick.testTag("burn_button"), enabled = free && !blocked, kind = ActionKind.Burn) { vm.burnOff() }
        }
    }
    if (snap.caps?.supportsPriming == true) {
        when {
            pendingPrime != null -> TapButton(
                if (priming) "Starting pump…" else "Stopping pump…",
                Modifier.fillMaxWidth().testTag("prime_button"),
                enabled = false,
                kind = ActionKind.Turbo,
            ) {}
            priming -> TapButton(
                "Stop priming" + (s.primingRemainingS?.takeIf { it > 0 }?.let { " (${it}s)" } ?: ""),
                Modifier.fillMaxWidth().testTag("prime_button"),
                enabled = live && !emergency,
                kind = ActionKind.Burn,
            ) { vm.primePump(false) }
            else -> HoldButton(
                "Hold to prime fuel pump",
                Modifier.fillMaxWidth().testTag("prime_button"),
                enabled = canPrime,
                kind = ActionKind.Turbo,
            ) { vm.primePump(true) }
        }
    }
    snap.caps?.settings?.firstOrNull { it.key == "fuel_pump" }?.let { spec ->      // no priming mode: the heater has a button for it
        var ask by rememberSaveable(snap.device?.address) { mutableStateOf(false) }
        TapButton(spec.label, Modifier.fillMaxWidth().testTag("fuel_pump_button"), enabled = free && !emergency, kind = ActionKind.Turbo) { ask = true }
        if (ask) AskFirst(spec.label, spec.confirm, spec.button, onNo = { ask = false }) { ask = false; vm.pressAction(spec) }
    }
    if (snap.programmesSupported) Text(
        (if (on) "" else "Hold the buttons to start. ") +
            (if (turboMinutes == 0) "Turbo: full power until changed" else "Turbo: full power for $turboMinutes min") +
            "  ·  Burn off: $burnMinutes min at full power",
        style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 11.sp),
    )
    // The sheet is only for a running heater. If the heater stopped while it was open (panel, fault, end of the shutdown),
    // close it: a tap on "30 minutes" would otherwise start the heater at full power without the hold.
    val canPick = on && !blocked && !turboOn && snap.canPickTurbo(turboOwner)
    LaunchedEffect(canPick) { if (!canPick) turboOwner = null }
    if (canPick) TurboSheet(onDismiss = { turboOwner = null }, onPick = { minutes ->
        val owner = turboOwner
        turboOwner = null
        if (vm.snapshot.value.canPickTurbo(owner)) vm.turbo(minutes)
    })
}

private fun clock(seconds: Double): String {
    val s = Math.ceil(seconds).toInt().coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

private val TurboChoices = listOf("15 minutes" to 15.0, "30 minutes" to 30.0, "60 minutes" to 60.0, "Until changed" to 0.0)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TurboSheet(onDismiss: () -> Unit, onPick: (Double) -> Unit) {
    val t = LocalHeaterTokens.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Turbo", style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 18.sp))
            Text(
                "Full power, then your setting comes back by itself.",
                style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 13.sp),
            )
            TurboChoices.forEach { (label, minutes) ->
                TapButton(label, Modifier.fillMaxWidth(), kind = ActionKind.Turbo) { onPick(minutes) }
            }
            TapButton("Cancel", Modifier.fillMaxWidth(), kind = ActionKind.Burn) { onDismiss() }
        }
    }
}

// ------------------------------------------------------------------------------------------------ mode

@Composable
internal fun ModeSection(vm: HeaterViewModel, snap: Snapshot) {
    val t = LocalHeaterTokens.current
    val s = snap.state ?: return
    val live = snap.free
    val unit = snap.shown.tempUnit
    val caps = snap.caps
    if (snap.readingsOnly) return
    val order = listOf("temperature", "level", "start_stop", "ventilation", "cleaning", "boost").filter { caps == null || it in caps.modes }
    val pendingMode = vm.pendingFor("mode")?.value as? String
    val mode = pendingMode ?: s.mode
    Panel(Modifier.fillMaxWidth().alpha(if (live) 1f else 0.6f)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // four names don't fit on one line of a phone
            order.chunked(if (order.size > 4) 3 else if (order.size == 4) 2 else 3).forEach { line ->
              Row(Modifier.fillMaxWidth().semantics { contentDescription = "Mode" }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                line.forEach { m ->
                    val on = m == mode
                    val sending = on && pendingMode != null
                    val shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)
                    Box(
                        Modifier.weight(1f).heightIn(min = 44.dp).clip(shape).alpha(if (sending) 0.6f else 1f)
                            .background(if (on) t.accent else androidx.compose.ui.graphics.Color.Transparent)
                            .border(1.dp, if (on) t.accent else t.line, shape)
                            .alpha(if (m in snap.openModes) 1f else 0.45f)
                            .clickable(enabled = live && !on && m in snap.openModes, role = Role.RadioButton) { vm.setMode(m) }
                            .semantics { selected = on }
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            modeName(m) + if (sending) " …" else "",
                            style = TextStyle(
                                color = if (on) t.onAccent else t.text, fontFamily = t.fonts.body,
                                fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, fontSize = 13.sp, textAlign = TextAlign.Center,
                            ),
                        )
                    }
                }
              }
            }
            if (pendingMode != null) Hint("Sending")
            when {
                mode == "temperature" || mode == "start_stop" -> TargetStepper(vm, snap, unit, live)
                hasLevel(mode, snap.family) -> LevelPicker(vm, snap, live)
                else -> {}
            }
            modeHelp(mode)?.let { Hint(it) }
        }
    }
}

internal fun modeHelp(mode: String?): String? = when (mode) {
    "temperature" -> "Adjusts its output to hold the room at the target."
    "level" -> "Runs at a constant heat output."
    "ventilation" -> "Moves air without burning fuel."
    "boost" -> "Maximum output."
    "start_stop" -> "Stops when the room is warm and lights by itself when it cools. The heater can start with nobody there."
    "cleaning" -> "The heater clears itself out, then stops."
    "auto" -> "Adjusts its output automatically."
    else -> null
}

@Composable
private fun Hint(text: String) {
    val t = LocalHeaterTokens.current
    Text(text, style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp))
}

@Composable
private fun StepButton(label: String, enabled: Boolean, description: String, onClick: () -> Unit) {
    val t = LocalHeaterTokens.current
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
    Box(
        Modifier.width(56.dp).heightIn(min = 48.dp).clip(shape).border(1.dp, t.line, shape).alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 22.sp))
    }
}

@Composable
private fun TargetStepper(vm: HeaterViewModel, snap: Snapshot, unit: String, live: Boolean) {
    val t = LocalHeaterTokens.current
    val s = snap.state ?: return
    val range = snap.caps?.tempRange ?: (8 to 36)
    val pending = vm.pendingFor("temp")
    val target = vm.targetDraft ?: (pending?.value as? Double) ?: s.setTemp
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        StepButton("−", live && (target == null || target > range.first), "Lower the target") { vm.nudgeTarget(-1) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "Target " + (target?.let { DialMath.formatTarget(it, unit) + "°" } ?: "--") + if (vm.targetDraft != null || pending != null) " …" else "",
                style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 18.sp),
            )
            if (vm.targetDraft != null) Hint("Release to send") else if (pending != null) Hint("Sending")
        }
        StepButton("+", live && (target == null || target < range.second), "Raise the target") { vm.nudgeTarget(1) }
    }
}

@Composable
private fun LevelPicker(vm: HeaterViewModel, snap: Snapshot, live: Boolean) {
    val t = LocalHeaterTokens.current
    val s = snap.state ?: return
    val (lo, hi) = snap.caps?.levelRange ?: (1 to 10)
    val pending = vm.pendingFor("level")
    val level = (pending?.value as? Int) ?: s.setLevel
    val step = snap.caps?.levelStep ?: 1                 // a fan in steps of two counts them 1, 2, 3
    Text(
        "Level " + (level?.let { it / step } ?: "--") + if (pending != null) " …" else "",
        style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 18.sp),
    )
    Row(Modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
        for (i in lo..hi step step) {
            val frac = 0.28f + 0.72f * (i - lo) / Math.max(1, hi - lo)
            val filled = level != null && i <= level
            Box(
                Modifier.weight(1f).fillMaxWidth().height(64.dp * frac).clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                    .background(if (filled) t.accent else t.line)
                    .clickable(enabled = live, role = Role.RadioButton) { vm.setLevel(i) }
                    .semantics { contentDescription = "Level ${i / step}"; selected = i == level },
            )
        }
    }
    if (pending != null) Hint("Setting level ${level?.let { it / step }}")
}

// ------------------------------------------------------------------------------------------------ fuel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FuelCard(vm: HeaterViewModel, snap: Snapshot) {
    val t = LocalHeaterTokens.current
    val u = snap.usage ?: return
    val s = snap.state
    val on = isOn(s)
    val isTurbo = snap.program?.program == "turbo"
    val lvl = if (!on) 0 else (s?.gear?.takeIf { it != 0 } ?: s?.setLevel?.takeIf { it != 0 } ?: 5)
    val fp = FUEL_PROFILES[u.fuelType] ?: FUEL_PROFILES.getValue("diesel")
    var sheet by rememberSaveable(snap.device?.address) { mutableStateOf(false) }
    Panel(Modifier.fillMaxWidth(), border = if (u.low) t.dangerText else null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (LocalScene.current == null) AnimatedFuelTank(
                pct = u.fuelPct,
                level = lvl,
                isTurbo = isTurbo,
                fuelType = u.fuelType,
                low = u.low,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "FUEL TANK",
                        style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 10.sp, letterSpacing = 0.6.sp),
                    )
                    Text(
                        fp.label,
                        style = TextStyle(color = t.accentText, fontFamily = t.fonts.body, fontWeight = FontWeight.SemiBold, fontSize = 11.sp),
                    )
                }
                val tank = snap.shown.size(u.tankL)
                if (!u.tracking) {
                    Text("$tank tank", style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 15.sp))
                    Text(
                        "Fuel tracking is off, so this shows a full tank. You can turn it on in Settings.",
                        style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp),
                    )
                } else {
                    Text(
                        "${snap.shown.volume(u.fuelLeftL)}  ·  ${Math.round(u.fuelPct)} % of $tank",
                        style = TextStyle(color = if (u.low) t.dangerText else t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 15.sp),
                    )
                    Text(
                        snap.shown.weight(u.fuelWeightKg) + "  ·  " + if (on && u.hoursLeft != null) "${fmtHours(u.hoursLeft)} left" else "Standby",
                        style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp),
                    )
                    u.rateLph?.let {
                        Text("Using about ${snap.shown.rate(it)}", style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp))
                    }
                    if (LocalScene.current != null && snap.programmesSupported) {
                        snap.caps?.let { caps ->
                            val levels = heatingLevels(caps, s?.phase)
                            if (levels.isNotEmpty()) HourBars(u, fp.rateFactor, lvl, levels)
                        }
                    }
                    if (u.low) Text("Fuel is low: refill soon.", style = TextStyle(color = t.dangerText, fontFamily = t.fonts.body, fontWeight = FontWeight.Bold, fontSize = 12.sp))
                    TapButton("Add fuel", Modifier.fillMaxWidth().padding(top = 4.dp).testTag("refilled_button"), kind = ActionKind.Burn) { sheet = true }
                }
            }
        }
    }
    if (sheet) {
        var litres by remember { mutableStateOf("") }
        ModalBottomSheet(onDismissRequest = { sheet = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Add fuel", style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 18.sp))
                Text(
                    "How much went in? If you filled the tank to the top you can leave this empty, but the amount teaches the app how much your heater uses.",
                    style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 13.sp),
                )
                OutlinedTextField(
                    litres, { litres = it }, Modifier.fillMaxWidth().testTag("sheet_amount"), label = { Text("${snap.shown.volumeWord.replaceFirstChar(Char::uppercase)} added") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                val amount = parseNumber(litres)?.takeIf { it > 0 }?.let(snap.shown::fromVolume)
                TapButton("Filled to the top", Modifier.fillMaxWidth().testTag("sheet_fill")) { sheet = false; vm.refill(amount) }
                TapButton("Added this much", Modifier.fillMaxWidth().testTag("sheet_add"), enabled = amount != null, kind = ActionKind.Turbo) { sheet = false; vm.addFuel(amount) }
                TapButton("Cancel", Modifier.fillMaxWidth(), kind = ActionKind.Burn) { sheet = false }
            }
        }
    }
}

/** Hours the fuel would last at each level; the highest is full power, also on heaters with fewer than ten (app.js `hourBars`). */
internal fun hoursAtLevels(u: UsageSnapshot, rateFactor: Double, top: Int = 10): List<Double> =
    hoursAtLevels(u, rateFactor, (1..top).toList())

internal fun hoursAtLevels(u: UsageSnapshot, rateFactor: Double, levels: List<Int>): List<Double> =
    levels.map {
        val fraction = (it - levels.first()).toDouble() / maxOf(1, levels.last() - levels.first())
        u.fuelLeftL / ((u.lphMin + (u.lphMax - u.lphMin) * fraction) * u.factor * rateFactor)
    }

@Composable
private fun HourBars(u: UsageSnapshot, rateFactor: Double, level: Int, levels: List<Int>) {
    val t = LocalHeaterTokens.current
    val hours = hoursAtLevels(u, rateFactor, levels)
    val top = hours.max().coerceAtLeast(0.1)
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp).testTag("hour_bars").clearAndSetSemantics {
            contentDescription = levels.indices.joinToString(prefix = "Estimated hours, ") { "L${levels[it]}: ${Math.round(hours[it])} h" }
        },
        horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom,
    ) {
        hours.forEachIndexed { i, h ->
            val now = levels[i] == level
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height((34 * h / top).coerceAtLeast(3.0).dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).background(if (now) t.accent else t.line))
                for (text in listOf("${Math.round(h)} h", "L${levels[i]}")) Text(
                    text, maxLines = 1, softWrap = false,
                    style = TextStyle(color = if (now) t.text else t.muted, fontFamily = t.fonts.body, fontWeight = if (now) FontWeight.Bold else FontWeight.Normal, fontSize = 9.sp, letterSpacing = (-0.3).sp),
                )
            }
        }
    }
}

@Composable
internal fun SootCard(vm: HeaterViewModel, snap: Snapshot) {
    val t = LocalHeaterTokens.current
    val u = snap.usage ?: return
    val prog = snap.program?.program
    val burn = prog == "burn_off" || prog == "shutdown" || snap.state?.phase == "cleaning"
    val sp = Math.round(u.sootPct).toInt()
    val fp = FUEL_PROFILES[u.fuelType] ?: FUEL_PROFILES.getValue("diesel")
    val status = when {
        burn -> "Burning off"
        !u.tracking -> "Not tracked"
        u.sootDue -> if (snap.programmesSupported) "Burn-off due" else "High"
        sp >= 40 -> "Moderate"
        sp >= 15 -> "Light"
        else -> "Clean"
    }
    Panel(Modifier.fillMaxWidth(), border = if (u.sootDue && !burn) t.dangerText else null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (LocalScene.current == null) AnimatedSootGauge(sootPct = u.sootPct, burningOff = burn)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "SOOT BUILDUP (ESTIMATE)",
                        style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 10.sp, letterSpacing = 0.6.sp),
                    )
                    Text(
                        status,
                        style = TextStyle(color = if (u.sootDue && !burn) t.dangerText else t.accentText, fontFamily = t.fonts.body, fontWeight = FontWeight.Bold, fontSize = 11.sp),
                    )
                }
                Text(
                    if (u.tracking) "$sp %  ·  ${fp.label} (${"%.2f".format(fp.sootFactor)}×)" else "Shown clean",
                    style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 14.sp),
                )
                Text(
                    if (burn) "High-heat burn-off clearing carbon deposits."
                    else if (!u.tracking) "Soot tracking is off, so this shows a clean burner. You can turn it on in Settings."
                    else if (!snap.programmesSupported) "Estimated from heating time and power."
                    else if (u.sootDue) "Run a Burn-off to keep the glow-plug screen clean."
                    else "Low levels build soot; full power or Burn-off clears it.",
                    style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp),
                )
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (snap.programmesSupported) TapButton("Burn off", Modifier.weight(1f), enabled = snap.free && !burn, kind = ActionKind.Burn) { vm.burnOff() }
                    if (u.tracking) TapButton("Cleaned", Modifier.weight(1f), kind = ActionKind.Turbo) { vm.resetSoot() }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ notes

/** A boxed message: out of range / no reply (danger), or a notice with an action. */
@Composable
internal fun StatusNote(text: String, style: TextStyle, danger: Boolean, action: String? = null, onAction: () -> Unit = {}) {
    val t = LocalHeaterTokens.current
    Panel(Modifier.fillMaxWidth(), border = if (danger) t.dangerText else t.accent) {
        Text(text, style = style)
        if (action != null) LinkText(action, onAction)
    }
}
