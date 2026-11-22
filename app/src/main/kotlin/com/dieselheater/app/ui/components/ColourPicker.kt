package com.dieselheater.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** The arithmetic of the colour picker (pure, so it can be tested on the JVM). Hue 0..360, saturation and value 0..1. */
object ColourMath {
    /** `#rrggbb` or `rrggbb` (any case) -> an opaque colour, or null. */
    fun parseHex(s: String): Color? {
        val t = s.trim().removePrefix("#")
        if (t.length != 6 || !t.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return Color(0xFF000000.toInt() or t.toInt(16))
    }

    /** Lower-case `#rrggbb`, the form the settings file stores. */
    fun toHex(c: Color): String = "#%02x%02x%02x".format(channel(c.red), channel(c.green), channel(c.blue))

    private fun channel(f: Float): Int = (f * 255f).roundToInt().coerceIn(0, 255)

    fun fromHsv(h: Float, s: Float, v: Float): Color {
        val hh = ((h % 360f) + 360f) % 360f
        val c = v * s
        val x = c * (1f - kotlin.math.abs((hh / 60f) % 2f - 1f))
        val m = v - c
        val (r, g, b) = when {
            hh < 60f -> Triple(c, x, 0f)
            hh < 120f -> Triple(x, c, 0f)
            hh < 180f -> Triple(0f, c, x)
            hh < 240f -> Triple(0f, x, c)
            hh < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return Color(0xFF000000.toInt() or (channel(r + m) shl 16) or (channel(g + m) shl 8) or channel(b + m))
    }

    fun toHsv(c: Color): Triple<Float, Float, Float> {
        val r = c.red; val g = c.green; val b = c.blue
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
        val d = mx - mn
        val h = when {
            d == 0f -> 0f
            mx == r -> 60f * ((((g - b) / d) % 6f + 6f) % 6f)
            mx == g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        return Triple(h, if (mx == 0f) 0f else d / mx, mx)
    }
}

private val HueStops = (0..6).map { ColourMath.fromHsv(it * 60f, 1f, 1f) }

/**
 * Colour picker: a hue ring around a saturation/value square, and a `#rrggbb` field. [onChange] is called for every
 * change while a finger is down (the app shows it live); [onCommit] when the finger lifts or a valid hex is typed
 * (the app saves it then).
 */
@Composable
fun ColourPicker(
    colour: Color,
    onChange: (Color) -> Unit,
    onCommit: (Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalHeaterTokens.current
    var hsv by remember { mutableStateOf(ColourMath.toHsv(colour)) }
    // an outside change (a preset, a typed hex) replaces the position; our own changes come back equal and keep the hue
    LaunchedEffect(colour) {
        if (ColourMath.toHex(ColourMath.fromHsv(hsv.first, hsv.second, hsv.third)) != ColourMath.toHex(colour)) hsv = ColourMath.toHsv(colour)
    }
    val change = rememberUpdatedState(onChange)
    val commit = rememberUpdatedState(onCommit)
    val ringFrac = 0.17f           // ring thickness as a fraction of the diameter

    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(
            Modifier
                .widthIn(max = 240.dp).fillMaxWidth().aspectRatio(1f)
                .semantics { contentDescription = "Colour picker: drag the ring for the hue, the square for saturation and brightness" }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val w = size.width.toFloat()
                        val centre = Offset(w / 2f, w / 2f)
                        val outer = w / 2f
                        val inner = outer - w * ringFrac
                        val side = inner * 1.35f                      // the square sits inside the ring
                        val hueMode = hypot(down.position.x - centre.x, down.position.y - centre.y) >= inner * 0.97f
                        fun apply(p: Offset): Color {
                            val cur = hsv
                            hsv = if (hueMode) {
                                var deg = Math.toDegrees(atan2((p.y - centre.y).toDouble(), (p.x - centre.x).toDouble())).toFloat()
                                if (deg < 0f) deg += 360f
                                Triple(deg, cur.second, cur.third)
                            } else {
                                val s = ((p.x - (centre.x - side / 2f)) / side).coerceIn(0f, 1f)
                                val v = 1f - ((p.y - (centre.y - side / 2f)) / side).coerceIn(0f, 1f)
                                Triple(cur.first, s, v)
                            }
                            return ColourMath.fromHsv(hsv.first, hsv.second, hsv.third)
                        }
                        down.consume()
                        var last = apply(down.position)
                        change.value(last)
                        drag(down.id) { ch ->
                            ch.consume()
                            last = apply(ch.position)
                            change.value(last)
                        }
                        commit.value(last)
                    }
                },
        ) {
            val w = size.width
            val centre = Offset(w / 2f, w / 2f)
            val ringW = w * ringFrac
            // hue ring
            drawCircle(
                brush = Brush.sweepGradient(HueStops, centre), radius = w / 2f - ringW / 2f, center = centre,
                style = Stroke(ringW),
            )
            val inner = w / 2f - ringW
            val side = inner * 1.35f
            val tl = Offset(centre.x - side / 2f, centre.y - side / 2f)
            val hueColour = ColourMath.fromHsv(hsv.first, 1f, 1f)
            // saturation across, value down
            drawRect(Brush.horizontalGradient(listOf(Color.White, hueColour), tl.x, tl.x + side), tl, Size(side, side))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), tl.y, tl.y + side), tl, Size(side, side))
            // thumbs
            val ang = hsv.first * PI.toFloat() / 180f
            val rr = w / 2f - ringW / 2f
            thumb(Offset(centre.x + cos(ang) * rr, centre.y + sin(ang) * rr), ringW * 0.42f, ColourMath.fromHsv(hsv.first, 1f, 1f))
            thumb(Offset(tl.x + hsv.second * side, tl.y + (1f - hsv.third) * side), ringW * 0.38f, ColourMath.fromHsv(hsv.first, hsv.second, hsv.third))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Canvas(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))) { drawRect(colour) }
            val hex = ColourMath.toHex(colour)
            var text by remember(hex) { mutableStateOf(hex) }
            OutlinedTextField(
                text,
                {
                    text = it
                    ColourMath.parseHex(it)?.let { c -> change.value(c); commit.value(c) }
                },
                Modifier.widthIn(max = 160.dp).testTag("hex_field"),
                label = { Text("Hex colour") },
                singleLine = true,
                textStyle = TextStyle(color = t.text, fontFamily = t.fonts.body, fontSize = 15.sp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            )
        }
    }
}

private fun DrawScope.thumb(at: Offset, radius: Float, fill: Color) {
    drawCircle(fill, radius, at)
    drawCircle(Color.White, radius, at, style = Stroke(radius * 0.28f))
    drawCircle(Color.Black.copy(alpha = 0.55f), radius + radius * 0.14f, at, style = Stroke(radius * 0.14f))
}
