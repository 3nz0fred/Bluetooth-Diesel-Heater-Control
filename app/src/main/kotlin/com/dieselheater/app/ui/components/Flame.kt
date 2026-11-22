package com.dieselheater.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dieselheater.app.ui.theme.LocalCalm
import com.dieselheater.app.ui.theme.LocalHeaterTokens

/** The mockup's flame (`#flame` symbol, viewBox 40x48) as Compose paths, built once. */
private class FlamePaths {
    val outer = Path().apply {
        moveTo(20f, 2f)
        relativeCubicTo(3f, 9f, 14f, 14f, 14f, 28f)
        arcTo(Rect(6f, 16f, 34f, 44f), 0f, 180f, false)           // a14 14 0 0 1 -28 0 (centre 20,30)
        relativeCubicTo(0f, -7f, 4f, -11f, 7f, -15f)
        relativeCubicTo(1f, 5f, 3f, 7f, 5f, 8f)
        relativeCubicTo(-1f, -8f, 0f, -15f, 2f, -21f)
        close()
    }
    val inner = Path().apply {
        moveTo(20f, 26f)
        relativeCubicTo(2f, 4f, 6f, 6f, 6f, 11f)
        arcTo(Rect(14f, 31f, 26f, 43f), 0f, 180f, false)          // a6 6 0 0 1 -12 0 (centre 20,37)
        relativeCubicTo(0f, -3f, 2f, -5f, 3f, -7f)
        relativeCubicTo(1f, 2f, 2f, 3f, 3f, 3f)
        relativeCubicTo(-1f, -3f, -1f, -5f, 0f, -7f)
        close()
    }
}

private val FlameStroke = Stroke(width = 2.5f, join = StrokeJoin.Round)
private val FlameColdStops = arrayOf(0f to Color(0xFFD93D3D), 0.55f to Color(0xFFEC6534), 1f to Color(0xFFF0C040))
private val InnerFlame = Color(0xFFFFF3C4).copy(alpha = 0.85f)

/**
 * Animated flame. Normal themes: gradient fill; Neon: outlined with a filled core and a glow.
 * Flickers (scale / rotate, 1.1 s ease-in-out, alternating) unless [LocalCalm].
 */
@Composable
fun Flame(modifier: Modifier = Modifier, size: Dp = 36.dp) {
    val t = LocalHeaterTokens.current
    val calm = LocalCalm.current
    val paths = remember { FlamePaths() }
    val glow = remember { GlowStyle(baseWidth = 2.5f, spread = 5f, cap = StrokeCap.Round) }
    val p = loopProgress(1100, calm, reverse = true, ease = true)
    val brush = remember { Brush.verticalGradient(*FlameColdStops, startY = 48f, endY = 0f) }
    Canvas(modifier.size(size * (40f / 48f), size).graphicsLayer {}) {
        val k = this.size.height / 48f
        val f = p.value
        // keyframes: 0% (1,1,-2deg) -> 50% (.94,1.08,2deg) -> 100% (1.04,.95,-1deg)
        val sx: Float; val sy: Float; val rot: Float
        if (f < 0.5f) { val u = f * 2; sx = 1f + (0.94f - 1f) * u; sy = 1f + (1.08f - 1f) * u; rot = -2f + 4f * u }
        else { val u = (f - 0.5f) * 2; sx = 0.94f + 0.10f * u; sy = 1.08f - 0.13f * u; rot = 2f - 3f * u }
        // transform-origin 50% 100%: the flame's foot
        scale(k, k, pivot = Offset.Zero) {
            val local = Offset(20f, 48f)
            scale(sx, sy, pivot = local) {
                rotate(rot, pivot = local) {
                    if (t.isNeon) {
                        val c = t.neonGlow
                        glowLayers(glow, enabled = true) { s, a -> drawPath(paths.outer, c.copy(alpha = a * 0.9f), style = s) }
                        drawPath(paths.inner, c.copy(alpha = 0.9f))
                    } else {
                        drawPath(paths.outer, brush)
                        drawPath(paths.inner, InnerFlame)
                    }
                }
            }
        }
    }
}

