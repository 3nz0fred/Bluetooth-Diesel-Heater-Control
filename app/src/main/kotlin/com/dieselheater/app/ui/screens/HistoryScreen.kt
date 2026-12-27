package com.dieselheater.app.ui.screens

import com.dieselheater.app.ui.hasExchanger
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.DialMath
import com.dieselheater.app.ui.HeaterViewModel
import com.dieselheater.app.ui.components.Panel
import com.dieselheater.app.ui.theme.HeaterTokens
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.core.controller.HistoryPoint
import java.time.Instant
import java.time.ZoneId
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.model.Shown
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// ------------------------------------------------------------------------------------------------ chart maths

/** A silence longer than this (seconds between two readings) breaks the line (app.js `p.t - prevT > 15`). */
const val CHART_GAP_S = 15.0

/**
 * The (min, max) of what [picks] read from the points inside the last [windowS] seconds before [nowT], widened to at
 * least [minSpan] around its middle (a flat line must not fill the whole chart). Nothing to show: [empty].
 */
fun chartRange(
    points: List<HistoryPoint>,
    windowS: Int,
    nowT: Double,
    picks: List<(HistoryPoint) -> Double?>,
    minSpan: Double = 1.0,
    empty: Pair<Double, Double> = 0.0 to minSpan,
): Pair<Double, Double> {
    val t0 = nowT - windowS
    var lo = Double.POSITIVE_INFINITY
    var hi = Double.NEGATIVE_INFINITY
    for (p in points) {
        if (p.t < t0 || p.t > nowT) continue
        for (pick in picks) pick(p)?.let { lo = min(lo, it); hi = max(hi, it) }
    }
    if (lo > hi) return empty
    if (hi - lo < minSpan) {
        val mid = (hi + lo) / 2
        lo = mid - minSpan / 2
        hi = mid + minSpan / 2
    }
    return lo to hi
}

/**
 * The line of one series as screen points: x from the left edge ([windowS] seconds before [nowT]) to [width] at [nowT],
 * y from [height] (value [lo]) up to 0 (value [hi]; both default to the series' own range, at least 1 wide). Points older
 * than the window are dropped. A reading without a value, or a silence of more than [CHART_GAP_S] seconds, becomes one
 * [Offset.Unspecified] in the list: the line is not drawn across it (never first, last or twice in a row).
 */
fun chartPoints(
    points: List<HistoryPoint>,
    windowS: Int,
    nowT: Double,
    width: Float,
    height: Float,
    lo: Double? = null,
    hi: Double? = null,
    pick: (HistoryPoint) -> Double?,
): List<Offset> {
    val t0 = nowT - windowS
    val (a, b) = if (lo != null && hi != null) lo to hi else chartRange(points, windowS, nowT, listOf(pick))
    val span = if (b - a < 1e-9) 1.0 else b - a
    val out = ArrayList<Offset>()
    var prevT: Double? = null
    for (p in points) {
        if (p.t < t0 || p.t > nowT) continue
        val v = pick(p)
        val broken = v == null || (prevT != null && p.t - prevT > CHART_GAP_S)
        if (broken && out.isNotEmpty() && !out.last().isUnspecified) out.add(Offset.Unspecified)
        if (v != null) {
            val x = ((p.t - t0) / windowS * width).toFloat()
            val y = (height - (v - a) / span * height).toFloat()
            out.add(Offset(x, y))
        }
        prevT = p.t
    }
    while (out.isNotEmpty() && out.last().isUnspecified) out.removeAt(out.lastIndex)
    return out
}

/** The connected runs of [chartPoints] (a gap splits them). */
internal fun List<Offset>.segments(): List<List<Offset>> {
    val out = ArrayList<List<Offset>>()
    var cur = ArrayList<Offset>()
    for (o in this) {
        if (o.isUnspecified) {
            if (cur.isNotEmpty()) out.add(cur)
            cur = ArrayList()
        } else cur.add(o)
    }
    if (cur.isNotEmpty()) out.add(cur)
    return out
}

/** app.js `niceStep`: 1, 2, 5 or 10 times a power of ten. */
internal fun niceStep(raw: Double): Double {
    val r = if (raw <= 0.0) 1.0 else raw
    val p = 10.0.pow(floor(log10(r)))
    val n = r / p
    return (if (n <= 1) 1.0 else if (n <= 2) 2.0 else if (n <= 5) 5.0 else 10.0) * p
}

// ------------------------------------------------------------------------------------------------ the screen

private class Series(
    val name: String,
    val colour: Color,
    val pick: (HistoryPoint) -> Double?,
    val unit: String,
    val digits: Int = 1,
    val dashed: Boolean = false,
    val width: Float = 2f,
    val fill: Boolean = false,
    val heat: Boolean = false,
)

