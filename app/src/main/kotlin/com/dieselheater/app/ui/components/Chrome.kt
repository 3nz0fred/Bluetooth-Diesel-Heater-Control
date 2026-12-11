package com.dieselheater.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import com.dieselheater.app.ui.LocalCornerInsets
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.theme.HeaterTokens
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.app.ui.theme.liftToLegible

/**
 * EMERGENCY STOP. One tap (a stop must never be harder to do than a start): solid red with a white
 * label >= 4.5:1; in Neon a glowing red outline on near-black. Always >= 48 dp tall.
 */
@Composable
fun EStopButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val t = LocalHeaterTokens.current
    val shape = if (t.isNeon) CutCornerShape(topStart = NeonCut, topEnd = 0.dp, bottomEnd = NeonCut, bottomStart = 0.dp) else RoundedCornerShape(10.dp)
    Box(
        modifier
            .neonGlow(t.dangerText, 6.dp, shape, enabled = t.isNeon)
            .clip(shape)
            .background(t.dangerFill)
            .border(if (t.isNeon) 1.5.dp else 0.dp, if (t.isNeon) t.dangerText else Color.Transparent, shape)
            .clickable(role = Role.Button, onClickLabel = "Emergency stop", onClick = onClick)
            .semantics { contentDescription = "Emergency stop" }
            .heightIn(min = 48.dp)
            .widthIn(min = 64.dp)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "E-STOP",
            style = TextStyle(
                color = t.onDanger, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 11.sp,
                letterSpacing = 0.5.sp,
                shadow = if (t.isNeon) Shadow(t.dangerText, Offset.Zero, 10f) else null,
            ),
        )
    }
}

/** Name + link status on the left, E-STOP on the right (mockup `.top`). */
@Composable
fun StatusHeader(name: String, link: String, onEStop: () -> Unit, modifier: Modifier = Modifier) {
    val t = LocalHeaterTokens.current
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column {
            Text(
                name,
                style = if (t.isNeon) TextStyle(
                    color = t.accentText, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 13.sp, letterSpacing = 1.6.sp,
                    shadow = Shadow(t.neonAccent, Offset.Zero, 8f),
                ) else TextStyle(color = t.text, fontFamily = t.fonts.body, fontWeight = FontWeight.Bold, fontSize = 15.sp),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Canvas(Modifier.size(7.dp)) {
                    drawCircle(t.ok.copy(alpha = 0.3f), radius = size.minDimension)
                    drawCircle(t.ok)
                }
                Text(link, style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp))
            }
        }
        EStopButton(onEStop)
    }
}

enum class NavIcon(val d: String) {
    Heater("M3 11l9-7 9 7v9a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z"),
    History("M3 20h18M5 16l4-5 4 3 6-8"),
    Settings("M4 6h10M18 6h2M4 12h4M12 12h8M4 18h12M20 18h0"),
    Log("M3 12h4l3-7 4 14 3-7h4"),
    Info("M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18zM12 11v6M12 7.5h0"),
}

private val NavGlowStroke = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val NavStroke = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round)

/** One navigation entry: a 20 dp line icon above its label; the selected one in the accent. */
@Composable
private fun NavEntry(icon: NavIcon, label: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val t = LocalHeaterTokens.current
    val path = remember(icon) { PathParser().parsePathString(icon.d).toPath() }
    Column(
        modifier.testTag("tab_${label.lowercase()}").clickable(role = Role.Tab, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Canvas(Modifier.size(20.dp)) {
            val k = size.width / 24f
            val colour = if (on) {
                if (t.isNeon) {
                    if (t.isDark) t.neonGlow else liftToLegible(t.neonGlow, t.backdrops, Color(0xFF0F0921), 3.0)
                } else t.accent
            } else t.muted
            scale(k, k, pivot = Offset.Zero) {
                if (on && t.isNeon) drawPath(path, colour.copy(alpha = 0.3f), style = NavGlowStroke)
                drawPath(path, colour, style = NavStroke)
            }
        }
        Text(
            if (t.isNeon) label.uppercase() else label,
            style = TextStyle(
                color = if (on) t.text else t.muted,
                fontFamily = if (t.isNeon) t.fonts.display else t.fonts.body,
                fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                fontSize = if (t.isNeon) 8.sp else 10.sp, letterSpacing = if (t.isNeon) 1.sp else 0.sp,
                shadow = if (on && t.isNeon) Shadow(t.neonGlow, Offset.Zero, 12f) else null,
            ),
        )
    }
}

private fun navBackground(t: HeaterTokens): Color = when {
    t.isNeon -> if (t.isDark) Color(0xE605020C) else Color(0xE6F2F4FC)
    t.isGlass -> if (t.isDark) Color(0xCC0D1728) else Color(0xD9EAF1FA)
    t.isColourful && !t.isDark -> Color(0xE8F6F1FF)
    else -> t.surface
}

/** Bottom navigation (mockup `.nav`): label + 20 dp line icon; the selected one in the accent. */
@Composable
fun HeaterNavBar(items: List<Pair<NavIcon, String>>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val t = LocalHeaterTokens.current
    val corners = LocalCornerInsets.current
    Row(
        modifier.fillMaxWidth()
            .background(navBackground(t))
            .border(1.dp, t.line)
            .absolutePadding(left = corners.bottomLeft, right = corners.bottomRight)
            .padding(top = 6.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.SpaceAround,
    ) {
        items.forEachIndexed { i, (icon, label) -> NavEntry(icon, label, i == selected, { onSelect(i) }) }
    }
}

/** The same entries as a side rail, for medium and expanded widths. */
@Composable
fun HeaterNavRail(items: List<Pair<NavIcon, String>>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val t = LocalHeaterTokens.current
    val corners = LocalCornerInsets.current
    Column(
        modifier.fillMaxHeight()
            .background(navBackground(t))
            .border(1.dp, t.line)
            .padding(start = 4.dp, end = 4.dp, top = 12.dp + corners.railTop, bottom = 12.dp + corners.railBottom),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        items.forEachIndexed { i, (icon, label) -> NavEntry(icon, label, i == selected, { onSelect(i) }, Modifier.widthIn(min = 64.dp)) }
    }
}
