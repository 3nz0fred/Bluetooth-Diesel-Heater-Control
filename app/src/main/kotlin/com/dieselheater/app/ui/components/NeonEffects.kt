package com.dieselheater.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Canvas as GfxCanvas
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import com.dieselheater.app.ui.theme.HeaterTokens
import com.dieselheater.app.ui.theme.LocalCalm
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.app.ui.theme.colourfulGlows
import com.dieselheater.app.ui.theme.colourfulLightGlows
import com.dieselheater.app.ui.theme.glassGlows
import com.dieselheater.app.ui.theme.glassLightGlows
import androidx.compose.ui.graphics.Matrix
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A 0..1 sawtooth over [periodMs] (or a triangle when [reverse]); constant 0 while calm so nothing
 * is scheduled at all. Read it inside draw / graphicsLayer lambdas so only that layer redraws.
 */
@Composable
internal fun loopProgress(periodMs: Int, calm: Boolean, reverse: Boolean = false, ease: Boolean = false): State<Float> {
    if (calm) return remember { mutableFloatStateOf(0f) }
    val t = rememberInfiniteTransition(label = "loop")
    return t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(periodMs, easing = if (ease) FastOutSlowInEasing else LinearEasing),
            if (reverse) RepeatMode.Reverse else RepeatMode.Restart,
        ),
        label = "p",
    )
}

/**
 * Cheap neon glow: the same stroke drawn four times, widest and faintest first. Strokes are built once
 * (per size) so drawing allocates nothing.
 */
@Stable
internal class GlowStyle(baseWidth: Float, spread: Float, cap: StrokeCap = StrokeCap.Round) {
    val strokes: Array<Stroke> = arrayOf(
        Stroke(baseWidth + spread * 2.0f, cap = cap),
        Stroke(baseWidth + spread * 1.1f, cap = cap),
        Stroke(baseWidth + spread * 0.45f, cap = cap),
        Stroke(baseWidth, cap = cap),
    )
    val alphas = floatArrayOf(0.10f, 0.16f, 0.30f, 1f)
}

internal inline fun DrawScope.glowLayers(glow: GlowStyle, enabled: Boolean, draw: (Stroke, Float) -> Unit) {
    val from = if (enabled) 0 else glow.strokes.lastIndex
    for (i in from..glow.strokes.lastIndex) draw(glow.strokes[i], glow.alphas[i])
}

/**
 * Soft coloured halo around a shape: outline stroked at growing widths, behind the content. The outline
 * and strokes are built once per size (drawWithCache), so drawing allocates nothing. The modifier is
 * always applied (just inert when [enabled] is false) so the modifier chain keeps its shape across themes.
 */
internal fun Modifier.neonGlow(color: Color, spread: Dp, shape: Shape, enabled: Boolean = true): Modifier =
    drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val s = spread.toPx()
        val strokes = arrayOf(Stroke(s * 2f), Stroke(s * 1.2f), Stroke(s * 0.6f))
        val colours = arrayOf(color.copy(alpha = 0.07f), color.copy(alpha = 0.12f), color.copy(alpha = 0.2f))
        onDrawBehind {
            if (enabled) for (i in strokes.indices) drawOutline(outline, colours[i], style = strokes[i])
        }
    }

/**
 * The centre temperature of the Neon theme. Restrained: a steady glow, and only rarely (about every 9 s,
 * for ~0.15 s) a thin cyan / magenta split jumps 2 dp sideways. The plain white digits are always drawn,
 * the tinted layers are slices of the same digits, so the number stays readable at every instant.
 * Calm: just the digits with a small glow, nothing moves.
 */
