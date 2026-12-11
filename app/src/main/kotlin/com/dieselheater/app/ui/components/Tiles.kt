package com.dieselheater.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.theme.HeaterTokens
import com.dieselheater.app.ui.theme.LocalCalm
import com.dieselheater.app.ui.theme.LocalHeaterTokens

/** The one cut-corner size used by every Neon panel, button and banner. */
internal val NeonCut: Dp = 8.dp

/** Card shape: 14 dp rounded; in Neon the top-right and bottom-left corners cut by [NeonCut]. */
internal fun HeaterTokens.panelShape(): Shape =
    if (isNeon) CutCornerShape(topStart = 0.dp, topEnd = NeonCut, bottomEnd = 0.dp, bottomStart = NeonCut) else RoundedCornerShape(14.dp)

private const val GLASS_GLINT_PERIOD_MS = 10000
private const val GLASS_GLINT_ACTIVE_FRAC = 0.42f

/** `.tile`: surface fill, border, the panel shape (optical glass sheen + specular glint for Glass). */
@Composable
internal fun Panel(modifier: Modifier = Modifier, border: Color? = null, content: @Composable () -> Unit) {
    val t = LocalHeaterTokens.current
    val calm = LocalCalm.current
    val shape = t.panelShape()
    val glintFrac = loopProgress(GLASS_GLINT_PERIOD_MS, calm || !t.isGlass)
    val bgMod = if (t.isGlass) {
        val stops = if (t.isDark) {
            arrayOf(0f to Color(0x2EFFFFFF), 0.48f to Color(0x16FFFFFF), 1f to Color(0x0D7DD3FC))
        } else {
            arrayOf(0f to Color(0xE0FFFFFF), 0.50f to Color(0xB8FFFFFF), 1f to Color(0xA6E0F2FE))
        }
        Modifier.background(Brush.linearGradient(*stops), shape)
    } else if (t.isColourful && !t.isDark) {
        Modifier.background(
            Brush.linearGradient(listOf(Color(0xE8F8F2FF), Color(0xE4ECF9FF), Color(0xE8FFF4EE))),
            shape,
        )
    } else {
        Modifier.background(t.surface)
    }
    val glintMod = if (t.isGlass && !calm) {
        Modifier.drawWithCache {
            val band = size.width.coerceAtLeast(1f) * 0.52f
            val slant = size.height * 0.45f
            val glintColor = if (t.isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.26f)
            val brush = Brush.linearGradient(
                0f to Color.Transparent,
                0.5f to glintColor,
                1f to Color.Transparent,
                start = Offset.Zero,
                end = Offset(band, slant),
            )
            val rectWidth = band + size.height * 2f
            onDrawBehind {
                val p = glintFrac.value
                if (p <= GLASS_GLINT_ACTIVE_FRAC) {
                    val s = p / GLASS_GLINT_ACTIVE_FRAC
                    val x = -band + s * (size.width + rectWidth)
                    translate(left = x) {
                        drawRect(brush, topLeft = Offset(-size.height, 0f), size = Size(rectWidth, size.height))
                    }
                }
            }
        }
    } else Modifier
    val borderMod = if (t.isGlass && border == null) {
        val stops = if (t.isDark) {
            arrayOf(0f to Color(0x99FFFFFF), 0.38f to Color(0x24FFFFFF), 0.74f to Color(0x3CA5B4FC), 1f to Color(0x6638BDF8))
        } else {
            arrayOf(0f to Color(0xFFFFFFFF), 0.42f to Color(0x55FFFFFF), 0.76f to Color(0x4D6366F1), 1f to Color(0x700EA5E9))
        }
        Modifier.border(1.5.dp, Brush.linearGradient(*stops), shape)
    } else if (t.isColourful && !t.isDark && border == null) {
        Modifier.border(
            1.dp,
            Brush.linearGradient(listOf(Color(0x558B5CF6), Color(0x4506B6D4), Color(0x45FB7185))),
            shape,
        )
    } else {
        Modifier.border(1.dp, border ?: t.line, shape)
    }
    Column(
        modifier
            .clip(shape)
            .then(bgMod)
            .then(glintMod)
            .then(borderMod)
            .then(
                if (t.isNeon) Modifier.drawBehind {
                    // corner brackets on the two square corners: precise 1 dp accent L-shapes
                    val s = 1.dp.toPx(); val l = 9.dp.toPx(); val c = border ?: t.neonAccent; val h = s / 2f
                    drawLine(c, Offset(0f, h), Offset(l, h), s); drawLine(c, Offset(h, 0f), Offset(h, l), s)
                    drawLine(c, Offset(size.width - l, size.height - h), Offset(size.width, size.height - h), s)
                    drawLine(c, Offset(size.width - h, size.height - l), Offset(size.width - h, size.height), s)
                } else Modifier,
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) { content() }
}

/**
 * One reading ("Exchanger 216°"). When [stale] (no fresh status from the heater) the value is kept but
 * the tile gets a red outline and an unmistakable "STALE" tag, so an old number is never mistaken for a
 * live one; when [warn] (e.g. low voltage, low fuel, high CO) both the border and value use `t.dangerText`;
 * both read at >= 4.5:1 in every theme.
 */
@Composable
fun ReadingTile(key: String, value: String, stale: Boolean = false, modifier: Modifier = Modifier, warn: Boolean = false) {
    val t = LocalHeaterTokens.current
    Panel(
        modifier.semantics(mergeDescendants = true) {
            contentDescription = buildString {
                append("$key $value")
                if (stale) append(", stale reading")
                if (warn) append(", warning")
            }
        },
        border = if (stale || warn) t.dangerText else null,
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                key.uppercase(),
                style = TextStyle(
                    color = t.muted, fontFamily = t.fonts.body, fontSize = if (t.isNeon) 9.sp else 10.sp, letterSpacing = if (t.isNeon) 1.2.sp else 0.6.sp,
                    fontWeight = if (t.isNeon) FontWeight.SemiBold else FontWeight.Normal,
                ),
                maxLines = 1,
            )
            if (stale) {
                Text(
                    "STALE",
                    style = TextStyle(color = t.dangerText, fontFamily = t.fonts.display, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp),
                )
            }
        }
        Text(
            value,
            modifier = Modifier.padding(top = 2.dp),
            style = TextStyle(
                color = if (warn) t.dangerText else if (t.isNeon) t.accentText else t.text,
                fontFamily = t.fonts.display,
                fontWeight = FontWeight.Bold,
                fontSize = if (t.isNeon) 13.sp else 16.sp,
                shadow = if (t.isNeon) Shadow(t.neonAccent, Offset.Zero, 4f) else null,
            ),
            maxLines = 1,
        )
    }
}
