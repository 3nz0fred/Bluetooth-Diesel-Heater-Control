package com.dieselheater.app.ui.screens

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.DAY_NAMES
import com.dieselheater.app.ui.DialMath
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.blankTimer
import com.dieselheater.app.ui.components.ActionKind
import com.dieselheater.app.ui.components.TapButton
import com.dieselheater.app.ui.controllable
import com.dieselheater.app.ui.live
import com.dieselheater.app.ui.modeName
import com.dieselheater.app.ui.startingTimers
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.app.ui.timerName
import com.dieselheater.app.ui.timerProblem
import com.dieselheater.app.ui.toStep
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.model.Protocol
import com.dieselheater.core.model.Shown
import com.dieselheater.core.model.Timer
import com.dieselheater.core.model.TimerSpec

/** The heater's own weekly timers. They run with the app closed: only Save sends anything. */
@Composable
internal fun HeaterTimersCard(vm: HeaterViewModel, snap: Snapshot) {
    val spec = snap.caps?.timers ?: return
    val state = snap.state ?: return
    if (!snap.live || snap.stopOnly != null) return
    val address = snap.device?.address
    val draft = vm.timerDraft?.takeIf { it.address == address }
    val items = draft?.items ?: startingTimers(spec, state.timers) ?: return
    val dirty = draft?.dirty == true
    fun edit(list: List<Timer>) = vm.editTimers(address, list)
    SettingsPanel("Heater timers") {
        Note("These run on the heater itself, even with this app closed. Only switch one on if it is safe for the heater to start with nobody there. Saving also sets the heater's clock from this phone.")
        if (!spec.reported) Note("This heater can't report the timers it already holds. Saving replaces all seven days.")
        if (items.isEmpty()) Note("No timers are set on the heater.")
        items.forEachIndexed { i, timer ->
            TimerRow(spec, timer, i, state.tempUnit ?: "C", snap,
                onChange = { edit(items.toMutableList().also { l -> l[i] = it }) },
                onRemove = if (spec.perDay || spec.fixed) null else ({ edit(items.filterIndexed { j, _ -> j != i }) }))
        }
        if (!spec.perDay && !spec.fixed && items.size < spec.count) {
            TapButton("Add a timer", Modifier.fillMaxWidth().testTag("timer_add"), kind = ActionKind.Burn) { edit(items + blankTimer(spec)) }
        }
        val why = timerProblem(spec, items, snap.family)
        (why ?: if (dirty) "Not saved to the heater yet." else null)?.let { Note(it) }
        if (dirty) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TapButton("Undo changes", Modifier.weight(1f).testTag("timer_undo"), kind = ActionKind.Burn) { vm.undoTimers() }
                TapButton("Save to heater", Modifier.weight(1f).testTag("timer_save"), enabled = why == null && snap.controllable) {
                    vm.saveTimers(spec.reported)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimerRow(spec: TimerSpec, timer: Timer, i: Int, unit: String, snap: Snapshot, onChange: (Timer) -> Unit, onRemove: (() -> Unit)?) {
    val name = timerName(spec, i)
    val tag = "timer_$i"
    val t = LocalHeaterTokens.current
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingRow(name) {
            SettingSwitch(timer.enabled, { onChange(timer.copy(enabled = it)) }, "${tag}_on", "$name on")
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TimeField(snap.shown, "Start", "$name start", timer.on, spec.minuteStep, "${tag}_start") { onChange(timer.copy(on = it)) }
            if (spec.runTime) {
                val run = timer.minutes ?: 0
                Labelled("Run time") {
                    Stepper(if (run == 0) "Until stopped" else "$run min", { onChange(timer.copy(minutes = maxOf(0, run - spec.runStep))) },
                        { onChange(timer.copy(minutes = minOf(Protocol.MAX_RUN_MIN, run + spec.runStep))) }, "${tag}_run", "$name run time",
                        canMinus = run > 0, canPlus = run < Protocol.MAX_RUN_MIN)
                }
            } else {
                TimeField(snap.shown, "Stop", "$name stop", timer.off, spec.minuteStep, "${tag}_stop") { onChange(timer.copy(off = it)) }
            }
            if (spec.once) Labelled("Repeat") {
                PickButton("$name repeat", listOf(1 to "Every week", 0 to "Once"), if (timer.repeat) 1 else 0, "${tag}_repeat") {
                    onChange(timer.copy(repeat = it == 1))
                }
            }
            if (spec.modes.isNotEmpty()) {
                Labelled("Mode") {
                    PickButton("$name mode", spec.modes.mapIndexed { n, m -> n to modeName(m) }.filter { (n) -> spec.modes[n].let { it !in spec.kept || it == timer.mode } }, timer.mode?.let { spec.modes.indexOf(it) }, "${tag}_mode") {
                        onChange(timer.copy(mode = spec.modes[it], value = if (spec.modes[it] == "boost") 11 else null))
                    }
                }
                timer.mode?.takeIf { it != "boost" && it != "other" }?.let { ValueField(it, timer.value, unit, snap, name, tag) { v -> onChange(timer.copy(value = v)) } }
            }
        }
        if (spec.chooseDays) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DAY_NAMES.forEachIndexed { bit, day ->
                    FilterChip(timer.days shr bit and 1 == 1, { onChange(timer.copy(days = timer.days xor (1 shl bit))) }, { Text(day.take(3)) },
                        Modifier.testTag("${tag}_day_$bit").semantics { contentDescription = "$name $day" },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = t.accent, selectedLabelColor = t.onAccent, labelColor = t.text))
                }
            }
            if (timer.days == 0) Note("No days chosen: runs once, at the next start time.")
        }
        if (onRemove != null) TapButton("Remove", Modifier.widthIn(min = 110.dp).testTag("${tag}_remove"), kind = ActionKind.Burn) { onRemove() }
    }
}

