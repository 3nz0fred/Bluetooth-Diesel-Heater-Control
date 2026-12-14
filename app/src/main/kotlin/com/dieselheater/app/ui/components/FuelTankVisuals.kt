package com.dieselheater.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.theme.LocalCalm
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private data class TankPalette(val top: Color, val mid: Color, val bot: Color)

private fun tankPalette(fuelType: String, low: Boolean): TankPalette {
    if (low) return TankPalette(Color(0xFFFDA4AF), Color(0xFFEF4444), Color(0xFF991B1B))
    return when (fuelType) {
        "red_diesel" -> TankPalette(Color(0xFFFB7185), Color(0xFFE11D48), Color(0xFF881337))
        "winter_diesel" -> TankPalette(Color(0xFFFCD34D), Color(0xFF0EA5E9), Color(0xFF0369A1))
        "kerosene" -> TankPalette(Color(0xFFA5F3FC), Color(0xFF38BDF8), Color(0xFF0284C7))
        "hvo" -> TankPalette(Color(0xFF6EE7B7), Color(0xFF10B981), Color(0xFF047857))
        else -> TankPalette(Color(0xFFFBBF24), Color(0xFFD97706), Color(0xFF92400E))
    }
}

private data class TankBubble(val x: Float, val y: Float, val r: Float, val speed: Float, val phase: Float)
private data class SootSpeck(val angle: Float, val radiusFrac: Float, val size: Float, val phase: Float)

/**
 * Animated vertical 3D-style glass fuel tank whose wave slosh, bubble stream, and pump pulse
 * intensify with [level] / [isTurbo]. Freezes cleanly under [LocalCalm].
 */
