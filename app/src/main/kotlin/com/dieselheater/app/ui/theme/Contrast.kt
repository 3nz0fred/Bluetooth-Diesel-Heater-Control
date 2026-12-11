package com.dieselheater.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import kotlin.math.pow

/** WCAG 2.x relative luminance of an opaque sRGB colour. */
fun relativeLuminance(c: Color): Double {
    fun lin(v: Float): Double {
        val x = v.toDouble()
        return if (x <= 0.04045) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
}

/** WCAG contrast ratio (1..21) between two opaque colours; argument order does not matter. */
fun contrast(a: Color, b: Color): Double {
    val la = relativeLuminance(a)
    val lb = relativeLuminance(b)
    val hi = maxOf(la, lb)
    val lo = minOf(la, lb)
    return (hi + 0.05) / (lo + 0.05)
}

internal const val MIN_TEXT_CONTRAST = 4.5

/**
 * [fg] nudged towards [target] (white on dark themes, deep ink on light themes) until it reads at >= [minRatio]
 * against every colour in [bgs]; unchanged when it already does. Used for user-picked neon colours so any pick
 * stays legible.
 */
internal fun liftToLegible(
    fg: Color,
    bgs: List<Color>,
    target: Color = Color.White,
    minRatio: Double = 4.55,
): Color {
    fun ok(c: Color) = bgs.all { contrast(c, it) >= minRatio }
    if (ok(fg)) return fg
    for (step in 1..40) {
        val c = lerp(fg, target, step / 40f)
        if (ok(c)) return c
    }
    return target
}

/** Whichever of dark ink or white reads better on [fill]. */
internal fun inkOn(fill: Color, dark: Color = Color(0xFF09000E)): Color =
    if (contrast(dark, fill) >= contrast(Color.White, fill)) dark else Color.White

internal fun Color.over(bg: Color): Color = compositeOver(bg)
