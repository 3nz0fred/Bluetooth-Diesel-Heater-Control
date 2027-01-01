package com.dieselheater.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import kotlinx.coroutines.launch
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.DialMath
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.Haptics
import com.dieselheater.app.ui.components.Dial
import com.dieselheater.app.ui.components.EStopButton
import com.dieselheater.app.ui.components.FaultBanner
import com.dieselheater.app.ui.components.HeaterStill
import com.dieselheater.app.ui.components.PhaseTracker
import com.dieselheater.app.ui.components.ProgramCard
import com.dieselheater.app.ui.LocalCornerInsets
import com.dieselheater.app.ui.disconnectWarning
import androidx.compose.foundation.layout.absolutePadding
import com.dieselheater.app.ui.isOn
import com.dieselheater.app.ui.controllable
import com.dieselheater.app.ui.free
import com.dieselheater.app.ui.live
import com.dieselheater.app.ui.stale
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.core.controller.Snapshot

/**
 * The classic Heater tab, for calm mode and phones that cannot draw the live picture (see [LiveDashboard]). Phone: one column. Medium and expanded widths ([twoPane]): the dial,
 * its status line and the phase tracker on the left; actions, the programme card, mode, readings and fuel on the right.
 * What is not live (no recent reading, or the link is down) is dimmed and its controls are off; a pending change is
 * shown as pending, never as done.
 */
@Composable
fun DashboardScreen(vm: HeaterViewModel, twoPane: Boolean) {
    val snap by vm.snapshot.collectAsState()
    val state = snap.state ?: return
    Column(Modifier.fillMaxSize().testTag(if (twoPane) "dashboard_two_pane" else "dashboard_one_pane")) {
        DashboardHeader(vm, snap)
        if (twoPane) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { Banners(snap, vm) }
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(
                    Modifier.weight(1f).fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                ) {
                    DialSection(vm, snap)
                    DashboardStill(snap)
                }
                Column(
                    Modifier.weight(1f).fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) { ControlsSection(vm, snap) }
            }
        } else {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Banners(snap, vm)
                DialSection(vm, snap)
                ControlsSection(vm, snap, still = true)
                Box(Modifier.padding(bottom = 8.dp))
            }
        }
    }
}

/** Name and link state on the left; Disconnect and E-STOP (always visible while connected) on the right. */
@Composable
internal fun DashboardHeader(vm: HeaterViewModel, snap: Snapshot) {
    val ctx = LocalContext.current
    var confirmDisconnect by rememberSaveable(snap.device?.address) { mutableStateOf<String?>(null) }
    val t = LocalHeaterTokens.current
    val corners = LocalCornerInsets.current
    val name = snap.ownName ?: snap.device?.name ?: "Heater"
    val address = snap.device?.address.takeIf { !snap.demo }
    var naming by rememberSaveable(address) { mutableStateOf(false) }
    if (naming && address != null) NameDialog(vm, snap) { naming = false }
    val canName = address != null && snap.link == "connected"
    val link = when {
        snap.link == "reconnecting" -> "Out of range · reconnecting"
        snap.stale -> "No reply for ${Math.round(snap.statusAge ?: 0.0)} s"
        else -> if (snap.demo) "Demo heater · connected" else "Connected · " + (snap.familyLabel ?: "Unknown protocol")
    }
    BoxWithConstraints {
    val tight = maxWidth / LocalDensity.current.fontScale < 260.dp          // large text: Disconnect goes under the name, which keeps the width
    val disconnect: @Composable () -> Unit = {
        LinkText("Disconnect", {
            val warn = disconnectWarning(snap)
            if (warn != null) confirmDisconnect = warn else vm.disconnect()
        })
    }
    Row(
        Modifier.fillMaxWidth().absolutePadding(left = 16.dp + corners.topLeft, right = 16.dp + corners.topRight, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(
                if (!canName) Modifier else Modifier.testTag("name_heater").clickable(onClickLabel = "name this heater") { naming = true },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    name, Modifier.weight(1f, fill = false),
                    style = TextStyle(color = t.text, fontFamily = t.fonts.body, fontWeight = FontWeight.Bold, fontSize = 15.sp),
                    maxLines = if (tight) 2 else 1, overflow = TextOverflow.Ellipsis,
                )
                if (canName) Pencil(t.muted)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                val dot = if (snap.live) t.ok else t.dangerText
                Canvas(Modifier.size(7.dp)) {
                    drawCircle(dot.copy(alpha = 0.3f), radius = size.minDimension)
                    drawCircle(dot)
                }
                Text(link, style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp), maxLines = if (tight) 2 else 1, overflow = TextOverflow.Ellipsis)
            }
            if (tight) disconnect()
        }
        if (!tight) disconnect()
        if (snap.controlsLocked == null) EStopButton({
            Haptics.strongBuzz(ctx)
            vm.emergencyStop()
        })
    }
    }
    confirmDisconnect?.let { question ->
        AlertDialog(
            onDismissRequest = { confirmDisconnect = null },
            title = { Text("Disconnect?") },
            text = { Text(question) },
            confirmButton = { TextButton(onClick = { confirmDisconnect = null; vm.disconnect() }) { Text("Disconnect") } },
            dismissButton = { TextButton(onClick = { confirmDisconnect = null }) { Text("Stay connected") } },
        )
    }
}

