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
import androidx.compose.ui.graphics.Color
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

private val HaloColours = listOf(
    Color(0xFFFFB547), Color(0xFFFF5E7E), Color(0xFFB83CFF), Color(0xFF3A8BFF), Color(0xFF3FF2C1), Color(0xFFFFB547),
)

/** 57 tick marks of the neon dial in the mockup's 240-unit viewBox: x1,y1,x2,y2 each. */
private val TickLines: FloatArray = FloatArray(57 * 4).also { a ->
    for (i in 0..56) {
        val ang = (START_DEG + i * SWEEP_DEG / 56f) * PI.toFloat() / 180f
        val r1 = if (i % 7 != 0) 109f else 105f
        val r2 = 113f
        a[i * 4] = 120f + r1 * cos(ang); a[i * 4 + 1] = 120f + r1 * sin(ang)
        a[i * 4 + 2] = 120f + r2 * cos(ang); a[i * 4 + 3] = 120f + r2 * sin(ang)
    }
}

private fun fraction(v: Double?, lo: Int, hi: Int): Float =
    if (v == null || hi <= lo) 0f else ((v - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f)

private fun fmt1(v: Double) = "%.1f".format(v)

/**
 * The heater dial (mockup `.dial`): a 270 deg arc whose value is the room temperature within [range]
 * (cold -> amber -> ember gradient; Colourful gradient + turning rainbow halo; Neon glow arc, 57-tick HUD
 * scale, a dashed ring turning against the clock, glitching centre number). The target notch sits at
 * [target]; in `level` [mode] an inner ring shows [level] within [levelRange]. The middle shows the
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
    onTargetCommit: ((Double) -> Unit)? = null,
    onTargetCancel: (() -> Unit)? = null,
    pending: Boolean = false,
) {
    val t = LocalHeaterTokens.current
    val calm = LocalCalm.current
    val thermostat = mode == "temperature"
    val valueFrac = fraction(room, range.first, range.last)
    val targetFrac = if (thermostat && target != null) fraction(target, range.first, range.last) else null
    val levelFrac = if (mode == "level" && level != null) fraction(level.toDouble(), levelRange.first, levelRange.last) else null

    val animFrac: State<Float> =
        if (calm) rememberUpdatedState(valueFrac) else animateFloatAsState(valueFrac, tween(500), label = "arc")
    val spinRing = loopProgress(14000, calm)
    val halo = loopProgress(8000, calm)
    val burning = phase == "running" && mode != "ventilation"
    val intensity = if (level != null) fraction(level.toDouble(), levelRange.first, levelRange.last).coerceIn(0.1f, 1f) else 0.6f
    val animating = phase == "running" || phase == "ignition" || phase == "cooldown" || phase == "ventilation" || phase == "shutting_down"
    val clock = rememberAnimClock(calm || !animating, speed = if (burning) 0.8f + 0.9f * intensity else 1f)
    val hair = with(LocalDensity.current) { 1.dp.toPx() }

    val desc = buildString {
        append(if (room != null) "Room temperature ${DialMath.formatTemp(room, unit)} degrees" else "No temperature reading")
        if (thermostat && target != null) append(", target ${DialMath.formatTarget(target, unit)} degrees")
        if (mode == "level" && level != null) append(", level $level")
    }
    val dragState = rememberUpdatedState(onTargetDrag)
    val commitState = rememberUpdatedState(onTargetCommit)
    val cancelState = rememberUpdatedState(onTargetCancel)
    val unitState = rememberUpdatedState(unit)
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
        val dash = remember(k) { PathEffect.dashPathEffect(floatArrayOf(4f * k, 10f * k)) }
        val neonGlowStyle = remember(k) { GlowStyle(10f * k, 5f * k) }
        val trackStroke = remember(k, t.isNeon) { Stroke((if (t.isNeon) 10f else 14f) * k, cap = StrokeCap.Round) }
        val ringStroke = remember(k) { Stroke(6f * k, cap = StrokeCap.Round) }
        val dashStroke = remember(k, hair) { Stroke(hair, pathEffect = dash) }
        val notchStroke = remember(k, pending) {
            if (pending) Stroke(4f * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f * k, 4f * k))) else Stroke(4f * k)
        }
        val arcBrush = remember(t.arcStops, t.isColourful, k) {
            val st = t.arcStops
            Brush.linearGradient(
                0f to st[0], (if (t.isColourful) 0.5f else 0.55f) to st[1], 1f to st[2],
                start = Offset(24f * k, 216f * k), end = Offset(216f * k, 24f * k),
            )
        }
        val glassRimStroke = remember(k) { Stroke(1.5f * k) }
        val glassSpecStroke = remember(k) { Stroke(2.4f * k, cap = StrokeCap.Round) }
        val glassRimBrush = remember(t.isDark, k) {
            val stops = if (t.isDark) {
                arrayOf(0f to Color(0x4DFFFFFF), 0.45f to Color(0x12FFFFFF), 1f to Color(0x3838BDF8))
            } else {
                arrayOf(0f to Color(0x99FFFFFF), 0.45f to Color(0x26FFFFFF), 1f to Color(0x400EA5E9))
            }
            Brush.linearGradient(*stops, start = Offset(7f * k, 7f * k), end = Offset(233f * k, 233f * k))
        }
        val glassSpecBrush = remember(t.isDark, k) {
            val hi = if (t.isDark) Color(0x52FFFFFF) else Color(0x99FFFFFF)
            Brush.linearGradient(0f to Color.Transparent, 0.5f to hi, 1f to Color.Transparent, start = Offset(10f * k, 120f * k), end = Offset(120f * k, 10f * k))
        }
        val glassCounterBrush = remember(t.isDark, k) {
            val prism = if (t.isDark) Color(0x3838BDF8) else Color(0x450EA5E9)
            Brush.linearGradient(0f to Color.Transparent, 0.5f to prism, 1f to Color.Transparent, start = Offset(230f * k, 120f * k), end = Offset(120f * k, 230f * k))
        }

        // Colourful: the conic halo, blurred, turning (8 s)
        if (t.isColourful) {
            val sweep = remember { Brush.sweepGradient(HaloColours) }
            Canvas(
                Modifier
                    .requiredSize(maxWidth * 1.5f)       // roomy canvas: the blur must not be clipped to a box
                    .graphicsLayer { alpha = if (calm) 0.25f else 0.45f }
                    .blur(26.dp * sc, BlurredEdgeTreatment.Unbounded),
            ) { rotate(halo.value * 360f) { drawCircle(sweep, radius = size.width / 1.5f * 100f / 236f) } }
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
                                val r = size.width * 96f / 240f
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
            // ---- neon HUD: dashed ring (turns against the clock) and tick scale ----
            if (t.isNeon) {
                if (!calm) {
                    // thin dashed ring outside the scale, turning slowly against the clock
                    rotate(-spinRing.value * 360f, pivot = c) {
                        drawCircle(t.neonAccent.copy(alpha = 0.35f), radius = 118f * k, center = c, style = dashStroke)
                    }
                }
                val tickCol = t.neonAccent.copy(alpha = 0.5f)
                for (i in 0..56) {
                    drawLine(tickCol, Offset(TickLines[i * 4] * k, TickLines[i * 4 + 1] * k),
                        Offset(TickLines[i * 4 + 2] * k, TickLines[i * 4 + 3] * k), strokeWidth = hair)
                }
            }
            if (t.isGlass) {
                val lensTl = Offset(7f * k, 7f * k)
                val lensSz = Size(226f * k, 226f * k)
                drawCircle(glassRimBrush, radius = 113f * k, center = c, style = glassRimStroke)
                drawArc(glassSpecBrush, 190f, 95f, false, lensTl, lensSz, style = glassSpecStroke)
                drawArc(glassCounterBrush, 15f, 80f, false, lensTl, lensSz, style = glassSpecStroke)
            }
            val arcTopLeft = Offset(24f * k, 24f * k)
            val arcSize = Size(192f * k, 192f * k)
            val track = if (t.isNeon) t.neonAccent.copy(alpha = 0.18f) else t.line
            drawArc(track, START_DEG, SWEEP_DEG, false, arcTopLeft, arcSize, style = trackStroke)
            // ---- value arc ----
            val sweepNow = SWEEP_DEG * animFrac.value
            if (sweepNow > 0.01f || room != null) {
                val s = maxOf(sweepNow, 0.01f)
                if (t.isNeon) {
                    glowLayers(neonGlowStyle, enabled = !calm) { st, a -> drawArc(t.neonGlow.copy(alpha = a), START_DEG, s, false, arcTopLeft, arcSize, style = st) }
                } else {
                    drawArc(arcBrush, START_DEG, s, false, arcTopLeft, arcSize, style = trackStroke)
                }
            }
            // ---- level ring (level mode) ----
            if (levelFrac != null) {
                val ringTl = Offset(40f * k, 40f * k)
                val ringSz = Size(160f * k, 160f * k)
                drawArc(track, START_DEG, SWEEP_DEG, false, ringTl, ringSz, style = ringStroke)
                drawArc(t.accent2, START_DEG, SWEEP_DEG * levelFrac, false, ringTl, ringSz, style = ringStroke)
            }
            // ---- target notch ----
            if (targetFrac != null) {
                val ang = (START_DEG + SWEEP_DEG * targetFrac) * PI.toFloat() / 180f
                val p = Offset(c.x + 96f * k * cos(ang), c.y + 96f * k * sin(ang))
                if (t.isNeon) {
                    if (!calm) drawCircle(t.accent.copy(alpha = 0.14f), radius = 16f * k, center = p)
                }
                drawCircle(t.bg, radius = 11f * k, center = p)
                drawCircle(if (pending) t.accent.copy(alpha = 0.6f) else t.accent, radius = 11f * k, center = p, style = notchStroke)
            }
        }

        // ---- centre ----
        Column(
            Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            PhaseGlyph(phase, mode, size = (46f * sc).dp, modifier = Modifier.padding(bottom = (2f * sc).dp), intensity = intensity, clock = clock)
            CentreTemperature(room, unit, t, sc, calm)
            Text(
                text = when {
                    room == null -> "No reading"
                    t.isNeon -> "Room temperature".uppercase()
                    else -> "Room temperature"
                },
                style = TextStyle(
                    color = t.muted, fontFamily = if (t.isNeon) t.fonts.display else t.fonts.body,
                    fontSize = (if (t.isNeon) 9f else 12f).times(sc).sp,
                    letterSpacing = if (t.isNeon) 0.25f.times(9f * sc).sp else 0.sp,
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
                        fontFamily = if (t.isNeon) t.fonts.display else t.fonts.body,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = (if (t.isNeon) 11f else 12f).times(sc).sp,
                        letterSpacing = if (t.isNeon) 0.04f.times(11f * sc).sp else 0.sp,
                        lineHeight = (15f * sc).sp,
                        shadow = if (t.isNeon) androidx.compose.ui.graphics.Shadow(t.neonAccent, Offset.Zero, (if (calm) 3f else 5f) * sc) else null,
                    ),
                    textAlign = TextAlign.Center,
                )
            }
        }

        if (burning) Sparks(Modifier.fillMaxSize(), originY = 0.36f, intensity = intensity, clock = clock)     // from the flame, above the digits
    }
}

/** The big number: Inter 700 54 (Orbitron 900 46 with glitch layers in Neon) and a raised ° sign. */
@Composable
private fun CentreTemperature(room: Double?, unit: String, t: HeaterTokens, sc: Float, calm: Boolean) {
    val body = if (room != null) fmt1(DialMath.toDisplay(room, unit)) else "--.-"
    val big = (if (t.isNeon) 46f else 54f) * sc
    val text: AnnotatedString = buildAnnotatedString {
        append(body)
        withStyle(SpanStyle(fontSize = (22f * sc).sp, baselineShift = BaselineShift.Superscript, color = t.text.copy(alpha = if (t.isNeon) 1f else 0.8f))) { append("°") }
    }
    val style = TextStyle(
        color = if (t.isNeon && t.isDark) Color.White else t.text,
        fontFamily = if (t.isNeon) t.fonts.display else t.fonts.body,
        fontWeight = if (t.isNeon) FontWeight.Black else FontWeight.Bold,
        fontSize = big.sp,
        letterSpacing = if (t.isNeon) 0.sp else (-0.02f * big).sp,
        lineHeight = big.sp,
    )
    if (t.isNeon && room != null) GlitchText(text, style, t.neonGlow, t.neonAccent, calm)
    else Text(text, style = style, textAlign = TextAlign.Center)
}
