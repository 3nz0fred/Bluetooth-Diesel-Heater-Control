package com.dieselheater.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dieselheater.app.ui.theme.HeaterTokens
import com.dieselheater.app.ui.theme.LocalCalm
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

// ---------------------------------------------------------------------------------------------
// Shared animation helpers
// ---------------------------------------------------------------------------------------------

/**
 * A free-running clock in seconds, advanced once per frame by `real time x speed` (so a speed change
 * never makes the animation jump). It does not run at all when [calm]. Read `.value` only inside draw
 * lambdas: then just that layer is redrawn each frame and nothing recomposes.
 */
@Composable
internal fun rememberAnimClock(calm: Boolean, speed: Float = 1f): State<Float> {
    val time = remember { mutableFloatStateOf(0f) }
    val sp = rememberUpdatedState(speed)
    LaunchedEffect(calm) {
        if (calm) return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameNanos { n ->
                if (last != 0L) time.floatValue += (n - last) / 1e9f * sp.value
                last = n
            }
        }
    }
    return time
}

internal fun fract(x: Float): Float = x - floor(x)

/** Smooth pseudo-noise in -1..1 made of three incommensurate sines. */
internal fun wob(t: Float, a: Float, b: Float, c: Float, seed: Float = 0f): Float =
    sin(t * a + seed) * 0.5f + sin(t * b + 1.7f + seed * 1.3f) * 0.3f + sin(t * c + 4.1f - seed) * 0.2f

private val TwoPi = (2.0 * PI).toFloat()

// ---------------------------------------------------------------------------------------------
// Flame
// ---------------------------------------------------------------------------------------------

/** The mockup's flame (`#flame` symbol, viewBox 40x48) as Compose paths: the static (calm) icon. */
private class FlamePaths {
    val outer = Path().apply {
        moveTo(20f, 2f)
        relativeCubicTo(3f, 9f, 14f, 14f, 14f, 28f)
        arcTo(Rect(6f, 16f, 34f, 44f), 0f, 180f, false)
        relativeCubicTo(0f, -7f, 4f, -11f, 7f, -15f)
        relativeCubicTo(1f, 5f, 3f, 7f, 5f, 8f)
        relativeCubicTo(-1f, -8f, 0f, -15f, 2f, -21f)
        close()
    }
    val inner = Path().apply {
        moveTo(20f, 26f)
        relativeCubicTo(2f, 4f, 6f, 6f, 6f, 11f)
        arcTo(Rect(14f, 31f, 26f, 43f), 0f, 180f, false)
        relativeCubicTo(0f, -3f, 2f, -5f, 3f, -7f)
        relativeCubicTo(1f, 2f, 2f, 3f, 3f, 3f)
        relativeCubicTo(-1f, -3f, -1f, -5f, 0f, -7f)
        close()
    }
}

/** Per-theme colours of the live flame. */
private class FlameLook(t: HeaterTokens) {
    val neon = t.isNeon
    val light = !t.isDark && !t.isNeon && !t.isColourful
    val top: Color; val mid: Color; val bottom: Color
    val bloom: Color; val bloomAlpha: Float; val outline: Color?
    init {
        when {
            t.isNeon -> {
                top = t.neonAccent; mid = t.neonGlow; bottom = t.neonGlow
                bloom = t.neonGlow; bloomAlpha = 0.30f; outline = null
            }
            t.isColourful -> {
                top = Color(0xFFFFEB70); mid = Color(0xFFFF7A59); bottom = Color(0xFFFF2D8A)
                bloom = Color(0xFFFF4DA6); bloomAlpha = 0.50f; outline = null
            }
            light -> {
                top = Color(0xFFFFC21A); mid = Color(0xFFF26B1D); bottom = Color(0xFFD62F1F)
                bloom = Color(0xFFFF8A3D); bloomAlpha = 0.16f; outline = Color(0xFFA3221A)
            }
            else -> {
                top = Color(0xFFFFE27A); mid = Color(0xFFFF8A2B); bottom = Color(0xFFE0391F)
                bloom = Color(0xFFFF7A2B); bloomAlpha = 0.55f; outline = null
            }
        }
    }
}

private class FlameScratch {
    val main = Path(); val left = Path(); val right = Path(); val mid = Path(); val core = Path()
}

/** A flame tongue standing on [baseY]: half-width [hw], height [h], tip pushed sideways by [lean]. */
private fun Path.tongue(bx: Float, baseY: Float, hw: Float, h: Float, lean: Float) {
    reset()
    moveTo(bx - hw, baseY)
    cubicTo(bx - hw * 1.15f, baseY - h * 0.40f, bx - hw * 0.35f + lean * 0.35f, baseY - h * 0.72f, bx + lean, baseY - h)
    cubicTo(bx + hw * 0.35f + lean * 0.35f, baseY - h * 0.62f, bx + hw * 1.15f, baseY - h * 0.38f, bx + hw, baseY)
    cubicTo(bx + hw * 0.6f, baseY + hw * 0.55f, bx - hw * 0.6f, baseY + hw * 0.55f, bx - hw, baseY)
    close()
}