private val Ranges = listOf(5 to "5 min", 15 to "15 min", 60 to "1 hour")

/**
 * The History tab: room temperature with its target, heat exchanger temperature and supply voltage over the last 5, 15
 * or 60 minutes, drawn on three stacked canvases (no chart library). Touch or drag a chart for the
 * readings at that moment. The newest reading is the right edge, so a heater that went quiet leaves its last picture.
 */
@Composable
fun HistoryScreen(vm: HeaterViewModel, wide: Boolean) {
    val t = LocalHeaterTokens.current
    val points by vm.history.collectAsState()
    val snap by vm.snapshot.collectAsState()
    var range by rememberSaveable { mutableStateOf(15) }
    var selT by remember { mutableStateOf<Double?>(null) }
    val unit = snap.shown.tempUnit
    val nowT = points.lastOrNull()?.t ?: (System.currentTimeMillis() / 1000.0)
    val deg = if (DialMath.isF(unit)) "Â°F" else "Â°C"
    fun disp(c: Double?): Double? = c?.let { DialMath.toDisplay(it, unit) }

    val room = Series("Room", t.accent, { disp(it.cabin) }, deg, 1, width = 2.5f, fill = true, heat = true)
    val target = Series("Target", t.accentText, { disp(it.target) }, deg, 0, dashed = true, width = 1.5f)
    val exch = Series("Heat exchanger", t.accent2, { disp(it.case) }, deg, 0)
    val volt = Series("Supply voltage", t.cold, { it.voltage }, "V", 1)
    val hasData = points.any { it.t >= nowT - range * 60 }
    val h = if (wide) 1.25f else 1f

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "History",
                style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = 0.sp),
            )
            RangePicker(range) { range = it; selT = null }
        }
        val readout = selT?.let { st -> readoutText(snap.shown, points, range, nowT, st, listOfNotNull(room, target, exch.takeIf { snap.hasExchanger }, volt)) }
        Text(
            readout ?: if (hasData) "Touch a chart to read a value." else "Readings will appear here once the heater reports in.",
            Modifier.heightIn(min = 34.dp),
            style = TextStyle(color = if (readout != null) t.text else t.muted, fontFamily = t.fonts.body, fontSize = 12.sp),
        )
        ChartPane("Room and target", listOf(room, target), snap.shown, points, range, nowT, 200.dp * h, minSpan = 4.0, selT = selT, onSelect = { selT = it }, tag = "chart_room")
        if (snap.hasExchanger) ChartPane("Heat exchanger", listOf(exch), snap.shown, points, range, nowT, 130.dp * h, minSpan = 20.0, selT = selT, onSelect = { selT = it }, tag = "chart_exchanger")
        ChartPane("Supply voltage", listOf(volt), snap.shown, points, range, nowT, 110.dp * h, minSpan = 1.0, selT = selT, onSelect = { selT = it }, tag = "chart_voltage")
        Text(
            "History is kept while the app is open, up to one hour.",
            style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp),
        )
        Box(Modifier.height(64.dp))        // clear of the snackbar
    }
}

private fun readoutText(shown: Shown, points: List<HistoryPoint>, minutes: Int, nowT: Double, selT: Double, series: List<Series>): String? {
    val inWin = points.filter { it.t >= nowT - minutes * 60 && it.t <= nowT }
    val best = inWin.minByOrNull { abs(it.t - selT) } ?: return null
    val time = shown.stamp(Instant.ofEpochMilli((best.t * 1000).toLong()).atZone(ZoneId.systemDefault()).toLocalTime(), 's')
    val parts = series.mapNotNull { s -> s.pick(best)?.let { "${s.name} ${"%.${s.digits}f".format(Locale.ROOT, it)}${if (s.unit == "V") " V" else s.unit}" } }
    return (listOf(time) + parts).joinToString("  Â·  ")
}


@Composable
private fun RangePicker(selected: Int, onPick: (Int) -> Unit) {
    val t = LocalHeaterTokens.current
    val shape = RoundedCornerShape(10.dp)
    Row(Modifier.clip(shape).border(1.dp, t.line, shape).semantics { contentDescription = "Time range" }) {
        Ranges.forEach { (minutes, label) ->
            val on = minutes == selected
            Box(
                Modifier.heightIn(min = 40.dp).background(if (on) t.accent else Color.Transparent)
                    .semantics { role = Role.RadioButton; this.selected = on }
                    .clickable { onPick(minutes) }
                    .padding(horizontal = 12.dp).testTag("range_$minutes"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = TextStyle(
                        color = if (on) t.onAccent else t.text, fontFamily = t.fonts.body, fontSize = 13.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    ),
                )
            }
        }
    }
}

