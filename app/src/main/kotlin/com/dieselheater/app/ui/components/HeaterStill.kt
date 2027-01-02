package com.dieselheater.app.ui.components

import com.dieselheater.app.ui.hasExchanger
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.scene.heaterParts
import com.dieselheater.app.ui.scene.partWords
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.core.controller.Snapshot
import kotlin.math.max
import kotlin.math.min

private val FuelColours = mapOf(
    "red_diesel" to Color(0xFFE11D48), "winter_diesel" to Color(0xFF0EA5E9), "kerosene" to Color(0xFF38BDF8), "hvo" to Color(0xFF10B981),
)

/** Calm mode's still drawing of the cutaway: colour and size carry the state, nothing moves. Drawn on a 900 x 156 board, labelled above and below. */
@Composable
fun HeaterStill(snap: Snapshot, modifier: Modifier = Modifier) {
    val t = LocalHeaterTokens.current
    val u = snap.usage
    val p = heaterParts(snap.state)
    val w = partWords(snap.state, p, snap.shown.tempUnit)
    val tank = ((u?.fuelPct ?: 100.0) / 100).toFloat().coerceIn(0f, 1f)
    val soot = ((u?.sootPct ?: 0.0) / 100).toFloat().coerceIn(0f, 1f)
    val measurer = rememberTextMeasurer()
    val above = listOf(Triple(212f, "Glow plug", w.getValue("Glow plug"))) + listOfNotNull(
        snap.shown.sootTag(u)?.let { Triple(366f, "Soot", it) }, snap.shown.fuelTag(u)?.let { Triple(783f, "Fuel", it) },
    )
    val below = listOf("Fan" to 104f, "Burner" to 280f, "Fuel pump" to 440f, "Exchanger" to 600f).filter { it.first != "Exchanger" || snap.hasExchanger }.map { (n, x) -> Triple(x, n, w.getValue(n)) }
    Spacer(
        modifier.fillMaxWidth().aspectRatio(900f / 316f)
            .semantics { contentDescription = "Drawing of the heater. " + (below + above).joinToString { "${it.second} ${it.third.lowercase()}" } }
            .drawWithCache {
                val fit = min(1f, 1.3f / fontScale)          // the drawing doesn't grow with the text, so very large text stops here
                val name = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 10.sp * fit)
                val value = TextStyle(color = t.text, fontFamily = t.fonts.body, fontWeight = FontWeight.Bold, fontSize = 11.sp * fit)
                fun measure(l: List<Triple<Float, String, String>>) = l.map { Triple(it.first, measurer.measure(it.second, name), measurer.measure(it.third, value)) }
                val rows = listOf(measure(above) to true, measure(below) to false)
                val line = t.muted
                val off = t.track
                val fuel = FuelColours[u?.fuelType] ?: Color(0xFFD97706)
                val hot = p.heat.coerceIn(0f, 1f)
                val heat = when {
                    hot <= 0.05f -> off
                    hot < 0.5f -> lerp(t.arcStops[0], t.arcStops[1], hot * 2)
                    else -> lerp(t.arcStops[1], t.arcStops[2], hot * 2 - 1)
                }
                fun flame(x: Float, long: Float, wide: Float) = Path().apply {
                    moveTo(x, 76f)
                    cubicTo(x + long * 0.25f, 76f - wide, x + long * 0.6f, 76f - wide * 0.8f, x + long, 76f)
                    cubicTo(x + long * 0.6f, 76f + wide * 0.8f, x + long * 0.25f, 76f + wide, x, 76f)
                }
                val long = 60 + 180 * p.flame
                val outer = flame(204f, long, 32f)
                val inner = flame(208f, long * 0.62f, 16f)
                val pipe = Path().apply { moveTo(196f, 98f); lineTo(191f, 98f); lineTo(191f, 146f); lineTo(760f, 146f); lineTo(760f, 132f) }
                // the main fan, and the burner fan in its housing on the other side of the motor: both open to the left
                val wheels = Path().apply {
                    for (x in floatArrayOf(84f, 148f)) {
                        moveTo(x, 42f); lineTo(x, 110f)
                        for (y in floatArrayOf(-30f, -18f, -6f, 6f, 18f, 30f)) { moveTo(x, 76 + y); quadraticTo(x - 18, 76 + y, x - 30, 68 + y * 0.6f) }
                    }
                }
                val housing = Path().apply { moveTo(110f, 36f); lineTo(150f, 36f); lineTo(186f, 48f); lineTo(186f, 104f); lineTo(150f, 116f); lineTo(110f, 116f); close() }
                val intake = Path().apply { moveTo(150f, 140f); lineTo(150f, 124f); lineTo(118f, 124f); lineTo(118f, 116f) }
                val exhaust = Path().apply { moveTo(456f, 122f); lineTo(232f, 122f); lineTo(232f, 140f) }
                val ports = Path().apply { moveTo(134f, 131f); lineTo(248f, 131f); for (x in floatArrayOf(150f, 232f)) { moveTo(x, 136f); lineTo(x, 152f) } }
                // the air winding from the edge of the wheel into the burner head
                val air = Path().apply {
                    moveTo(154f, 47f); cubicTo(178f, 50f, 178f, 60f, 160f, 63f); cubicTo(142f, 66f, 180f, 76f, 163f, 80f); cubicTo(146f, 84f, 180f, 92f, 166f, 99f)
                }
                val chamber = Path().apply { moveTo(440f, 40f); lineTo(186f, 40f); lineTo(186f, 112f); lineTo(440f, 112f) }
                val tankShape = Path().apply { addRoundRect(RoundRect(Rect(690f, 22f, 876f, 132f), CornerRadius(20f, 20f))) }
                val round = StrokeCap.Round
                onDrawBehind {
                    val k = size.width / 900f
                    translate(top = 80f * k) { scale(k, Offset.Zero) {
                        drawRoundRect(t.text.copy(alpha = 0.05f), Offset(24f, 16f), Size(616f, 116f), CornerRadius(54f, 54f))
                        drawRoundRect(line, Offset(24f, 16f), Size(616f, 116f), CornerRadius(54f, 54f), style = Stroke(2.5f))
                        drawLine(t.text.copy(alpha = 0.35f), Offset(70f, 26f), Offset(520f, 26f), 3f, round)
                        drawPath(wheels, if (p.fan > 0) t.cold else off, style = Stroke(4f, cap = round))
                        drawRoundRect(line, Offset(90f, 58f), Size(16f, 36f), CornerRadius(5f, 5f))
                        drawLine(line, Offset(104f, 76f), Offset(146f, 76f), 5f)
                        drawPath(housing, t.text.copy(alpha = 0.06f))
                        drawPath(housing, line, style = Stroke(2.5f, join = StrokeJoin.Round))
                        drawPath(intake, if (p.fan > 0) t.cold else line, style = Stroke(7f, join = StrokeJoin.Round))
                        drawPath(exhaust, heat, style = Stroke(7f, join = StrokeJoin.Round))
                        drawPath(ports, line, style = Stroke(7f, cap = round))
                        if (p.fan > 0) drawPath(air, t.cold, style = Stroke(3.5f, cap = round))
                        drawPath(chamber, line, style = Stroke(5f, cap = round))
                        for (i in 0 until 5) drawLine(line, Offset(198f, 48f + i * 12), Offset(198f, 56f + i * 12), 5f)
                        if (soot > 0.02f) for (y in floatArrayOf(44 + soot * 5, 108 - soot * 5)) drawLine(Color(0xFF0D0A09), Offset(190f, y), Offset(436f, y), soot * 11)
                        if (p.flame > 0) {
                            drawPath(outer, t.arcStops[2])
                            drawPath(inner, t.arcStops[1])
                        }
                        drawLine(if (p.glow > 0.3f) t.arcStops[2] else line, Offset(212f, 24f), Offset(212f, 52f), 7f, round)
                        for (i in 0 until 6) drawRoundRect(heat, Offset(456f, 34f + i * 15.2f), Size(156f, 8f), CornerRadius(3f, 3f))
                        for (x in floatArrayOf(456f, 602f)) drawRoundRect(heat, Offset(x, 34f), Size(10f, 84f), CornerRadius(3f, 3f))
                        drawPath(pipe, if (p.pump > 0) fuel else off, style = Stroke(4f, join = StrokeJoin.Round))
                        drawRoundRect(line, Offset(404f, 138f), Size(44f, 16f), CornerRadius(5f, 5f))
                        clipPath(tankShape) { drawRect(if (u?.low == true) t.dangerText else fuel, Offset(690f, 132 - 110 * tank), Size(186f, 110 * tank)) }
                        drawPath(tankShape, line, style = Stroke(2.5f))
                        drawRoundRect(line, Offset(820f, 10f), Size(34f, 12f), CornerRadius(4f, 4f))
                    } }
                    for ((texts, top) in rows) {
                        var taken = -6.dp.toPx()                 // right edge of the label before
                        for ((x, n, v) in texts) {
                            val half = max(n.size.width, v.size.width) / 2f
                            val cx = max(x * k, taken + 6.dp.toPx() + half).coerceAtMost(size.width - half)
                            taken = cx + half
                            val y = if (top) 0f else size.height - n.size.height - v.size.height
                            drawText(n, topLeft = Offset(cx - n.size.width / 2f, y))
                            drawText(v, topLeft = Offset(cx - v.size.width / 2f, y + n.size.height))
                        }
                    }
                }
            },
    )
}
