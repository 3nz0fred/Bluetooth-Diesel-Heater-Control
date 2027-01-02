package com.dieselheater.app.ui.components

import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max

/** Text inside a drawing or a bar of fixed size grows with the text size only up to [most] times. */
@Composable
fun CapText(most: Float, content: @Composable () -> Unit) {
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides if (d.fontScale > most) Density(d.density, most) else d, content = content)
}

/** Asks for room for the longest word of [text]: on its own a text counts "room-temperature" as two, and is then broken inside one of them. */
@Composable
fun Modifier.wholeWords(text: String, style: TextStyle): Modifier {
    val measurer = rememberTextMeasurer()
    val width = remember(text, style, measurer) { text.split(' ', '\n').maxOf { measurer.measure(it, style, softWrap = false).size.width } }
    return widthIn(min = with(LocalDensity.current) { width.toDp() })
}

/** Whether the longest word of each fits its share, so that none is broken in two. */
private fun fits(items: List<Measurable>, widths: List<Int>) = items.indices.all { items[it].minIntrinsicWidth(Constraints.Infinity) <= widths[it] }

private fun shares(total: Int, gap: Int, weights: List<Float>): List<Int> {
    val room = max(0, total - gap * (weights.size - 1))
    return weights.map { (room * it / weights.sum()).toInt() }
}

/** Side by side in shares of [weights]. Where a word would not fit, the first goes on a line of its own, and so on. */
@Composable
fun FitRow(modifier: Modifier = Modifier, weights: List<Float> = emptyList(), gap: Dp = 8.dp, content: @Composable () -> Unit) {
    Layout(content, modifier) { items, constraints ->
        val space = gap.roundToPx()
        val lines = ArrayList<List<Pair<Placeable, Int>>>()
        var from = 0
        while (from < items.size) {
            val rest = items.subList(from, items.size)
            val widths = shares(constraints.maxWidth, space, rest.indices.map { weights.getOrElse(from + it) { 1f } })
            val line = if (rest.size == 1 || fits(rest, widths)) rest.zip(widths) else listOf(rest[0] to constraints.maxWidth)
            var x = 0
            lines += line.map { (item, w) -> item.measure(Constraints.fixedWidth(w)) to x.also { x += w + space } }
            from += line.size
        }
        val heights = lines.map { l -> l.maxOf { it.first.height } }
        layout(constraints.maxWidth, heights.sum() + space * max(0, lines.size - 1)) {
            var y = 0
            lines.forEachIndexed { i, l -> l.forEach { (p, x) -> p.placeRelative(x, y) }; y += heights[i] + space }
        }
    }
}

/** Equal columns: the first number of [columns] at which no word is broken, else the last. */
@Composable
fun FitGrid(columns: List<Int>, modifier: Modifier = Modifier, gap: Dp = 8.dp, lineGap: Dp = gap, bottom: Boolean = false, content: @Composable () -> Unit) {
    Layout(content, modifier) { items, constraints ->
        val space = gap.roundToPx()
        val between = lineGap.roundToPx()
        fun width(n: Int) = max(0, (constraints.maxWidth - space * (n - 1)) / n)
        val n = columns.firstOrNull { c -> fits(items, items.map { width(c) }) } ?: columns.last()
        val lines = items.map { it.measure(Constraints.fixedWidth(width(n))) }.chunked(n)
        val heights = lines.map { l -> l.maxOf { it.height } }
        layout(constraints.maxWidth, heights.sum() + between * max(0, lines.size - 1)) {
            var y = 0
            lines.forEachIndexed { i, l ->
                l.forEachIndexed { j, p -> p.placeRelative(j * (width(n) + space), y + if (bottom) heights[i] - p.height else 0) }
                y += heights[i] + between
            }
        }
    }
}

/** Words on the left and [end] at the right edge; [end] goes underneath where the longest word would not fit beside it. */
@Composable
fun BesideOrBelow(modifier: Modifier = Modifier, gap: Dp = 10.dp, end: @Composable () -> Unit, words: @Composable () -> Unit) {
    Layout(contents = listOf(words, { Row(verticalAlignment = Alignment.CenterVertically) { end() } }), modifier) { (first, second), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val e = second.first().measure(loose)
        val room = constraints.maxWidth - e.width - gap.roundToPx()
        val beside = first.first().minIntrinsicWidth(Constraints.Infinity) <= room
        val w = first.first().measure(if (beside) loose.copy(maxWidth = room) else loose)
        val below = 6.dp.roundToPx()
        val height = max(constraints.minHeight, if (beside) max(w.height, e.height) else w.height + below + e.height)
        layout(constraints.maxWidth, height) {
            w.placeRelative(0, if (beside) (height - w.height) / 2 else 0)
            if (beside) e.placeRelative(constraints.maxWidth - e.width, (height - e.height) / 2) else e.placeRelative(0, w.height + below)
        }
    }
}
