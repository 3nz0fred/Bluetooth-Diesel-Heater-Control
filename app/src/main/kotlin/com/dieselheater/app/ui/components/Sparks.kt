package com.dieselheater.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import com.dieselheater.app.ui.theme.LocalCalm
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val MAX_EMBERS = 18

/** Fixed per-ember randomness (deterministic hash), computed once. */
private object EmberSeeds {
    private fun rnd(i: Int, salt: Int): Float {
        val v = sin(i * 12.9898f + salt * 78.233f) * 43758.547f
        return v - kotlin.math.floor(v)
    }
    val phase = FloatArray(MAX_EMBERS) { rnd(it, 1) }
    val speed = FloatArray(MAX_EMBERS) { rnd(it, 2) }
    val size = FloatArray(MAX_EMBERS) { rnd(it, 3) }
    val drift = FloatArray(MAX_EMBERS) { (rnd(it, 4) - 0.5f) * 44f }
    val wobFreq = FloatArray(MAX_EMBERS) { 2f + rnd(it, 5) * 4f }
}

/**
 * Embers rising from the flame while the heater burns: each has its own speed, size, sideways wander and
 * fade, and the number and reach grow with [intensity] (0..1). Neon draws them as small squares.
 * Draws nothing at all when calm. Fill the dial's box with it.
 */
@Composable
fun Sparks(modifier: Modifier = Modifier, originY: Float = 0.5f, intensity: Float = 0.6f, clock: State<Float>) {
    val calm = LocalCalm.current
    if (calm) return
    val t = LocalHeaterTokens.current
    val light = !t.isDark && !t.isNeon && !t.isColourful
    val hot = if (t.isNeon) t.neonAccent else if (light) Color(0xFFFF9A1F) else Color(0xFFFFD36A)
    val cool = if (t.isNeon) t.neonGlow else if (t.isColourful) Color(0xFFFF2D8A) else if (light) Color(0xFFD62F1F) else Color(0xFFFF4D2D)
    val inten = androidx.compose.runtime.rememberUpdatedState(intensity.coerceIn(0f, 1f))
    Canvas(modifier.graphicsLayer {}) {
        val d = density
        val cx = size.width / 2f
        val cy = size.height * originY
        val tt = clock.value
        val lv = inten.value
        val count = (5 + 12 * lv).toInt().coerceAtMost(MAX_EMBERS)
        for (i in 0 until count) {
            val sp = EmberSeeds.speed[i]
            val u = fract(tt * (0.20f + 0.26f * sp) * (0.8f + 0.4f * lv) + EmberSeeds.phase[i])
            val rise = (55f + 60f * lv) * (0.7f + 0.5f * sp)
            val y = cy + (10f - rise * u) * d
            val x = cx + (EmberSeeds.drift[i] * u + sin(tt * EmberSeeds.wobFreq[i] + EmberSeeds.phase[i] * 6.28f) * 6f * u) * d
            val fadeIn = if (u < 0.1f) u / 0.1f else 1f
            val rem = 1f - u
            val a = fadeIn * rem * rem * 1.3f
            val r = (0.9f + 1.7f * EmberSeeds.size[i]) * (1f - 0.55f * u) * d
            val col = lerp(hot, cool, u)
            val c = Offset(x, y)
            if (t.isNeon) {
                val s = r * 1.6f
                drawRect(col.copy(alpha = a.coerceIn(0f, 1f)), Offset(x - s / 2f, y - s / 2f), Size(s, s))
            } else {
                if (!light) drawCircle(col.copy(alpha = (a * 0.22f).coerceIn(0f, 1f)), radius = r * 3.2f, center = c)
                drawCircle(col.copy(alpha = a.coerceIn(0f, 1f)), radius = r, center = c)
            }
        }
    }
}

private const val SHIMMER_STEPS = 96
private val ShimmerCos = FloatArray(SHIMMER_STEPS + 1) { cos(it * 2.0 * PI / SHIMMER_STEPS).toFloat() }
private val ShimmerSin = FloatArray(SHIMMER_STEPS + 1) { sin(it * 2.0 * PI / SHIMMER_STEPS).toFloat() }

/**
 * Heat haze behind the dial while it burns: a warm glow pulsing inside the arc and (outside Neon) two
 * faintly wobbling rings, like air over a hot surface. Strength follows [intensity]. Not drawn when calm.
 * Draw it FIRST in the dial box (it is in the dial's 240-unit coordinate system).
 */
@Composable
fun HeatShimmer(modifier: Modifier = Modifier, intensity: Float = 0.6f, clock: State<Float>) {
    val calm = LocalCalm.current
    if (calm) return
    val t = LocalHeaterTokens.current
    val light = !t.isDark && !t.isNeon && !t.isColourful
    val warm = if (t.isNeon) t.neonGlow else if (t.isColourful) Color(0xFFFF4DA6) else Color(0xFFFF8A2B)
    val gain = if (light) 0.5f else if (t.isNeon) 0.6f else 1f
    val brush = remember(warm) {
        Brush.radialGradient(0f to Color.Transparent, 0.55f to Color.Transparent, 0.9f to warm, 1f to Color.Transparent, center = Offset(120f, 120f), radius = 112f)
    }
    val ring = remember { Path() }
    val stroke = remember { Stroke(1.1f, join = StrokeJoin.Round) }
    val inten = androidx.compose.runtime.rememberUpdatedState(intensity.coerceIn(0f, 1f))
    Canvas(modifier.graphicsLayer {}) {
        val k = size.width / 240f
        val tt = clock.value
        val lv = inten.value
        val pulse = 0.5f + 0.5f * sin(tt * 2.4f)
        scale(k, k, pivot = Offset.Zero) {
            drawCircle(brush, radius = 112f, center = Offset(120f, 120f), alpha = (0.14f + 0.22f * lv) * (0.65f + 0.35f * pulse) * gain)
            if (!t.isNeon) {
                for (r in 0 until 2) {
                    ring.reset()
                    val base = 113.5f - r * 1.6f
                    val amp = (0.5f + 0.8f * lv) * (1f - 0.3f * r)
                    for (s in 0..SHIMMER_STEPS) {
                        val ang = s * 2f * PI.toFloat() / SHIMMER_STEPS
                        val rr = base + amp * sin(7f * ang + tt * (1.9f + r * 0.7f) + r * 2f) + amp * 0.6f * sin(3f * ang - tt * 1.3f)
                        val px = 120f + rr * ShimmerCos[s]
                        val py = 120f + rr * ShimmerSin[s]
                        if (s == 0) ring.moveTo(px, py) else ring.lineTo(px, py)
                    }
                    ring.close()
                    drawPath(ring, warm.copy(alpha = (0.10f + 0.16f * lv) * (1f - 0.35f * r) * gain), style = stroke)
                }
            }
        }
    }
}
