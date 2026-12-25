package com.dieselheater.app.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.theme.LocalHeaterTokens

/**
 * The heater's fault: a solid red band, white label >= 4.5:1,
 * with a warning triangle so it does not rely on colour alone. Announced to screen readers. It is drawn
 * above the scanline layer, which sits behind all content, so no effect can cover it.
 */
private const val FAULT_HINT = "Stop the heater, fix the cause, then start it again."

/** The heater's own number, unless the text already carries the maker's (a different one would only confuse). */
fun faultTitle(code: Int?, text: String): String =
    if (code == null || code == 0 || Regex("""\bE\d\d\b""").containsMatchIn(text)) "Fault" else "Fault E-%02d".format(code)

@Composable
fun FaultBanner(code: Int?, text: String, modifier: Modifier = Modifier) {
    val t = LocalHeaterTokens.current
    val shape = RoundedCornerShape(14.dp)
    val title = faultTitle(code, text)
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(t.dangerFill)
            .semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Assertive
                contentDescription = "$title. $text. $FAULT_HINT"
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(22.dp).drawWithCache {
                val w = size.width
                val h = size.height
                val tri = Path().apply {
                    moveTo(w / 2f, h * 0.06f); lineTo(w * 0.97f, h * 0.92f); lineTo(w * 0.03f, h * 0.92f); close()
                }
                val edge = Stroke(2.dp.toPx(), join = StrokeJoin.Round)
                val barW = 2.2.dp.toPx()
                val dot = 1.4.dp.toPx()
                onDrawBehind {
                    drawPath(tri, t.onDanger, style = edge)
                    drawLine(t.onDanger, Offset(w / 2f, h * 0.34f), Offset(w / 2f, h * 0.62f), barW, cap = StrokeCap.Round)
                    drawCircle(t.onDanger, dot, Offset(w / 2f, h * 0.77f))
                }
            },
        )
        Column {
            Text(
                title,
                style = TextStyle(
                    color = t.onDanger, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                ),
            )
            Text(text, style = TextStyle(color = t.onDanger, fontFamily = t.fonts.body, fontSize = 13.sp))
            Text(FAULT_HINT, style = TextStyle(color = t.onDanger, fontFamily = t.fonts.body, fontSize = 12.sp))
        }
    }
}
