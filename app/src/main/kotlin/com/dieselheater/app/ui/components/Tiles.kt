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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.theme.HeaterTokens
import com.dieselheater.app.ui.theme.LocalHeaterTokens

/** Card shape: 14 dp rounded; in Neon 4 dp with the top-right and bottom-left corners cut 10 dp. */
internal fun HeaterTokens.panelShape(): Shape =
    if (isNeon) CutCornerShape(topStart = 0.dp, topEnd = 10.dp, bottomEnd = 0.dp, bottomStart = 10.dp) else RoundedCornerShape(14.dp)

/** `.tile`: surface fill, 1 px line border, the panel shape. */
@Composable
internal fun Panel(modifier: Modifier = Modifier, border: androidx.compose.ui.graphics.Color? = null, content: @Composable () -> Unit) {
    val t = LocalHeaterTokens.current
    val shape = t.panelShape()
    Column(
        modifier
            .clip(shape)
            .background(t.surface)
            .border(1.dp, border ?: t.line, shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) { content() }
}

/**
 * One reading ("Exchanger 216°"). When [stale] (no fresh status from the heater) the value is kept but
 * the tile gets a red outline and an unmistakable "STALE" tag, so an old number is never mistaken for a
 * live one; both read at >= 4.5:1 in every theme.
 */
@Composable
fun ReadingTile(key: String, value: String, stale: Boolean = false, modifier: Modifier = Modifier) {
    val t = LocalHeaterTokens.current
    Panel(
        modifier.semantics(mergeDescendants = true) {
            contentDescription = if (stale) "$key $value, stale reading" else "$key $value"
        },
        border = if (stale) t.dangerText else null,
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                key.uppercase(),
                style = TextStyle(
                    color = t.muted, fontFamily = t.fonts.body, fontSize = 10.sp, letterSpacing = 0.6.sp,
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
                color = if (t.isNeon) t.accentText else t.text,
                fontFamily = t.fonts.display,
                fontWeight = FontWeight.Bold,
                fontSize = if (t.isNeon) 13.sp else 16.sp,
                shadow = if (t.isNeon) Shadow(t.neonAccent, Offset.Zero, 8f) else null,
            ),
            maxLines = 1,
        )
    }
}
