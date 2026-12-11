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
import com.dieselheater.app.ui.theme.glassGlows
import androidx.compose.ui.graphics.Matrix
import kotlin.math.roundToInt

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

/**
 * Whole-screen backdrop behind all content:
 *  - Light / Dark: flat bg.
 *  - Colourful: the three radial glows of the mockup over #1b1036.
 *  - Neon: black, glowing grid (34 dp), bottom magenta wash and slowly drifting scanlines.
 * It is the FIRST layer under the content, so the scanlines can never be drawn over the E-STOP, the
 * fault banner or a stale tag.
 */
@Composable
fun HeaterBackdrop(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val t = LocalHeaterTokens.current
    val calm = LocalCalm.current
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .then(if (t.isColourful) Modifier.testTag("backdrop_colourful") else Modifier)
                .then(if (t.isGlass) Modifier.testTag("backdrop_glass").blur(36.dp) else Modifier)
                .heaterBackground(t, calm),
        )
        if (t.isNeon && !calm) ScanlineLayer(t.neonAccent)
        content()
    }
}

private fun Modifier.heaterBackground(t: HeaterTokens, calm: Boolean): Modifier = this
    .graphicsLayer {}      // static: rasterised once into its own layer, never re-drawn by animations above it
    .drawWithCache {
        val w = size.width
        val h = size.height
        val step = 34.dp.toPx()
        val hair = 1.dp.toPx()
        val n1 = t.neonGlow
        val n2 = t.neonAccent
        val wash = if (t.isNeon) Brush.verticalGradient(0.6f to Color.Transparent, 1f to n1.copy(alpha = if (calm) 0.07f else 0.12f)) else null
        val v = n2.copy(alpha = 0.07f)
        val hz = n2.copy(alpha = 0.05f)
        // colourful: radial-gradient(120% 80% at 0% 0%, violet, transparent 55%) etc. (elliptical)
        class Glow(val cx: Float, val cy: Float, val rx: Float, val ry: Float, val brush: Brush)
        val glows = if (t.isColourful || t.isGlass) {
            fun g(cx: Float, cy: Float, rx: Float, ry: Float, c: Color) =
                Glow(cx, cy, rx, ry, Brush.radialGradient(listOf(c, Color.Transparent), center = Offset.Zero, radius = rx))
            val gl = if (t.isGlass) glassGlows else colourfulGlows
            listOf(
                g(0f, 0f, w * 1.2f * 0.55f, h * 0.8f * 0.55f, gl[0].peak),
                g(w, h * 0.3f, w * 1.2f * 0.5f, h * 0.8f * 0.5f, gl[1].peak),
                g(w * 0.5f, h * 1.1f, w * 1.0f * 0.6f, h * 0.7f * 0.6f, gl[2].peak),
            )
        } else emptyList()
        onDrawBehind {
            drawRect(t.bg)
            for (g in glows) {
                translate(g.cx, g.cy) {
                    scale(1f, g.ry / g.rx, pivot = Offset.Zero) { drawCircle(g.brush, radius = g.rx, center = Offset.Zero) }
                }
            }
            if (wash != null) {
                drawRect(wash)
                var x = 0f
                while (x < w) { drawLine(v, Offset(x, 0f), Offset(x, h), hair); x += step }
                var y = 0f
                while (y < h) { drawLine(hz, Offset(0f, y), Offset(w, y), hair); y += step }
            }
        }
    }

/**
 * Neon only, never when calm: a very faint fine-line tile plus one soft bright band that sweeps down the
 * screen every 9 s. Both sit BEHIND the content, so text stays crisp.
 */
@Composable
private fun ScanlineLayer(colour: Color) {
    val d = LocalDensity.current
    val period = with(d) { 4.dp.toPx() }.roundToInt().coerceAtLeast(3)
    val shader = remember(period) {
        ImageShader(scanlineBitmap(period, 1, Color.White.copy(alpha = 0.022f)), TileMode.Repeated, TileMode.Repeated)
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