package com.dieselheater.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.scene.LocalScene
import com.dieselheater.app.ui.scene.sceneGlass
import com.dieselheater.app.ui.theme.LocalHeaterTokens

internal val PanelShape = RoundedCornerShape(18.dp)

/**
 * A card. Over the live cutaway a glass look's panels are drawn by the scene itself (it bends the picture behind them);
 * everywhere else they are a fill and a fine edge.
 */
@Composable
internal fun Panel(modifier: Modifier = Modifier, border: Color? = null, content: @Composable () -> Unit) {
    val t = LocalHeaterTokens.current
    Column(
        modifier.glass(18.dp, PanelShape)
            .then(if (border != null) Modifier.border(1.5.dp, border, PanelShape) else Modifier)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) { content() }
}

/** The panel surface: refracting glass where the scene draws it, else a flat or softly lit fill with a fine edge. */
@Composable
internal fun Modifier.glass(radius: Dp, shape: Shape): Modifier {
    val t = LocalHeaterTokens.current
    if (LocalScene.current?.showing == true && t.isGlass) return this.sceneGlass(radius)
    val fill = remember(t) {
        if (t.isGlass) Brush.verticalGradient(listOf(t.raised.copy(alpha = 0.92f), t.surface.copy(alpha = 0.92f))) else SolidColor(t.surface)
    }
    return clip(shape).background(fill).border(1.dp, t.line, shape)
}

/**
 * One reading ("Exchanger 216°"). When [stale] (no fresh status from the heater) the value is kept but
 * the tile gets a red outline and an unmistakable "STALE" tag, so an old number is never mistaken for a
 * live one; when [warn] (e.g. low voltage, low fuel, high CO) both the border and value use `t.dangerText`;
 * both read at >= 4.5:1 in every look. [plain] leaves the card out, for readings that share one.
 */
@Composable
fun ReadingTile(key: String, value: String, stale: Boolean = false, modifier: Modifier = Modifier, warn: Boolean = false, plain: Boolean = false, small: Boolean = false) {
    val t = LocalHeaterTokens.current
    val said = modifier.semantics(mergeDescendants = true) {
        contentDescription = buildString {
            append("$key $value")
            if (stale) append(", stale reading")
            if (warn) append(", warning")
        }
    }
    val body: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(key, Modifier.weight(1f, fill = false), style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = if (small) 10.sp else 11.sp), maxLines = 1)
            if (stale) Text(
                "STALE",
                style = TextStyle(color = t.dangerText, fontFamily = t.fonts.display, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp),
            )
        }
        Text(
            value,
            modifier = Modifier.padding(top = 1.dp),
            style = TextStyle(
                color = if (warn) t.dangerText else t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.SemiBold, fontSize = if (small) 14.sp else 17.sp,
                fontFeatureSettings = "tnum",
            ),
            maxLines = 2,                              // a long one ("212 h 0 min") goes on rather than being cut
        )
    }
    if (plain) Column(said) { body() } else Panel(said, border = if (stale || warn) t.dangerText else null) { body() }
}