@Composable
fun AnimatedFuelTank(
    pct: Double,
    level: Int,
    isTurbo: Boolean,
    fuelType: String,
    low: Boolean,
    modifier: Modifier = Modifier,
) {
    val t = LocalHeaterTokens.current
    val calm = LocalCalm.current
    val intensity = when {
        level <= 0 -> 0.08f
        isTurbo -> 1.25f
        else -> 0.15f + (level.coerceIn(1, 10) / 10f) * 0.85f
    }
    val clock = rememberAnimClock(calm || level <= 0, speed = 1f)
    val bubbles = remember {
        List(16) { i ->
            TankBubble(
                x = ((i * 0.6180339f) % 1f),
                y = ((i * 0.381966f) % 1f),
                r = 1.6f + (i % 4) * 0.7f,
                speed = 0.45f + (i % 5) * 0.18f,
                phase = i * 0.7f,
            )
        }
    }
    val measurer = rememberTextMeasurer()
    val pctInt = Math.round(pct.coerceIn(0.0, 100.0)).toInt()
    val pctText = "$pctInt%"

    Canvas(modifier.size(96.dp, 132.dp)) {
        val w = size.width
        val h = size.height
        val sec = clock.value
        val pal = tankPalette(fuelType, low)
        val pad = 8.dp.toPx()
        val capH = 7.dp.toPx()
        val tx = pad
        val ty = pad + capH
        val tw = w - pad * 2f
        val th = h - pad * 2f - capH - 12.dp.toPx()
        val r = 14.dp.toPx()

        // Tank cap
        drawRoundRect(
            color = if (!t.isDark) Color(0xFF0F172A).copy(alpha = 0.16f) else Color.White.copy(alpha = 0.18f),
            topLeft = Offset(w / 2f - 14.dp.toPx(), pad - 1.dp.toPx()),
            size = Size(28.dp.toPx(), capH + 2.dp.toPx()),
            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
        )

        val tankRect = Rect(tx, ty, tx + tw, ty + th)
        val clip = Path().apply { addRoundRect(RoundRect(tankRect, CornerRadius(r, r))) }

        // Outer intensity halo when high/turbo or low
        if (!calm && (intensity > 0.55f || low)) {
            val pulse = 0.5f + 0.5f * sin(sec * (2.5f + intensity * 4.2f))
            drawRoundRect(
                color = pal.top.copy(alpha = 0.22f + 0.30f * pulse),
                topLeft = Offset(tx - 2.dp.toPx(), ty - 2.dp.toPx()),
                size = Size(tw + 4.dp.toPx(), th + 4.dp.toPx()),
                cornerRadius = CornerRadius(r + 2.dp.toPx(), r + 2.dp.toPx()),
                style = Stroke(width = 2.5.dp.toPx()),
            )
        }

        clipPath(clip) {
            drawRect(
                color = if (!t.isDark) Color(0xFF0F172A).copy(alpha = 0.07f) else Color(0xFF020617).copy(alpha = 0.52f),
                topLeft = Offset(tx, ty),
                size = Size(tw, th),
            )

            val fillFrac = (pct / 100.0).coerceIn(0.05, 0.96).toFloat()
            val surfY = ty + th * (1f - fillFrac)
            val amp = if (calm) 0f else (1.0.dp.toPx() + intensity * 4.2.dp.toPx())
            val waveSpeed = if (calm) 0f else (1.5f + intensity * 5.4f)

            // Back wave
            val backPath = Path().apply {
                moveTo(tx, ty + th)
                var x = 0f
                while (x <= tw + 4f) {
                    val cx = x.coerceAtMost(tw)
                    val y = surfY + sin((cx / tw) * PI.toFloat() * 2.4f - sec * waveSpeed * 0.85f) * amp * 0.72f
                    lineTo(tx + cx, y)
                    x += 4f
                }
                lineTo(tx + tw, ty + th)
                close()
            }
            drawPath(backPath, color = pal.bot.copy(alpha = 0.55f))

            // Front wave
            val frontPath = Path().apply {
                moveTo(tx, ty + th)
                var x = 0f
                while (x <= tw + 3f) {
                    val cx = x.coerceAtMost(tw)
                    val y = surfY + sin((cx / tw) * PI.toFloat() * 2.1f + sec * waveSpeed) * amp +
                        cos((cx / tw) * PI.toFloat() * 4.2f - sec * waveSpeed * 1.3f) * amp * 0.25f
                    lineTo(tx + cx, y)
                    x += 3f
                }
                lineTo(tx + tw, ty + th)
                close()
            }
            drawPath(
                frontPath,
                brush = Brush.verticalGradient(listOf(pal.top, pal.mid, pal.bot), startY = surfY - 6f, endY = ty + th),
                alpha = 0.92f,
            )

            // Meniscus highlight
            val linePath = Path().apply {
                var x = 0f
                while (x <= tw + 3f) {
                    val cx = x.coerceAtMost(tw)
                    val y = surfY + sin((cx / tw) * PI.toFloat() * 2.1f + sec * waveSpeed) * amp +
                        cos((cx / tw) * PI.toFloat() * 4.2f - sec * waveSpeed * 1.3f) * amp * 0.25f
                    if (x == 0f) moveTo(tx + cx, y) else lineTo(tx + cx, y)
                    x += 3f
                }
            }
            drawPath(linePath, color = Color.White.copy(alpha = 0.65f), style = Stroke(width = 1.4.dp.toPx()))

            // Rising micro-bubbles
            if (!calm && level > 0) {
                val activeCount = (3 + (intensity * 11).toInt()).coerceAtMost(bubbles.size)
                for (i in 0 until activeCount) {
                    val b = bubbles[i]
                    val prog = (b.y + sec * b.speed * (0.28f + intensity * 0.9f)) % 1f
                    val by = ty + th - prog * (th * fillFrac - 5.dp.toPx())
                    val bx = tx + 8.dp.toPx() + b.x * (tw - 16.dp.toPx()) + sin(sec * 3f + b.phase) * (1.5.dp.toPx() + intensity * 2.dp.toPx())
                    if (by > surfY + 3.dp.toPx()) {
                        drawCircle(
                            color = Color.White.copy(alpha = 0.42f),
                            radius = (b.r * (0.7f + intensity * 0.45f)).dp.toPx() * 0.55f,
                            center = Offset(bx, by),
                        )
                    }
                }
            }

            // Tick marks
            val tickColor = if (!t.isDark) Color(0xFF0F172A).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.22f)
            for (m in 1..3) {
                val my = ty + (th * m) / 4f
                drawLine(tickColor, Offset(tx + tw - 9.dp.toPx(), my), Offset(tx + tw - 2.dp.toPx(), my), strokeWidth = 1.dp.toPx())
            }

            // Glass specular sheen
            drawRect(
                brush = Brush.horizontalGradient(
                    listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.04f), Color.Transparent),
                    startX = tx,
                    endX = tx + tw * 0.45f,
                ),
                topLeft = Offset(tx, ty),
                size = Size(tw * 0.45f, th),
            )
        }

        // Glass rim
        drawRoundRect(
            color = if (!t.isDark) Color(0xFF0F172A).copy(alpha = 0.24f) else Color.White.copy(alpha = 0.28f),
            topLeft = Offset(tx, ty),
            size = Size(tw, th),
            cornerRadius = CornerRadius(r, r),
            style = Stroke(width = 1.4.dp.toPx()),
        )

        // Bottom pump pulse indicator
        val px = w / 2f
        val py = ty + th + 7.dp.toPx()
        if (!calm && level > 0) {
            val pFrac = (sec * (1.2f + intensity * 3.5f)) % 1f
            drawCircle(
                color = pal.top.copy(alpha = (1f - pFrac) * 0.85f),
                radius = (2.5.dp.toPx() + pFrac * 6.dp.toPx()),
                center = Offset(px, py),
                style = Stroke(width = 1.4.dp.toPx()),
            )
        }
        drawCircle(
            color = if (level <= 0) Color(0xFF64748B) else pal.top,
            radius = 2.8.dp.toPx(),
            center = Offset(px, py),
        )

        // Percentage overlay
        val textColor = if (!t.isDark && pctInt < 48) Color(0xFF0F172A) else Color.White
        val layout = measurer.measure(
            pctText,
            style = TextStyle(color = textColor, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 15.sp),
        )
        drawText(
            layout,
            topLeft = Offset(w / 2f - layout.size.width / 2f, ty + th / 2f - layout.size.height / 2f),
        )
    }
}