/** Holds one value built for one canvas size: [get] rebuilds only when the size changes (the owner is remembered per data). */
class SizeCache<T> {
    private var w = -1f
    private var h = -1f
    private var value: T? = null

    fun get(width: Float, height: Float, build: () -> T): T {
        val v = value
        if (v != null && w == width && h == height) return v
        return build().also { value = it; w = width; h = height }
    }
}

private class SeriesLine(val path: Path, val area: Path?, val dots: List<Offset>, val strokes: List<Stroke>, val series: Series)

private class PaneModel(
    val w: Float, val h: Float, val lo: Double, val hi: Double,
    val yLabels: List<Pair<Float, TextLayoutResult>>,
    val xLabels: List<Pair<Float, TextLayoutResult>>,
    val lines: List<SeriesLine>,
    val dash: PathEffect,
)

/** Room and target over the last 15 minutes, for the dashboard. */
@Composable
internal fun RoomTrend(vm: HeaterViewModel, snap: Snapshot) {
    val t = LocalHeaterTokens.current
    val unit = snap.shown.tempUnit
    val points by vm.history.collectAsState()
    var selT by remember { mutableStateOf<Double?>(null) }
    val deg = if (DialMath.isF(unit)) "Â°F" else "Â°C"
    fun disp(c: Double?): Double? = c?.let { DialMath.toDisplay(it, unit) }
    val nowT = points.lastOrNull()?.t ?: return
    ChartPane(
        "Last 15 minutes",
        listOf(
            Series("Room", t.accent, { disp(it.cabin) }, deg, 1, width = 2.5f, fill = true, heat = true),
            Series("Target", t.accentText, { disp(it.target) }, deg, 0, dashed = true, width = 1.5f),
        ),
        snap.shown, points, 15, nowT, 130.dp, minSpan = 4.0, selT = selT, onSelect = { selT = it }, tag = "chart_dashboard",
    )
}

@Composable
private fun ChartPane(
    title: String,
    series: List<Series>,
    shown: Shown,
    points: List<HistoryPoint>,
    minutes: Int,
    nowT: Double,
    height: androidx.compose.ui.unit.Dp,
    minSpan: Double,
    selT: Double?,
    onSelect: (Double?) -> Unit,
    tag: String,
) {
    val t = LocalHeaterTokens.current
    val measurer = rememberTextMeasurer()
    val nowRef = rememberUpdatedState(nowT)
    val selectRef = rememberUpdatedState(onSelect)
    // built once per (data, window, theme, size), not on every redraw
    val cache = remember(points, minutes, nowT, t, series.first().unit, shown.clock12h) { SizeCache<PaneModel>() }
    Panel(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 0.sp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                series.forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.size(width = 14.dp, height = 3.dp).background(s.colour))
                        Text(s.name, style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 11.sp))
                    }
                }
            }
        }
        val label = "$title chart, last $minutes minutes"
        Canvas(
            Modifier.fillMaxWidth().height(height).padding(top = 4.dp).testTag(tag)
                .semantics { contentDescription = label }
                // keyed on the window only: new readings must not restart a drag in progress. Only a horizontal drag is
                // taken, so a vertical swipe still scrolls the page.
                .pointerInput(minutes) {
                    val left = 40.dp.toPx()
                    val right = 8.dp.toPx()
                    fun at(x: Float): Double? {
                        val w = size.width - left - right
                        if (w <= 0f) return null
                        val f = ((x - left) / w).coerceIn(0f, 1f)
                        return nowRef.value - minutes * 60 + f * minutes * 60
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        selectRef.value(at(down.position.x))
                        val slop = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume(); selectRef.value(at(change.position.x)) }
                        if (slop != null) horizontalDrag(slop.id) { c -> c.consume(); selectRef.value(at(c.position.x)) }
                    }
                },
        ) {
            val model = cache.get(size.width, size.height) { buildPane(t, measurer, series, shown, points, minutes, nowT, minSpan) }
            drawPane(t, model, points, minutes, nowT, selT)
        }
    }
}

