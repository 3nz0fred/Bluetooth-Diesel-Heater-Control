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
fun ProgramCard(status: ProgramStatus, modifier: Modifier = Modifier, cooling: Boolean = false, phase: String? = null) {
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
        status.program == null && status.finishing == "failed" -> "The ending was not confirmed"
        else -> programTitle(status.program)
    }
    val sub = buildList {
        status.reason?.let { add(it.replace('_', ' ')) }
        status.then?.let { add(if (it == "stop") "then stop" else "then restore settings") }
    }.joinToString("  ·  ")
    val alert = status.emergency?.let { "Emergency stop: $it" } ?: status.finishing?.takeIf { it == "failed" }?.let { "Could not finish: heater did not confirm" }
    Panel(modifier.fillMaxWidth().semantics(mergeDescendants = true) {
        contentDescription = "$title" + (left?.let { ", ${clock(it)} left" } ?: "") + (alert?.let { ". $it" } ?: "")
    }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(56.dp).graphicsLayer {}) {
                    val inset = sw / 2f
                    val s = Size(size.width - sw, size.height - sw)
                    drawArc(t.line, 0f, 360f, false, Offset(inset, inset), s, style = trackStroke)
                    if (frac != null) {
                        if (t.isNeon) {
                            drawArc(t.accent.copy(alpha = 0.18f), -90f, 360f * frac, false, Offset(inset, inset), s, style = glowStroke)
                        }
                        drawArc(t.accent, -90f, 360f * frac, false, Offset(inset, inset), s, style = capStroke)
                    }
                }
                Text(
                    if (cooling) status.cooldown?.let { "${(it * 100).toInt()}%" } ?: "…" else left?.let { clock(it) } ?: "--:--",
                    style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = if (t.isNeon) 11.sp else 13.sp),
                    textAlign = TextAlign.Center,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    if (t.isNeon) title.uppercase() else title,
                    style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = if (t.isNeon) 13.sp else 15.sp, letterSpacing = if (t.isNeon) 1.sp else 0.sp),
                )
                if (cooling && status.program == null) Text("Fuel is off. The fan runs until the heat exchanger is cool.", style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp))
                if (sub.isNotEmpty()) Text(sub, style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp))
                if (status.program == "shutdown") {
                    ShutdownSequence(shutdownStepIndex(phase))
                }
                status.cooldown?.let {
                    Text("About ${(it * 100).toInt()} % done (approximate)", style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp))
                }
                if (alert != null) {
                    Text("! $alert", style = TextStyle(color = t.dangerText, fontFamily = t.fonts.body, fontWeight = FontWeight.Bold, fontSize = 12.sp))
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
