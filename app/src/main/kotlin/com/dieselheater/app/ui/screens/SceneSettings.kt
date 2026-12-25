package com.dieselheater.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.components.ActionKind
import com.dieselheater.app.ui.components.TapButton
import com.dieselheater.app.ui.free
import com.dieselheater.app.ui.live
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.model.Scene
import com.dieselheater.core.model.SceneSpec

/** Hcalory's scenes: a target with its own restart difference, kept in the heater. Only shown when it reports them. */
@Composable
internal fun SceneCard(vm: HeaterViewModel, snap: Snapshot) {
    val spec = snap.caps?.scenes?.takeIf { snap.live } ?: return
    val state = snap.state ?: return
    val unit = if (state.tempUnit == "F") "°F" else "°C"
    val heating = state.phase in setOf("self_test", "ignition", "running")
    SettingsPanel("Scenes") {
        Note("A target temperature saved in the heater, with how far the room may drift from it. A scene can be used while the heater is heating.")
        for (n in 1..spec.count) SceneRow(vm, snap.shown, spec, n, state.scenes?.firstOrNull { it.id == n }, unit, snap.free, heating)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SceneRow(vm: HeaterViewModel, shown: com.dieselheater.core.model.Shown, spec: SceneSpec, n: Int, saved: Scene?, unit: String, free: Boolean, heating: Boolean) {
    val (tLo, tHi) = spec.temp
    val (dLo, dHi) = spec.diff
    val f = unit == "°F"
    val own = if (f) "F" else "C"                       // what the heater holds; the figures shown may be in the other unit
    var temp by rememberSaveable(saved?.temp, unit) { mutableStateOf(saved?.temp ?: if (f) 72 else 20) }
    var diff by rememberSaveable(saved?.diff, unit) { mutableStateOf(saved?.diff ?: maxOf(dLo, if (f) 6 else 3)) }
    SettingRow("Scene $n", help = saved?.let { "Holds ${shown.target(it.temp, own)} °${shown.tempUnit}, give or take ${shown.gap(it.diff, own)}°." } ?: "Empty.", stacked = true) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Stepper("${shown.target(temp, own)} °${shown.tempUnit}", { temp-- }, { temp++ }, "scene_${n}_temp", "scene $n target", canMinus = temp > tLo, canPlus = temp < tHi)
            Stepper("± ${shown.gap(diff, own)}°", { diff-- }, { diff++ }, "scene_${n}_diff", "scene $n difference", canMinus = diff > dLo, canPlus = diff < dHi)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TapButton("Save", Modifier.width(84.dp).testTag("scene_${n}_save"), enabled = free, kind = ActionKind.Turbo) {
                vm.run("save the scene") { it.scene("save", n, temp, diff) }
            }
            if (saved != null) {
                TapButton("Use", Modifier.width(84.dp).testTag("scene_${n}_use"), enabled = free && heating) { vm.run("use the scene") { it.scene("run", n) } }
                TapButton("Delete", Modifier.width(84.dp).testTag("scene_${n}_delete"), enabled = free, kind = ActionKind.Burn) {
                    vm.run("delete the scene") { it.scene("delete", n) }
                }
            }
        }
    }
}