@Composable
internal fun GlitchText(
    text: AnnotatedString,
    style: TextStyle,
    n1: Color,
    n2: Color,
    calm: Boolean,
    modifier: Modifier = Modifier,
) {
    val d = LocalDensity.current
    val two = with(d) { 2.dp.toPx() }
    val glowPx = with(d) { (if (calm) 6.dp else 12.dp).toPx() }
    if (calm) {
        Text(text, modifier, style = style.copy(shadow = androidx.compose.ui.graphics.Shadow(n1, Offset.Zero, glowPx)), textAlign = TextAlign.Center)
        return
    }
    val g1 = loopProgress(9000, calm)
    val g2 = loopProgress(11000, calm)
    Box(modifier) {
        Text(text, style = style.copy(shadow = androidx.compose.ui.graphics.Shadow(n1, Offset.Zero, glowPx)), textAlign = TextAlign.Center)
        Text(
            text, style = style.copy(color = n2), textAlign = TextAlign.Center,
            modifier = Modifier
                .graphicsLayer {
                    translationX = if (g1.value >= 0.985f) -two else 0f
                    alpha = if (g1.value >= 0.985f) 0.65f else 0f
                }
                .drawWithContent { clipRect(top = 0f, bottom = size.height * 0.40f) { this@drawWithContent.drawContent() } },
        )
        Text(
            text, style = style.copy(color = n1), textAlign = TextAlign.Center,
            modifier = Modifier
                .graphicsLayer {
                    translationX = if (g2.value >= 0.987f) two else 0f
                    alpha = if (g2.value >= 0.987f) 0.65f else 0f
                }
                .drawWithContent { clipRect(top = size.height * 0.55f, bottom = size.height) { this@drawWithContent.drawContent() } },
        )
    }
}
/** Repeating 1-px line tile for the scanline overlay; rebuilt only when the density changes. */
private fun scanlineBitmap(periodPx: Int, thicknessPx: Int, colour: Color): ImageBitmap {
    val bmp = ImageBitmap(1, periodPx)
    val c = GfxCanvas(bmp)
    val p = Paint().apply { this.color = colour }
    c.drawRect(0f, 0f, 1f, thicknessPx.toFloat(), p)
    return bmp
}

private const val AMBIENT_ORBIT_MS = 18000
private const val GLASS_BLUR_DP = 42
private const val PRISM_ANGLE_DEG = -32f
private const val CYBER_GRID_MAJOR_STEP = 4

/**
 * Whole-screen backdrop behind all content:
 *  - Light / Dark: pure flat `drawRect(t.bg)`.
 *  - Colourful (Dark & Light): drifting multi-orb aurora glows (frozen when `calm`).
 *  - Glass (Dark & Light): drifting liquid-glass bokeh orbits + diagonal crystal prism light streaks behind `blur(42.dp)` (frozen when `calm`).
 *  - Neon (Dark & Light): corner holographic washes, visible cyber grid (34 dp) and drifting scanlines when `!calm`.
 * It is the FIRST layer under the content, so the scanlines can never be drawn over the E-STOP, the
 * fault banner or a stale tag.
 */
@Composable
fun HeaterBackdrop(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val t = LocalHeaterTokens.current
    val calm = LocalCalm.current
    val ambientDrift = loopProgress(AMBIENT_ORBIT_MS, calm || !(t.isColourful || t.isGlass))
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .then(if (t.isColourful) Modifier.testTag("backdrop_colourful") else Modifier)
                .then(if (t.isGlass) Modifier.testTag("backdrop_glass").blur(GLASS_BLUR_DP.dp) else Modifier)
                .heaterBackground(t, calm, ambientDrift),
        )
        if (t.isNeon && !calm) ScanlineLayer(t.neonAccent, t.isDark)
        content()
    }
}

private class AuroraOrb(
    val baseX: Float,
    val baseY: Float,
    val rx: Float,
    val ry: Float,
    val ampX: Float,
    val ampY: Float,
    val phaseOffset: Float,
    val dir: Float,
    val brush: Brush,
)

private class PrismStreak(
    val baseX: Float,
    val width: Float,
    val ampX: Float,
    val brush: Brush,
)