private val HotWhite = Color(0xFFFFF6D6)

/**
 * The burning flame: three noise-swayed tongues, a hot core, a heat gradient and a soft bloom, taller and
 * faster with [intensity] (0..1, the heater level). Light: crisp with a thin outline. Dark: warm glow.
 * Colourful: vivid pink -> yellow with a halo. Neon: electric outline tongues with glow and a scan flicker.
 * Calm: a static, simplified flame icon: no motion, no glow.
 */
@Composable
fun Flame(
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    intensity: Float = 0.6f,
    clock: State<Float> = rememberAnimClock(LocalCalm.current),
) {
    val t = LocalHeaterTokens.current
    val calm = LocalCalm.current
    if (calm) {
        StaticFlame(modifier, size, t)
        return
    }
    val look = remember(t) { FlameLook(t) }
    val scratch = remember { FlameScratch() }
    val inten = animateFloatAsState(intensity.coerceIn(0f, 1f), tween(700), label = "flameLevel")
    val heat = remember(look) { Brush.verticalGradient(0f to look.top, 0.45f to look.mid, 1f to look.bottom, startY = 6f, endY = 46f) }
    val bloomBrush = remember(look) { Brush.radialGradient(listOf(look.bloom, Color.Transparent), center = Offset(20f, 32f), radius = 34f) }
    val glow = remember { GlowStyle(baseWidth = 1.4f, spread = 3.6f, cap = StrokeCap.Round) }
    val thin = remember { Stroke(1.2f, join = StrokeJoin.Round) }
    Canvas(modifier.size(size * (40f / 48f), size).graphicsLayer {}) {
        val k = this.size.height / 48f
        val tt = clock.value
        val lv = inten.value
        val tall = 27f + 13f * lv
        val baseY = 45f
        val sway = 3.2f + 2.4f * lv
        scale(k, k, pivot = Offset.Zero) {
            val flick = 0.85f + 0.15f * (0.5f + 0.5f * wob(tt, 9f, 14f, 23f, 2f))
            // bloom behind everything
            drawCircle(bloomBrush, radius = 34f, center = Offset(20f, 32f), alpha = look.bloomAlpha * (0.6f + 0.4f * lv) * flick)

            val lean = sway * wob(tt, 2.3f, 3.7f, 6.1f)
            scratch.main.tongue(20f, baseY, 8.6f + 2.6f * lv, tall * (1f + 0.07f * wob(tt, 5.2f, 8.3f, 12f, 1f)), lean)
            scratch.left.tongue(12.5f, baseY, 5.4f, tall * 0.66f * (1f + 0.12f * wob(tt, 6.1f, 9.7f, 13f, 3f)), -2.5f + sway * 1.1f * wob(tt, 3.1f, 4.9f, 7.7f, 5f))
            scratch.right.tongue(27.5f, baseY, 5.2f, tall * 0.58f * (1f + 0.12f * wob(tt, 5.7f, 8.9f, 14f, 7f)), 2.5f + sway * 1.1f * wob(tt, 3.5f, 5.3f, 8.1f, 9f))
            scratch.mid.tongue(20f, baseY, 5.4f + 1.5f * lv, tall * 0.62f * (1f + 0.08f * wob(tt, 7.1f, 10f, 15f, 4f)), lean * 0.55f)
            scratch.core.tongue(20f, baseY + 0.5f, 2.9f + 0.8f * lv, tall * 0.34f * (1f + 0.1f * wob(tt, 8.1f, 12f, 17f, 6f)), lean * 0.25f)

            if (look.neon) {
                // electric outlines in the neon colours, a filled hot core, scan flicker
                val dip = if (fract(tt * 0.37f) > 0.96f) 0.55f else 1f
                val g = look.mid
                glowLayers(glow, enabled = true) { s, a -> drawPath(scratch.left, g.copy(alpha = a * 0.7f * dip), style = s) }
                glowLayers(glow, enabled = true) { s, a -> drawPath(scratch.right, g.copy(alpha = a * 0.7f * dip), style = s) }
                glowLayers(glow, enabled = true) { s, a -> drawPath(scratch.main, g.copy(alpha = a * dip), style = s) }
                drawPath(scratch.mid, look.top.copy(alpha = 0.9f * dip), style = thin)
                drawPath(scratch.core, look.top.copy(alpha = 0.95f * dip))
                val y = baseY - fract(tt * 0.55f) * tall
                drawLine(look.top.copy(alpha = 0.55f), Offset(10f, y), Offset(30f, y), 0.8f)
            } else {
                drawPath(scratch.left, heat, alpha = 0.85f)
                drawPath(scratch.right, heat, alpha = 0.85f)
                drawPath(scratch.main, heat, alpha = 0.95f)
                look.outline?.let { drawPath(scratch.main, it, style = thin) }
                drawPath(scratch.mid, lerp(look.top, look.mid, 0.25f), alpha = 0.95f)
                drawPath(scratch.core, HotWhite)
            }
        }
    }
}

