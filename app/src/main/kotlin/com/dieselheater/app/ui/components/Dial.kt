package com.dieselheater.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.theme.HeaterTokens
import com.dieselheater.app.ui.DialMath
import com.dieselheater.app.ui.DragTracker
import com.dieselheater.app.ui.theme.LocalCalm
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private const val START_DEG = DialMath.START_DEG
private const val SWEEP_DEG = DialMath.SWEEP_DEG

/** 57 tick marks around the dial in its 240-unit coordinate system: x1,y1,x2,y2 each. */
private const val TICKS = 57
private val TickLines: FloatArray = FloatArray(TICKS * 4).also { a ->
    for (i in 0 until TICKS) {
        val ang = (START_DEG + i * SWEEP_DEG / (TICKS - 1)) * PI.toFloat() / 180f
        val r1 = if (i % 7 != 0) 105f else 101f
        a[i * 4] = 120f + r1 * cos(ang); a[i * 4 + 1] = 120f + r1 * sin(ang)
        a[i * 4 + 2] = 120f + 115f * cos(ang); a[i * 4 + 3] = 120f + 115f * sin(ang)
    }
}

private fun fraction(v: Double?, lo: Int, hi: Int): Float =
    if (v == null || hi <= lo) 0f else ((v - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f)

private fun fmt1(v: Double) = "%.1f".format(v)

/**
 * The heater dial: a ring of ticks lit up to the room temperature within [range], from cold to hot, with a fine arc
 * inside it up to the [target]. In `level` [mode] the arc shows [level] within [levelRange]. The middle shows the
 * [phase] animation (flame / glow plug / fan) and embers rise while it burns. Dragging the arc calls
 * [onTargetDrag] with the whole-degree target under the finger (clamped to [range]; whole degrees F when [unit]
 * is "F", see [DialMath]); a drag only starts on the notch, so scrolling past the dial never changes the target,
 * and [onTargetCommit] is called with the last value when the finger lifts. Readings are degrees C; [unit] only
 * decides how they are shown.
 *
 * Every animation stops under `LocalCalm`.
 */
@Composable
fun Dial(
    room: Double?,
    target: Double?,
    range: IntRange,
    mode: String?,
    levelRange: IntRange,
    level: Int?,
    phase: String?,
    onTargetDrag: ((Double) -> Unit)? = null,
    modifier: Modifier = Modifier,
    unit: String = "C",
    stepUnit: String = unit,
    onTargetCommit: ((Double) -> Unit)? = null,
    onTargetCancel: (() -> Unit)? = null,
    pending: Boolean = false,
) {
    val t = LocalHeaterTokens.current
    val calm = LocalCalm.current
    val thermostat = mode == "temperature" || mode == "start_stop"
    val valueFrac = fraction(room, range.first, range.last)
    val targetFrac = if (thermostat && target != null) fraction(target, range.first, range.last) else null
    val levelFrac = if (mode == "level" && level != null) fraction(level.toDouble(), levelRange.first, levelRange.last) else null

    val animFrac: State<Float> =
        if (calm) rememberUpdatedState(valueFrac) else animateFloatAsState(valueFrac, tween(500), label = "arc")
    val burning = phase == "running" && mode != "ventilation"
    val intensity = if (level != null) fraction(level.toDouble(), levelRange.first, levelRange.last).coerceIn(0.1f, 1f) else 0.6f
    val animating = phase == "running" || phase == "cleaning" || phase == "ignition" || phase == "cooldown" || phase == "ventilation" || phase == "shutting_down"
    val clock = rememberAnimClock(calm || !animating, speed = if (burning) 0.8f + 0.9f * intensity else 1f)

    val desc = buildString {
        append(if (room != null) "Room temperature ${DialMath.formatTemp(room, unit)} degrees" else "No temperature reading")
        if (thermostat && target != null) append(", target ${DialMath.formatTarget(target, unit)} degrees")
        if (mode == "level" && level != null) append(", level $level")
    }
    val dragState = rememberUpdatedState(onTargetDrag)
    val commitState = rememberUpdatedState(onTargetCommit)
    val cancelState = rememberUpdatedState(onTargetCancel)
    val unitState = rememberUpdatedState(stepUnit)
    val targetFracState = rememberUpdatedState(targetFrac)
    val haptics = LocalHapticFeedback.current

    BoxWithConstraints(
        modifier
            .widthIn(max = 320.dp)
            .fillMaxWidth()
            .aspectRatio(1f)
            .semantics { contentDescription = desc }
            .testTag("dial"),
        contentAlignment = Alignment.Center,
    ) {
        val sc = maxWidth.value / 236f           // everything in the mockup is sized for a 236 px dial
        val k = with(LocalDensity.current) { maxWidth.toPx() } / 240f     // viewBox unit -> px
        val arcStroke = remember(k) { Stroke(3.5f * k, cap = StrokeCap.Round) }
        val notchStroke = remember(k, pending) {
            if (pending) Stroke(4f * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f * k, 4f * k))) else Stroke(4f * k)
        }
        val heat = remember(t.arcStops) {
            List(TICKS) { i ->
                val f = i / (TICKS - 1f)
                if (f < 0.5f) lerp(t.arcStops[0], t.arcStops[1], f * 2f) else lerp(t.arcStops[1], t.arcStops[2], f * 2f - 1f)
            }
        }

        if (burning) HeatShimmer(Modifier.fillMaxSize(), intensity, clock)

        Canvas(
            Modifier
                .fillMaxSize()
                .graphicsLayer {}
                .pointerInput(range, mode) {
                    val drag = DragTracker()
                    detectDragGestures(
                        onDragStart = { start ->
                            // only a grab on the notch drags it (Windows: pointerdown on #targetMark)
                            val tf = targetFracState.value
                            var grabbed = false
                            if (dragState.value != null && thermostat && tf != null) {
                                val c = Offset(size.width / 2f, size.height / 2f)
                                val ang = (START_DEG + SWEEP_DEG * tf) * PI.toFloat() / 180f
                                val r = size.width * 90f / 240f
                                val notch = Offset(c.x + r * cos(ang), c.y + r * sin(ang))
                                grabbed = (start - notch).getDistance() <= size.width * 36f / 240f
                            }
                            drag.begin(grabbed)
                        },
                        onDragEnd = { drag.end()?.let { v -> commitState.value?.invoke(v) } },
                        onDragCancel = { if (drag.cancel()) cancelState.value?.invoke() },
                    ) { change, _ ->
                        val cb = dragState.value
                        if (cb != null && thermostat && drag.isActive) {
                            change.consume()
                            val c = Offset(size.width / 2f, size.height / 2f)
                            val a = Math.toDegrees(atan2((change.position.y - c.y).toDouble(), (change.position.x - c.x).toDouble())).toFloat()
                            val v = DialMath.targetFromAngle(a, range, unitState.value)
                            if (drag.move(v)) {
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)   // a tick per step
                                cb(v)
                            }
                        }
                    }
                },
        ) {
            val c = Offset(120f * k, 120f * k)
            // ---- ticks, lit up to the room temperature ----
            val lit = if (room == null) -1f else animFrac.value * (TICKS - 1)
            for (i in 0 until TICKS) {
                val o = i * 4
                drawLine(
                    if (i <= lit) heat[i] else t.track, Offset(TickLines[o] * k, TickLines[o + 1] * k), Offset(TickLines[o + 2] * k, TickLines[o + 3] * k),
                    strokeWidth = (if (i % 7 == 0) 3f else 2f) * k, cap = StrokeCap.Round,
                )
            }
            // ---- the fine arc: the target, or the level ----
            val arcTopLeft = Offset(30f * k, 30f * k)
            val arcSize = Size(180f * k, 180f * k)
            val setFrac = targetFrac ?: levelFrac
            if (setFrac != null) drawArc(heat[(setFrac * (TICKS - 1)).toInt()], START_DEG, maxOf(0.01f, SWEEP_DEG * setFrac), false, arcTopLeft, arcSize, style = arcStroke)
            // ---- target notch ----
            if (targetFrac != null) {
                val ang = (START_DEG + SWEEP_DEG * targetFrac) * PI.toFloat() / 180f
                val p = Offset(c.x + 90f * k * cos(ang), c.y + 90f * k * sin(ang))
                drawCircle(t.bg, radius = 11f * k, center = p)
                drawCircle(if (pending) t.accent.copy(alpha = 0.6f) else t.accent, radius = 11f * k, center = p, style = notchStroke)
            }
        }

        // ---- centre ----
        CapText(1.3f) { Column(
            Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            PhaseGlyph(phase, mode, size = (46f * sc).dp, modifier = Modifier.padding(bottom = (2f * sc).dp), intensity = intensity, clock = clock)
            CentreTemperature(room, unit, t, sc, calm)
            Text(
                text = when {
                    room == null -> "No reading"
                    else -> "Room temperature"
                },
                style = TextStyle(
                    color = t.muted, fontFamily = t.fonts.body,
                    fontSize = (12f).times(sc).sp,
                    letterSpacing = 0.sp,
                ),
                textAlign = TextAlign.Center,
            )
            val targetLine = DialMath.targetLine(mode, target, level, unit, pending)
            if (targetLine != null) {
                Text(
                    text = targetLine,
                    modifier = Modifier.padding(top = (6f * sc).dp),
                    style = TextStyle(
                        color = t.accentText,
                        fontFamily = t.fonts.body,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = (12f).times(sc).sp,
                        letterSpacing = 0.sp,
                        lineHeight = (15f * sc).sp,
                        shadow = null,
                    ),
                    textAlign = TextAlign.Center,
                )
            }
        } }

        if (burning) Sparks(Modifier.fillMaxSize(), originY = 0.36f, intensity = intensity, clock = clock)     // from the flame, above the digits
    }
}

/** The big number: Inter 700 54 and a raised ° sign. */
@Composable
private fun CentreTemperature(room: Double?, unit: String, t: HeaterTokens, sc: Float, calm: Boolean) {
    val body = if (room != null) fmt1(DialMath.toDisplay(room, unit)) else "--.-"
    val big = (54f) * sc
    val text: AnnotatedString = buildAnnotatedString {
        append(body)
        withStyle(SpanStyle(fontSize = (22f * sc).sp, baselineShift = BaselineShift.Superscript, color = t.text.copy(alpha = 0.8f))) { append("°") }
    }
    val style = TextStyle(
        color = t.text,
        fontFamily = t.fonts.body,
        fontWeight = FontWeight.Bold,
        fontSize = big.sp,
        letterSpacing = (-0.02f * big).sp,
        lineHeight = big.sp,
    )
    Text(text, style = style, textAlign = TextAlign.Center)
}