/** A glow plug heating up: dull body, coil tip pulsing orange (white-hot core). */
@Composable
fun GlowPlug(modifier: Modifier = Modifier, size: Dp = 36.dp) {
    val t = LocalHeaterTokens.current
    val calm = LocalCalm.current
    val p = loopProgress(900, calm, reverse = true, ease = true)
    val coreBrush = remember { Brush.radialGradient(listOf(Color(0xFFFFF3C4), Color(0xFFFF8A3D), Color.Transparent)) }
    Canvas(modifier.size(size * (30f / 36f), size).graphicsLayer {}) {
        val w = this.size.width
        val h = this.size.height
        val pulse = if (calm) 1f else 0.55f + 0.45f * p.value
        val hot = if (t.isNeon) t.neonGlow else Color(0xFFFF7A2B)
        // body
        val bodyW = w * 0.34f
        drawRoundRect(t.muted.copy(alpha = 0.55f), Offset((w - bodyW) / 2f, h * 0.05f), Size(bodyW, h * 0.55f),
            androidx.compose.ui.geometry.CornerRadius(bodyW * 0.3f))
        // glowing tip halo
        val c = Offset(w / 2f, h * 0.76f)
        drawCircle(hot.copy(alpha = 0.18f * pulse), radius = w * 0.62f, center = c)
        drawCircle(hot.copy(alpha = 0.32f * pulse), radius = w * 0.42f, center = c)
        // coil
        drawRoundRect(hot.copy(alpha = pulse), Offset(w / 2f - bodyW * 0.45f, h * 0.58f), Size(bodyW * 0.9f, h * 0.3f),
            androidx.compose.ui.geometry.CornerRadius(bodyW * 0.45f))
        drawCircle(Color(0xFFFFF3C4).copy(alpha = pulse), radius = w * 0.12f, center = c)
    }
}

/** A four-blade fan: spins at one turn per second unless calm. */
@Composable
fun SpinningFan(modifier: Modifier = Modifier, size: Dp = 36.dp) {
    val t = LocalHeaterTokens.current
    val calm = LocalCalm.current
    val spin = loopProgress(1000, calm)
    val blade = remember {
        Path().apply {
            // one blade, pointing up from the hub, as a leaf
            moveTo(0f, -0.1f)
            cubicTo(0.45f, -0.35f, 0.45f, -0.85f, 0f, -1f)
            cubicTo(-0.25f, -0.8f, -0.25f, -0.35f, 0f, -0.1f)
            close()
        }
    }
    val glow = remember { GlowStyle(baseWidth = 1.5f, spread = 4f) }
    Canvas(modifier.size(size).graphicsLayer {}) {
        val r = this.size.minDimension / 2f * 0.95f
        val colour = if (t.isNeon) t.neonAccent else t.cold
        val centre = Offset(this.size.width / 2f, this.size.height / 2f)
        rotate(spin.value * 360f, pivot = centre) {
            for (i in 0 until 4) {
                rotate(i * 90f, pivot = centre) {
                    translate(centre.x, centre.y) {
                        scale(r, r, pivot = Offset.Zero) {
                            if (t.isNeon) {
                                glowLayers(glow, enabled = true) { _, a -> drawPath(blade, colour.copy(alpha = a * 0.5f)) }
                            }
                            drawPath(blade, colour.copy(alpha = 0.9f))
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
 */
@Composable
fun PhaseGlyph(phase: String?, mode: String?, modifier: Modifier = Modifier, size: Dp = 36.dp) {
    Box(modifier.size(size)) {
        when {
            phase == "ignition" -> GlowPlug(size = size)
            phase == "cooldown" || phase == "ventilation" || phase == "shutting_down" -> SpinningFan(size = size)
            phase == "running" && mode == "ventilation" -> SpinningFan(size = size)
            phase == "running" -> Flame(size = size)
            else -> Unit
        }
    }
}
