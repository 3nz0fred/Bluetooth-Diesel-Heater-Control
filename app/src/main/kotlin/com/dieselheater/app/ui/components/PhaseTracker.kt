package com.dieselheater.app.ui.components

import kotlin.math.max
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.theme.LocalCalm
import com.dieselheater.app.ui.theme.LocalHeaterTokens

private val Steps = listOf("Standby", "Self-test", "Ignition", "Heating", "Cool-down")

/** Index in [Steps] of a core phase name, or -1 (fault / unknown: nothing is "now"). */
internal fun phaseStep(phase: String?): Int = when (phase) {
    "standby", "off", "priming", "waiting" -> 0
    "self_test" -> 1
    "ignition" -> 2
    "running", "ventilation", "cleaning" -> 3
    "cooldown", "shutting_down" -> 4
    else -> -1
}

/**
 * The five-stage strip under the dial (mockup `.phase`): finished stages filled with the accent, the
 * current one in the second accent with a pulsing ring.
 */
@Composable
fun PhaseTracker(phase: String?, modifier: Modifier = Modifier) {
    val t = LocalHeaterTokens.current
    val calm = LocalCalm.current
    val now = phaseStep(phase)
    val pulse = loopProgress(1600, calm)
    val d = LocalDensity.current
    val bw = remember(d) { with(d) { 2.dp.toPx() } }
    val edgeStroke = remember(bw) { Stroke(bw) }
    val stepNames = remember(phase) {
        Steps.mapIndexed { i, n ->
            when {
                i == 0 && phase == "priming" -> "Priming"
                i == 0 && phase == "waiting" -> "Waiting"
                i == 3 && phase == "ventilation" -> "Fan only"
                i == 3 && phase == "cleaning" -> "Clean-out"
                else -> n
            }
        }
    }
    val label = if (now >= 0) "Phase: ${stepNames[now]}" else "Phase: ${phase ?: "unknown"}"
    Box(modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = label }) {
        // the connecting rail
        Box(Modifier.align(Alignment.TopCenter).padding(horizontal = 8.dp).padding(top = 6.dp).fillMaxWidth(0.8f).height(2.dp).background(t.line))
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
          CapText(max(1f, maxWidth / 5 / 52.dp)) {         // "Cool-down" is 50 dp at the normal text size
           Row(Modifier.fillMaxWidth()) {
            stepNames.forEachIndexed { i, name ->
                val done = i < now
                val isNow = i == now
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Canvas(Modifier.size(14.dp).graphicsLayer {}) {
                        val r = 7.dp.toPx()                       // 14 dp dot
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val fill = if (isNow) t.accent2 else if (done) t.accent else t.surface
                        val edge = if (isNow) t.accent2 else if (done) t.accent else t.line
                        if (isNow && !calm) {
                            val p = pulse.value
                            val ringR = r + (4f + 4f * p).dp.toPx()
                            val a = 0.30f * (1f - p)
                            drawCircle(t.accent2.copy(alpha = a.coerceAtLeast(0f)), radius = ringR, center = c)
                        }
                        drawCircle(fill, radius = r, center = c)
                        drawCircle(edge, radius = r - bw / 2f, center = c, style = edgeStroke)
                    }
                    Text(
                        name,
                        style = TextStyle(
                            color = if (isNow) t.text else t.muted,
                            fontFamily = t.fonts.body,
                            fontWeight = if (isNow) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = 9.5.sp,
                            letterSpacing = 0.sp,
                        ),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
           }
          }
        }
    }
}