@Composable
private fun Labelled(label: String, content: @Composable () -> Unit) {
    val t = LocalHeaterTokens.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontWeight = FontWeight.SemiBold, fontSize = 12.sp))
        content()
    }
}

@Composable
private fun TimeField(shown: Shown, label: String, title: String, value: Int, step: Int, tag: String, onPick: (Int) -> Unit) {
    var open by rememberSaveable(LocalHeaterAddress.current, tag) { mutableStateOf(false) }
    Labelled(label) { ValueButton(shown.time(value), tag, true) { open = true } }
    if (open) TimeDialog(title, value, shown.clock12h, onPick = { open = false; onPick(toStep(it, step)) }, onDismiss = { open = false })
}

@Composable
private fun PickButton(title: String, options: List<Pair<Int, String>>, selected: Int?, tag: String, onPick: (Int) -> Unit) {
    var open by rememberSaveable(LocalHeaterAddress.current, tag) { mutableStateOf(false) }
    ValueButton(options.firstOrNull { it.first == selected }?.second ?: "Choose", tag, true) { open = true }
    if (open) ChoiceSheet(title, options, selected, onPick = { open = false; onPick(it) }, onDismiss = { open = false })
}

/** The level, or the target in the heater's own unit; empty until it is set by hand. */
@Composable
private fun ValueField(mode: String, value: Int?, unit: String, snap: Snapshot, name: String, tag: String, onChange: (Int) -> Unit) {
    val target = mode == "temperature" || mode == "smart"
    val (lo, hi) = if (target) snap.caps?.tempRange?.let { (a, b) ->
        Math.round(DialMath.toDisplay(a.toDouble(), unit)).toInt() to Math.round(DialMath.toDisplay(b.toDouble(), unit)).toInt()
    } ?: (8 to 36) else snap.caps?.levelRange ?: (1 to 10)
    val first = (if (!target) 5 else if (DialMath.isF(unit)) 68 else 20).coerceIn(lo, hi)
    Labelled(if (target) "Target (°${snap.shown.tempUnit})" else "Level") {
        Stepper(value?.let { if (target) snap.shown.target(it, if (DialMath.isF(unit)) "F" else "C") else it }?.toString() ?: "--", { onChange(value?.let { (it - 1).coerceIn(lo, hi) } ?: first) },
            { onChange(value?.let { (it + 1).coerceIn(lo, hi) } ?: first) }, "${tag}_value", "$name ${if (target) "target" else "level"}",
            canMinus = value == null || value > lo, canPlus = value == null || value < hi)
    }
}
