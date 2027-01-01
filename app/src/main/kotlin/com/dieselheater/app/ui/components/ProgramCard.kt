package com.dieselheater.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.core.programs.ProgramStatus
import kotlin.math.ceil

internal fun programTitle(kind: String?): String = when (kind) {
    "turbo" -> "Turbo"
    "burn_off" -> "Burn off"
    "shutdown" -> "Stopping (burn-off)"
    null -> "Programme"
    else -> kind.replaceFirstChar { it.uppercase() }.replace('_', ' ')
}

internal fun clock(seconds: Double): String {
    val s = ceil(seconds).toInt().coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/** What is happening and what comes next, in full (app.js `renderProgram`). */
internal fun programText(p: ProgramStatus, cooling: Boolean, phase: String?, mode: String?, connected: Boolean): String {
    val back = if (mode == "temperature") "your thermostat setting" else "your previous level"
    val left = p.remainingS?.let { clock(it) }
    return when {
        p.emergency == "sending" && connected -> "Sending stop until the heater confirms. Once it has, the fan keeps running to cool it."
        p.emergency == "sending" -> "The heater is out of range and hasn't confirmed the stop, so it may still be heating. " +
            "The stop goes out as soon as it reconnects."
        p.emergency == "confirmed" -> "The heater confirmed: fuel is off and the fan is cooling it down. This is normal."
        p.emergency != null -> "The heater didn't confirm the stop. Switch it off at the heater or its power isolator."
        // time up, but nobody has told the heater: it isn't over
        p.program != null && !connected && p.remainingS.let { it != null && it <= 0 } ->
            "Its time is up, but the heater is out of range and may still be at full power. The app " +
                (if (p.then == "stop") "stops the heater" else "puts your setting back") + " as soon as it reconnects."
        p.program != null -> {
            val what = when (p.program) {
                "turbo" -> if (p.totalS == null) "Full power until you change the setting." else "Full power, $left left, then back to $back."
                "burn_off" -> (if (p.reason == "start") "Start-up burn-off. " else "") +
                    "Full power to clear soot, $left left, then ${if (p.then == "stop") "the heater stops" else "back to $back"}."
                else -> "Burning off soot for $left, then the heater shuts down."
            }
            val total = p.totalS
            val waiting = total != null && (p.remainingS ?: total) >= total && phase != "running"
            what + if (waiting) " The timer starts once the heater is fully lit." else ""
        }
        p.finishing == "failed" -> "It may still be at full power. Check the heater, or press Stop or Emergency stop."
        cooling -> "Fuel is off. The fan runs until the heat exchanger is cool."
        !connected -> "The heater is out of range and hasn't confirmed this. The app sends it again as soon as it reconnects."
        else -> "Waiting for the heater to confirm. The app re-sends it if needed."
    }
}

private val ShutdownSteps = listOf("Burn-off", "Fuel off", "Fan cool-down", "Standby")

internal fun shutdownStepIndex(phase: String?): Int = when (phase) {
    "shutting_down" -> 1
    "cooldown" -> 2
    "off", "standby" -> 3
    else -> 0
}

/**
 * The running programme (Turbo / Burn off / stop burn-off) with a countdown ring that empties as
 * `remainingS` runs down against `totalS`, what happens next, and the emergency / finishing state when
 * there is one (failures in the danger colour, with words, not just colour).
 */
@Composable
fun ProgramCard(status: ProgramStatus, modifier: Modifier = Modifier, connected: Boolean = true, cooling: Boolean = false, phase: String? = null, mode: String? = null) {
    val t = LocalHeaterTokens.current
    val total = status.totalS
    val left = status.remainingS
    val frac = if (cooling) (status.cooldown ?: 0.1).toFloat().coerceIn(0f, 1f)
        else if (total != null && total > 0 && left != null) (left / total).toFloat().coerceIn(0f, 1f) else null
    val d = LocalDensity.current
    val sw = remember(d) { with(d) { 6.dp.toPx() } }
    val trackStroke = remember(sw) { Stroke(sw) }
    val capStroke = remember(sw) { Stroke(sw, cap = StrokeCap.Round) }
    val glowStroke = remember(sw) { Stroke(sw * 2f, cap = StrokeCap.Round) }
    val title = when {
        cooling && status.program == null && status.emergency == null -> "Cooling down"
        status.emergency != null -> "Emergency stop"
        status.program == null && status.finishing == "stop" -> "Making sure the heater stops"
        status.program == null && status.finishing == "restore" -> "Putting your setting back"
        status.program == null && status.finishing == "failed" -> "The heater didn't confirm the end of the programme"
        else -> programTitle(status.program)
    }
    val sub = programText(status, cooling, phase, mode, connected)
    val failed = status.emergency == "failed" || (status.emergency == null && status.program == null && status.finishing == "failed")
    Panel(modifier.fillMaxWidth().semantics(mergeDescendants = true) {
        contentDescription = "$title" + (left?.let { ", ${clock(it)} left" } ?: "") + ". $sub"
    }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(56.dp).graphicsLayer {}) {
                    val inset = sw / 2f
                    val s = Size(size.width - sw, size.height - sw)
                    drawArc(t.line, 0f, 360f, false, Offset(inset, inset), s, style = trackStroke)
                    if (frac != null) {
                        drawArc(t.accent, -90f, 360f * frac, false, Offset(inset, inset), s, style = capStroke)
                    }
                }
                Text(
                    if (cooling) status.cooldown?.let { "${(it * 100).toInt()}%" } ?: "…" else left?.let { clock(it) } ?: "--:--",
                    style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 13.sp),
                    textAlign = TextAlign.Center,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 15.sp, letterSpacing = 0.sp),
                )
                Text(
                    if (failed) "! $sub" else sub,
                    style = TextStyle(color = if (failed) t.dangerText else t.muted, fontFamily = t.fonts.body, fontWeight = if (failed) FontWeight.Bold else FontWeight.Normal, fontSize = 12.sp),
                )
                if (status.program == "shutdown") {
                    ShutdownSequence(shutdownStepIndex(phase))
                }
                status.cooldown?.let {
                    Text("About ${(it * 100).toInt()} % done (approximate)", style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShutdownSequence(activeStep: Int) {
    val t = LocalHeaterTokens.current
    FlowRow(
        Modifier.padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ShutdownSteps.forEachIndexed { i, label ->
            val isNow = i == activeStep
            val isDone = i < activeStep
            val bgMod = if (isNow) {
                Modifier.background(t.accent, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
            } else {
                Modifier.padding(vertical = 2.dp)
            }
            Text(
                label,
                bgMod,
                style = TextStyle(
                    color = when {
                        isNow -> t.onAccent
                        isDone -> t.accentText
                        else -> t.muted
                    },
                    fontFamily = t.fonts.body,
                    fontWeight = if (isNow) FontWeight.Bold else if (isDone) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 11.sp,
                ),
            )
            if (i < ShutdownSteps.lastIndex) {
                Text(
                    "→",
                    Modifier.padding(vertical = 2.dp),
                    style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 11.sp),
                )
            }
        }
    }
}
