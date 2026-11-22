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
 * [fg] nudged towards white (the neon themes are all dark) until it reads at >= [min] against every
 * colour in [backgrounds]; unchanged when it already does. Used for user-picked neon colours so a dark
 * pick can never make text unreadable.
 */
internal fun liftToLegible(fg: Color, backgrounds: List<Color>, min: Double = MIN_TEXT_CONTRAST): Color {
    fun ok(c: Color) = backgrounds.all { contrast(c, it) >= min }
    if (ok(fg)) return fg
    for (step in 1..40) {
        val c = lerp(fg, Color.White, step / 40f)
        if (ok(c)) return c
    }
    return Color.White
}

/** Whichever of dark ink or white reads better on [fill]. */
internal fun inkOn(fill: Color, dark: Color = Color(0xFF12001A)): Color =
    if (contrast(dark, fill) >= contrast(Color.White, fill)) dark else Color.White

internal fun Color.over(bg: Color): Color = compositeOver(bg)