private fun DrawScope.buildPane(
    t: HeaterTokens,
    measurer: TextMeasurer,
    series: List<Series>,
    shown: Shown,
    points: List<HistoryPoint>,
    minutes: Int,
    nowT: Double,
    minSpan: Double,
): PaneModel {
    val left = 40.dp.toPx()
    val right = 8.dp.toPx()
    val bottom = 18.dp.toPx()
    val top = 4.dp.toPx()
    val w = (size.width - left - right).coerceAtLeast(0f)
    val h = (size.height - top - bottom).coerceAtLeast(0f)
    val windowS = minutes * 60
    var (lo, hi) = chartRange(points, windowS, nowT, series.map { it.pick }, minSpan, empty = 0.0 to minSpan)
    val step = niceStep((hi - lo) / (if (h > 140.dp.toPx()) 5 else 3))
    lo = floor(lo / step) * step
    hi = ceil(hi / step) * step
    if (hi - lo < step) hi = lo + step
    val axis = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 10.sp)
    val yLabels = ArrayList<Pair<Float, TextLayoutResult>>()
    var v = lo
    while (v <= hi + step * 1e-6) {
        val y = top + (h - ((v - lo) / (hi - lo) * h).toFloat())
        yLabels.add(y to measurer.measure(trim(v), axis))
        v += step
    }
    val xLabels = ArrayList<Pair<Float, TextLayoutResult>>()
    val every = if (minutes <= 5) 60 else if (minutes <= 15) 180 else 600
    val t0 = nowT - windowS
    val zone = ZoneId.systemDefault()
    var tick = ceil(t0 / every) * every
    while (tick <= nowT) {
        xLabels.add((left + ((tick - t0) / windowS * w).toFloat()) to measurer.measure(shown.stamp(Instant.ofEpochSecond(tick.toLong()).atZone(zone).toLocalTime()), axis))
        tick += every
    }
    val dashLen = 5.dp.toPx()
    val dash = PathEffect.dashPathEffect(floatArrayOf(dashLen, dashLen))
    val lines = series.map { s ->
        val segs = chartPoints(points, windowS, nowT, w, h, lo, hi, s.pick).segments()
        val path = Path()
        for (seg in segs) {
            path.moveTo(seg[0].x, seg[0].y)
            for (i in 1 until seg.size) path.lineTo(seg[i].x, seg[i].y)
        }
        val area = if (s.fill) Path().also { a ->
            for (seg in segs) {
                if (seg.size < 2) continue
                a.moveTo(seg[0].x, h)
                seg.forEach { a.lineTo(it.x, it.y) }
                a.lineTo(seg.last().x, h)
                a.close()
            }
        } else null
        val sw = s.width.dp.toPx()
        val widths = listOf(sw)
        SeriesLine(
            path, area, segs.filter { it.size == 1 }.map { it[0] },
            widths.map { Stroke(it, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = if (s.dashed) dash else null) }, s,
        )
    }
    return PaneModel(w, h, lo, hi, yLabels, xLabels, lines, dash)
}

private fun DrawScope.drawPane(t: HeaterTokens, m: PaneModel, points: List<HistoryPoint>, minutes: Int, nowT: Double, selT: Double?) {
    val left = 40.dp.toPx()
    val top = 4.dp.toPx()
    if (m.w <= 0f || m.h <= 0f) return
    for ((y, txt) in m.yLabels) {
        drawLine(t.line, Offset(left, y), Offset(left + m.w, y), 1f)
        drawText(txt, topLeft = Offset(left - 6.dp.toPx() - txt.size.width, y - txt.size.height / 2f))
    }
    for ((x, txt) in m.xLabels) {
        drawText(txt, topLeft = Offset((x - txt.size.width / 2f).coerceIn(0f, size.width - txt.size.width), top + m.h + 4.dp.toPx()))
    }
    translate(left, top) {
        clipRect(-4f, -4f, m.w + 4f, m.h + 4f) {
            for (line in m.lines) {
                val s = line.series
                line.area?.let { drawPath(it, s.colour.copy(alpha = 0.13f)) }
                if (s.heat) {
                    drawPath(line.path, Brush.verticalGradient(t.arcStops.reversed(), startY = 0f, endY = m.h), style = line.strokes[0])
                } else {
                    drawPath(line.path, s.colour, style = line.strokes[0])
                }
                for (d in line.dots) drawCircle(s.colour, s.width.dp.toPx(), d)
            }
            if (selT != null) {
                val t0 = nowT - minutes * 60
                var best: HistoryPoint? = null
                for (p in points) if (p.t >= t0 && p.t <= nowT && (best == null || abs(p.t - selT) < abs(best.t - selT))) best = p
                if (best != null) {
                    val x = ((best.t - t0) / (minutes * 60) * m.w).toFloat()
                    drawLine(t.muted, Offset(x, 0f), Offset(x, m.h), 1f, pathEffect = m.dash)
                    for (l in m.lines) l.series.pick(best)?.let { value ->
                        drawCircle(l.series.colour, 4.dp.toPx(), Offset(x, (m.h - (value - m.lo) / (m.hi - m.lo) * m.h).toFloat()))
                    }
                }
            }
        }
    }
}


private fun trim(v: Double): String {
    val r = Math.round(v * 100) / 100.0
    return if (r == floor(r)) r.toInt().toString() else r.toString()
}