/**
 * Animated combustion chamber & glow-plug mesh gauge showing estimated soot / carbon buildup.
 * Shifts to an incandescent ember glow when [burningOff] is active.
 */
@Composable
fun AnimatedSootGauge(
    sootPct: Double,
    burningOff: Boolean,
    modifier: Modifier = Modifier,
) {
    val t = LocalHeaterTokens.current
    val calm = LocalCalm.current
    val clock = rememberAnimClock(calm || !burningOff, speed = 1f)
    val specks = remember {
        List(36) { i ->
            SootSpeck(
                angle = i * 2.39996f,
                radiusFrac = sqrt((i + 0.5f) / 36f),
                size = 1.4f + (i % 4) * 0.65f,
                phase = i * 0.9f,
            )
        }
    }

    Canvas(modifier.size(86.dp)) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f
        val radius = (minOf(w, h) / 2f) - 5.dp.toPx()
        val innerR = radius - 6.dp.toPx()
        val frac = (sootPct / 100.0).coerceIn(0.0, 1.0).toFloat()
        val sec = clock.value
        val ringColor = when {
            burningOff -> Color(0xFFFB923C)
            frac >= 0.75f -> Color(0xFFEF4444)
            frac >= 0.40f -> Color(0xFFF59E0B)
            else -> Color(0xFF38BDF8)
        }

        val innerClip = Path().apply { addOval(Rect(cx - innerR, cy - innerR, cx + innerR, cy + innerR)) }
        clipPath(innerClip) {
            drawCircle(
                color = if (!t.isDark) Color(0xFF0F172A).copy(alpha = 0.09f) else Color(0xFF020617).copy(alpha = 0.72f),
                radius = innerR,
                center = Offset(cx, cy),
            )
            if (burningOff) {
                val pulse = if (calm) 0.85f else (0.72f + 0.28f * sin(sec * 7f))
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(
                            Color(0xFFFFEDD5).copy(alpha = 0.9f * pulse),
                            Color(0xFFF97316).copy(alpha = 0.75f * pulse),
                            Color(0xFF7C2D12).copy(alpha = 0.45f),
                        ),
                        center = Offset(cx, cy),
                        radius = innerR,
                    ),
                    radius = innerR,
                    center = Offset(cx, cy),
                )
            } else if (frac > 0.02f) {
                drawCircle(
                    color = Color(0xFF020617).copy(alpha = 0.20f + frac * 0.65f),
                    radius = innerR,
                    center = Offset(cx, cy),
                )
            }

            // Glow-plug wire mesh
            val meshColor = when {
                burningOff -> Color(0xFFFFEDD5).copy(alpha = 0.35f)
                !t.isDark -> Color(0xFF0F172A).copy(alpha = 0.16f)
                else -> Color(0xFF94A3B8).copy(alpha = 0.18f)
            }
            val step = 7.dp.toPx()
            var d = -innerR
            while (d <= innerR) {
                drawLine(meshColor, Offset(cx + d, cy - innerR), Offset(cx + d, cy + innerR), strokeWidth = 0.8.dp.toPx())
                drawLine(meshColor, Offset(cx - innerR, cy + d), Offset(cx + innerR, cy + d), strokeWidth = 0.8.dp.toPx())
                d += step
            }

            // Carbon specks / embers
            val visible = (frac * specks.size).toInt()
            for (i in 0 until visible) {
                val sp = specks[i]
                val drift = if (calm || !burningOff) 0f else sin(sec * 4f + sp.phase) * 2.dp.toPx()
                val rise = if (calm || !burningOff) 0f else ((sec * 12f + sp.phase * 6f) % 14f).dp.toPx()
                val sx = cx + cos(sp.angle) * sp.radiusFrac * (innerR - 4.dp.toPx()) + drift
                val sy = cy + sin(sp.angle) * sp.radiusFrac * (innerR - 4.dp.toPx()) - rise
                drawCircle(
                    color = if (burningOff) Color(0xFFFDBA74).copy(alpha = (1f - rise / 14.dp.toPx()).coerceAtLeast(0.15f))
                    else Color(0xFF0F172A).copy(alpha = 0.9f),
                    radius = sp.size.dp.toPx() * 0.55f,
                    center = Offset(sx, sy),
                )
            }
        }

        // Track & active arc
        drawCircle(
            color = if (!t.isDark) Color(0xFF0F172A).copy(alpha = 0.12f) else Color.White.copy(alpha = 0.12f),
            radius = radius,
            center = Offset(cx, cy),
            style = Stroke(width = 5.dp.toPx()),
        )
        if (frac > 0.005f || burningOff) {
            drawArc(
                color = ringColor,
                startAngle = -90f,
                sweepAngle = 360f * (if (burningOff) 1f else frac),
                useCenter = false,
                topLeft = Offset(cx - radius, cy - radius),
                size = Size(radius * 2f, radius * 2f),
                style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}