private fun Modifier.heaterBackground(t: HeaterTokens, calm: Boolean, ambientDrift: State<Float>): Modifier = this
    .graphicsLayer {}      // rasterised into its own layer so animations above do not force rebuilds
    .drawWithCache {
        val w = size.width
        val h = size.height
        val step = 34.dp.toPx()
        val hair = 1.dp.toPx()
        val majorHair = hair * 1.25f
        val n1 = t.neonGlow
        val n2 = t.neonAccent
        val gridColour = if (t.isDark) n2 else t.accentText

        val neonBottomWash = if (t.isNeon) {
            Brush.verticalGradient(0.45f to Color.Transparent, 1f to n1.copy(alpha = if (calm) 0.12f else 0.20f))
        } else null
        val neonCornerWashes = if (t.isNeon) {
            val r = maxOf(w, h) * 0.72f
            val tlAlpha = if (calm) 0.13f else if (t.isDark) 0.22f else 0.20f
            val brAlpha = if (calm) 0.14f else if (t.isDark) 0.24f else 0.20f
            val trAlpha = if (calm) 0.06f else 0.10f
            listOf(
                Offset.Zero to Brush.radialGradient(listOf(n2.copy(alpha = tlAlpha), Color.Transparent), center = Offset.Zero, radius = r),
                Offset(w, h) to Brush.radialGradient(listOf(n1.copy(alpha = brAlpha), Color.Transparent), center = Offset(w, h), radius = r),
                Offset(w, 0f) to Brush.radialGradient(listOf(n1.copy(alpha = trAlpha), Color.Transparent), center = Offset(w, 0f), radius = r * 0.75f),
            )
        } else emptyList()
        val minorV = gridColour.copy(alpha = if (t.isDark) 0.12f else 0.13f)
        val majorV = gridColour.copy(alpha = if (t.isDark) 0.22f else 0.22f)
        val minorH = gridColour.copy(alpha = if (t.isDark) 0.09f else 0.10f)
        val majorH = gridColour.copy(alpha = if (t.isDark) 0.17f else 0.17f)

        val gl = when {
            t.isGlass && t.isDark -> glassGlows
            t.isGlass -> glassLightGlows
            t.isDark -> colourfulGlows
            else -> colourfulLightGlows
        }
        val orbs = if (t.isColourful || t.isGlass) {
            fun orb(
                bx: Float, by: Float, rx: Float, ry: Float,
                ax: Float, ay: Float, phase: Float, dir: Float, c: Color,
            ) = AuroraOrb(
                bx, by, rx, ry, ax, ay, phase, dir,
                Brush.radialGradient(listOf(c, Color.Transparent), center = Offset.Zero, radius = rx.coerceAtLeast(1f)),
            )
            buildList {
                add(orb(w * 0.04f, h * 0.04f, w * 0.66f, h * 0.44f, w * 0.14f, h * 0.08f, 0f, 1f, gl[0].peak))
                add(orb(w * 0.96f, h * 0.30f, w * 0.60f, h * 0.40f, w * 0.12f, h * 0.10f, 2.1f, -1f, gl[1].peak))
                add(orb(w * 0.50f, h * 0.98f, w * 0.62f, h * 0.42f, w * 0.16f, h * 0.08f, 4.2f, 1f, gl[2].peak))
                if (t.isGlass) {
                    add(orb(w * 0.28f, h * 0.46f, w * 0.34f, h * 0.26f, w * 0.15f, h * 0.12f, 1.0f, 1f, gl[0].colour.copy(alpha = gl[0].strength * 0.55f)))
                    add(orb(w * 0.72f, h * 0.64f, w * 0.32f, h * 0.25f, w * 0.14f, h * 0.11f, 3.5f, -1f, gl[1].colour.copy(alpha = gl[1].strength * 0.55f)))
                    add(orb(w * 0.48f, h * 0.24f, w * 0.28f, h * 0.22f, w * 0.12f, h * 0.10f, 5.1f, 1f, gl[2].colour.copy(alpha = gl[2].strength * 0.60f)))
                } else {
                    add(orb(w * 0.35f, h * 0.52f, w * 0.42f, h * 0.30f, w * 0.14f, h * 0.10f, 1.3f, 1f, gl[1].colour.copy(alpha = gl[1].strength * 0.45f)))
                    add(orb(w * 0.70f, h * 0.72f, w * 0.38f, h * 0.28f, w * 0.12f, h * 0.09f, 3.9f, -1f, gl[0].colour.copy(alpha = gl[0].strength * 0.38f)))
                }
            }
        } else emptyList()

        val prismStreaks = if (t.isGlass) {
            val streakHi = if (t.isDark) 0.11f else 0.40f
            val streakTint = if (t.isDark) 0.13f else 0.18f
            val w1 = (w * 0.34f).coerceAtLeast(1f)
            val w2 = (w * 0.24f).coerceAtLeast(1f)
            listOf(
                PrismStreak(
                    w * 0.18f, w1, w * 0.06f,
                    Brush.horizontalGradient(
                        0f to Color.Transparent,
                        0.38f to Color.White.copy(alpha = streakHi),
                        0.68f to gl[0].colour.copy(alpha = streakTint),
                        1f to Color.Transparent,
                        startX = 0f, endX = w1,
                    ),
                ),
                PrismStreak(
                    w * 0.58f, w2, -w * 0.05f,
                    Brush.horizontalGradient(
                        0f to Color.Transparent,
                        0.40f to gl[2].colour.copy(alpha = streakTint * 0.85f),
                        0.72f to Color.White.copy(alpha = streakHi * 0.75f),
                        1f to Color.Transparent,
                        startX = 0f, endX = w2,
                    ),
                ),
            )
        } else emptyList()

        onDrawBehind {
            drawRect(t.bg)
            if (orbs.isNotEmpty()) {
                val angle = if (calm) 0f else ambientDrift.value * 2f * PI.toFloat()
                for (o in orbs) {
                    val theta = angle * o.dir + o.phaseOffset
                    val cx = o.baseX + if (calm) 0f else o.ampX * cos(theta)
                    val cy = o.baseY + if (calm) 0f else o.ampY * sin(theta)
                    translate(cx, cy) {
                        scale(1f, o.ry / o.rx, pivot = Offset.Zero) {
                            drawCircle(o.brush, radius = o.rx, center = Offset.Zero)
                        }
                    }
                }
            }
            if (prismStreaks.isNotEmpty()) {
                val angle = if (calm) 0f else ambientDrift.value * 2f * PI.toFloat()
                val streakShift = if (calm) 0f else sin(angle)
                val bandHeight = h * 2.2f
                val bandTop = -h * 0.6f
                rotate(PRISM_ANGLE_DEG, pivot = Offset(w * 0.5f, h * 0.5f)) {
                    for (s in prismStreaks) {
                        translate(left = s.baseX + s.ampX * streakShift) {
                            drawRect(s.brush, topLeft = Offset(0f, bandTop), size = Size(s.width, bandHeight))
                        }
                    }
                }
            }
            if (neonBottomWash != null) {
                for ((_, washBrush) in neonCornerWashes) drawRect(washBrush)
                drawRect(neonBottomWash)
                var col = 0
                var x = 0f
                while (x < w) {
                    val major = col % CYBER_GRID_MAJOR_STEP == 0
                    drawLine(if (major) majorV else minorV, Offset(x, 0f), Offset(x, h), if (major) majorHair else hair)
                    x += step
                    col++
                }
                var row = 0
                var y = 0f
                while (y < h) {
                    val major = row % CYBER_GRID_MAJOR_STEP == 0
                    drawLine(if (major) majorH else minorH, Offset(0f, y), Offset(w, y), if (major) majorHair else hair)
                    y += step
                    row++
                }
            }
        }
    }