/** Says that the name can be changed. */
@Composable
private fun Pencil(colour: androidx.compose.ui.graphics.Color) = Canvas(Modifier.size(12.dp)) {
    val s = size.minDimension
    val tip = androidx.compose.ui.graphics.Path().apply {
        moveTo(0f, s); lineTo(.08f * s, .7f * s); lineTo(.3f * s, .92f * s); close()
        moveTo(.15f * s, .62f * s); lineTo(.7f * s, .07f * s); lineTo(.93f * s, .3f * s); lineTo(.38f * s, .85f * s); close()
    }
    drawPath(tip, colour)
}

/** Your own name for the connected heater. Only for showing: everything else goes by its address. */
@Composable
private fun NameDialog(vm: HeaterViewModel, snap: Snapshot, onClose: () -> Unit) {
    val device = snap.device ?: return
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(snap.ownName ?: "") }
    val save = { scope.launch { vm.saveHeaterName(device.address, name); onClose() }; Unit }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Name this heater") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Only this app uses it. The heater still calls itself ${device.name}; leave this empty to show that again.")
                OutlinedTextField(
                    name, { if (it.codePointCount(0, it.length) <= 30) name = it }, Modifier.fillMaxWidth().testTag("name_field"),
                    label = { Text("Your name for it") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                )
            }
        },
        confirmButton = { TextButton(onClick = save) { Text("Save name") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

/** Stale / out-of-range note, the controller's notice, and the heater's fault. */
@Composable
internal fun Banners(snap: Snapshot, vm: HeaterViewModel) {
    val t = LocalHeaterTokens.current
    val msgStyle = TextStyle(color = t.text, fontFamily = t.fonts.body, fontSize = 13.sp)
    Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            snap.link == "reconnecting" -> StatusNote(
                "Connection lost. Showing the last readings while reconnecting." + (snap.error?.let { "\n$it" } ?: ""), msgStyle, danger = true,
            )
            snap.stale -> StatusNote(
                "No reply from the heater for ${Math.round(snap.statusAge ?: 0.0)} s. These readings may be out of date.", msgStyle, danger = true,
            )
        }
        (snap.controlsLocked ?: snap.stopOnly)?.let { why ->
            StatusNote(why, msgStyle, danger = false)
        }
        snap.notice?.let { n ->
            StatusNote(n, msgStyle, danger = false, action = "Dismiss", onAction = vm::clearNotice)
        }
        val fault = snap.state?.errorText
        if (!fault.isNullOrEmpty()) FaultBanner(snap.state?.errorCode, fault)
    }
}

/** Dial, the line saying what the heater is doing, and the phase tracker. */
@Composable
private fun DialSection(vm: HeaterViewModel, snap: Snapshot) {
    val t = LocalHeaterTokens.current
    val s = snap.state ?: return
    val unit = snap.shown.tempUnit
    val live = snap.free
    val mode = (vm.pendingFor("mode")?.value as? String) ?: s.mode
    val target = vm.targetDraft ?: (vm.pendingFor("temp")?.value as? Double) ?: s.setTemp
    val level = (vm.pendingFor("level")?.value as? Int) ?: s.setLevel
    val tr = snap.caps?.tempRange ?: (8 to 36)
    val lr = snap.caps?.levelRange ?: (1 to 10)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Dial(
            room = s.cabinTemp, target = target, range = tr.first..tr.second, mode = mode,
            levelRange = lr.first..lr.second, level = level, phase = s.phase,
            onTargetDrag = if (live) vm::draftTarget else null,
            onTargetCommit = vm::sendTarget,
            onTargetCancel = vm::discardDraft,
            pending = vm.targetDraft != null || vm.pendingFor("temp") != null || vm.pendingFor("level") != null,
            unit = unit, stepUnit = snap.shown.stepUnit,
            modifier = Modifier.padding(horizontal = 24.dp).alpha(if (live) 1f else 0.55f),
        )
    }
    val status = statusText(snap)
    if (status.isNotEmpty()) Text(
        status,
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center),
    )
    PhaseTracker(s.phase, Modifier.alpha(if (live) 1f else 0.55f))
}

/** The still drawing of the heater: under the dial when there are two panes, below the controls on a phone. */
@Composable
internal fun DashboardStill(snap: Snapshot, modifier: Modifier = Modifier.padding(horizontal = 14.dp)) =
    HeaterStill(snap, modifier.alpha(if (snap.controllable) 1f else 0.55f))

/** app.js `statusText`. */
internal fun statusText(snap: Snapshot): String {
    val s = snap.state ?: return ""
    if (snap.link == "reconnecting") return "Connection lost. Showing the last readings while reconnecting."
    val unit = snap.shown.tempUnit
    return when (s.phase) {
        "self_test" -> "Running its self-test"
        "ignition" -> "Igniting. The glow plug is heating up."
        "running" ->
            if (s.mode in setOf("temperature", "start_stop") && s.setTemp != null) "Heating to ${DialMath.formatTarget(s.setTemp!!, unit)}°"
            else if (s.setLevel != null && s.setLevel != 0) "Heating at level ${s.setLevel}" else "Heating"
        "cooldown" -> "Cooling down. The fan runs until the heat exchanger is cool."
        "shutting_down" -> "Shutting down"
        "fault" -> "Stopped by a fault"
        "cleaning" -> "Cleaning itself out"
        "waiting" -> "Waiting for the room to cool. The heater will start by itself."
        "priming" -> s.primingRemainingS?.takeIf { it > 0 }?.let { "Priming fuel pump (${it}s)" } ?: "Priming fuel pump"
        "ventilation" -> "Fan only, no fuel burning"
        "off", "standby" -> ""          // the phase tracker already says "Standby"
        else -> if (s.powerOn == true) "Running" else ""
    }
}