/** Calm flame: the plain mockup icon, flat fill (Neon: a plain outline), no glow, no motion. */
@Composable
private fun StaticFlame(modifier: Modifier, size: Dp, t: HeaterTokens) {
    val paths = remember { FlamePaths() }
    val brush = remember { Brush.verticalGradient(0f to Color(0xFFF0C040), 0.45f to Color(0xFFEC6534), 1f to Color(0xFFD93D3D), startY = 0f, endY = 48f) }
    val stroke = remember { Stroke(width = 2.2f, join = StrokeJoin.Round) }
    Canvas(modifier.size(size * (40f / 48f), size).graphicsLayer {}) {
        val k = this.size.height / 48f
        scale(k, k, pivot = Offset.Zero) {
            if (t.isNeon) {
                drawPath(paths.outer, t.neonGlow, style = stroke)
                drawPath(paths.inner, t.neonGlow)
            } else {
                drawPath(paths.outer, brush)
                drawPath(paths.inner, HotWhite.copy(alpha = 0.85f))
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Glow plug (ignition)
// ---------------------------------------------------------------------------------------------

private const val PLUG_SPARKS = 8
private val PlugSparkCos = FloatArray(PLUG_SPARKS) { cos(Math.toRadians((-160.0 + it * 140.0 / (PLUG_SPARKS - 1)))).toFloat() }
private val PlugSparkSin = FloatArray(PLUG_SPARKS) { sin(Math.toRadians((-160.0 + it * 140.0 / (PLUG_SPARKS - 1)))).toFloat() }

/**
 * A glow plug heating up: metal body, a coil that pulses from dull orange to white-hot, an expanding
 * heat ring and little sparks. Calm: the same plug, static, with a plain hot coil.
 */
@Composable
fun GlowPlug(modifier: Modifier = Modifier, size: Dp = 36.dp, clock: State<Float> = rememberAnimClock(LocalCalm.current)) {
    val t = LocalHeaterTokens.current
    val calm = LocalCalm.current
    val hot = if (t.isNeon) t.neonGlow else Color(0xFFFF7A2B)
    val white = if (t.isNeon) t.neonAccent else HotWhite
    val halo = remember(hot) { Brush.radialGradient(listOf(hot, Color.Transparent), center = Offset.Zero, radius = 1f) }
    Canvas(modifier.size(size * (30f / 36f), size).graphicsLayer {}) {
        val w = this.size.width
        val h = this.size.height
        val tt = clock.value
        val pulse = if (calm) 1f else 0.5f + 0.5f * sin(tt * 5.6f)
        val bodyW = w * 0.34f
        val bx = (w - bodyW) / 2f
        // metal body + nut
        drawRoundRect(t.muted.copy(alpha = 0.55f), Offset(bx, h * 0.04f), Size(bodyW, h * 0.56f), CornerRadius(bodyW * 0.3f))
        drawRoundRect(t.text.copy(alpha = 0.18f), Offset(bx + bodyW * 0.15f, h * 0.06f), Size(bodyW * 0.2f, h * 0.5f), CornerRadius(bodyW * 0.1f))
        drawRoundRect(t.muted.copy(alpha = 0.8f), Offset(bx - bodyW * 0.18f, h * 0.34f), Size(bodyW * 1.36f, h * 0.1f), CornerRadius(1.5f))
        val c = Offset(w / 2f, h * 0.76f)
        if (!calm) {
            // halo + expanding heat ring
            val hr = w * (0.5f + 0.3f * pulse)
            translate(c.x, c.y) { scale(hr, hr, pivot = Offset.Zero) { drawCircle(halo, radius = 1f, center = Offset.Zero, alpha = 0.55f * (0.5f + 0.5f * pulse)) } }
            val u = fract(tt * 1.1f)
            drawCircle(hot.copy(alpha = 0.5f * (1f - u)), radius = w * (0.22f + 0.55f * u), center = c, style = Stroke(w * 0.03f))
        }
        // coil
        val coilCol = if (calm) hot else lerp(hot.copy(alpha = 0.75f), white, pulse * 0.65f)
        val cw = bodyW * 0.9f
        drawRoundRect(coilCol, Offset(w / 2f - cw / 2f, h * 0.58f), Size(cw, h * 0.3f), CornerRadius(cw / 2f))
        if (!calm) {
            for (i in 0 until 3) {
                val y = h * (0.64f + i * 0.07f)
                drawLine(t.bg.copy(alpha = 0.35f), Offset(w / 2f - cw / 2f, y), Offset(w / 2f + cw / 2f, y), w * 0.018f)
            }
            drawCircle(white.copy(alpha = 0.5f + 0.5f * pulse), radius = w * 0.1f, center = c)
            // sparks flying off the tip
            for (i in 0 until PLUG_SPARKS) {
                val s = fract(tt * (1.7f + 0.13f * i) + i * 0.37f)
                val reach = w * (0.15f + 0.6f * s) * (0.8f + 0.1f * (i % 3))
                val tail = reach - w * 0.14f * (1f - s)
                val a = Offset(c.x + PlugSparkCos[i] * reach, c.y + PlugSparkSin[i] * reach * 0.9f)
                val b = Offset(c.x + PlugSparkCos[i] * tail, c.y + PlugSparkSin[i] * tail * 0.9f)
                drawLine(white.copy(alpha = 1f - s), a, b, w * 0.03f, StrokeCap.Round)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Fan (cool-down / ventilation)
// ---------------------------------------------------------------------------------------------

/** A four-blade fan spinning with motion trails; calm: a static fan icon. */
@Composable
fun SpinningFan(modifier: Modifier = Modifier, size: Dp = 36.dp, clock: State<Float> = rememberAnimClock(LocalCalm.current)) {
    val t = LocalHeaterTokens.current
    val calm = LocalCalm.current
    val blade = remember {
        Path().apply {
            moveTo(0f, -0.1f)
            cubicTo(0.45f, -0.35f, 0.45f, -0.85f, 0f, -1f)
            cubicTo(-0.25f, -0.8f, -0.25f, -0.35f, 0f, -0.1f)
            close()
        }
    }
    val glow = remember { GlowStyle(baseWidth = 1.2f, spread = 3.2f) }
    Canvas(modifier.size(size).graphicsLayer {}) {
        val r = this.size.minDimension / 2f * 0.95f
        val colour = if (t.isNeon) t.neonAccent else t.cold
        val centre = Offset(this.size.width / 2f, this.size.height / 2f)
        val angle = if (calm) 0f else clock.value * 450f
        if (!calm) {
            // air swirl + trailing ghost blades
            rotate(angle, pivot = centre) {
                drawArc(colour.copy(alpha = 0.22f), -20f, 100f, false, Offset(centre.x - r, centre.y - r), Size(r * 2f, r * 2f), style = Stroke(r * 0.05f, cap = StrokeCap.Round))
                drawArc(colour.copy(alpha = 0.14f), 160f, 100f, false, Offset(centre.x - r, centre.y - r), Size(r * 2f, r * 2f), style = Stroke(r * 0.05f, cap = StrokeCap.Round))
            }
            for (j in 4 downTo 1) {
                rotate(angle - j * 13f, pivot = centre) {
                    for (i in 0 until 4) rotate(i * 90f, pivot = centre) {
                        translate(centre.x, centre.y) { scale(r, r, pivot = Offset.Zero) { drawPath(blade, colour.copy(alpha = 0.20f - j * 0.035f)) } }
                    }
                }
            }
        }
        rotate(angle, pivot = centre) {
            for (i in 0 until 4) {
                rotate(i * 90f, pivot = centre) {
                    translate(centre.x, centre.y) {
                        scale(r, r, pivot = Offset.Zero) {
                            if (t.isNeon && !calm) glowLayers(glow, enabled = true) { _, a -> drawPath(blade, colour.copy(alpha = a * 0.4f)) }
                            drawPath(blade, colour.copy(alpha = 0.92f))
                        }
                    }
                }
            }
        }
        drawCircle(t.text, radius = r * 0.13f, center = centre)
    }
}

/**
 * What the dial shows in its middle for a heater [phase] (core phase names): flame while burning, a glow
 * plug while igniting, a spinning fan while cooling / ventilating, nothing (but the same space) otherwise.
 * [intensity] (0..1) is the heater level; [clock] is the shared animation clock.
 */
@Composable
fun PhaseGlyph(
    phase: String?,
    mode: String?,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    intensity: Float = 0.6f,
    clock: State<Float> = rememberAnimClock(LocalCalm.current),
) {
    Box(modifier.size(size), contentAlignment = Alignment.BottomCenter) {
        when {
            phase == "ignition" -> GlowPlug(size = size, clock = clock)
            phase == "cooldown" || phase == "ventilation" || phase == "shutting_down" -> SpinningFan(size = size, clock = clock)
            phase == "running" && mode == "ventilation" -> SpinningFan(size = size, clock = clock)
            phase == "running" -> Flame(size = size, intensity = intensity, clock = clock)
            else -> Unit
        }
    }
}