/**
 * Neon only, never when calm: a very faint fine-line tile plus one soft bright band that sweeps down the
 * screen every 9 s. Both sit BEHIND the content, so text stays crisp.
 */
@Composable
private fun ScanlineLayer(colour: Color, dark: Boolean) {
    val d = LocalDensity.current
    val period = with(d) { 4.dp.toPx() }.roundToInt().coerceAtLeast(3)
    val scanColour = if (dark) Color.White.copy(alpha = 0.022f) else Color(0xFF0F0921).copy(alpha = 0.025f)
    val shader = remember(period, dark) {
        ImageShader(scanlineBitmap(period, 1, scanColour), TileMode.Repeated, TileMode.Repeated)
    }
    val brush = remember(shader) { ShaderBrush(shader) }
    val band = with(d) { 48.dp.toPx() }
    val bandBrush = remember(band, colour) {
        Brush.verticalGradient(0f to Color.Transparent, 0.9f to colour.copy(alpha = 0.06f), 1f to colour.copy(alpha = 0.12f), startY = 0f, endY = band)
    }
    val sweep = loopProgress(9000, calm = false)
    Canvas(Modifier.fillMaxSize().graphicsLayer {}) {
        drawRect(brush)
        translate(0f, -band + sweep.value * (size.height + band)) { drawRect(bandBrush, size = Size(size.width, band)) }
    }
}