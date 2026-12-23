package com.dieselheater.core.looks

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** What the user picked: [mode] light | dark | black, a colour theme (or "custom" with [custom] = #rrggbb), glass | flat. */
data class Look(val mode: String, val colour: String, val surface: String, val custom: String = "")

/** Every colour the app uses, as 0xRRGGBB. */
data class Palette(
    val bg: Int, val glow: Int, val surface: Int, val raised: Int, val menu: Int, val line: Int, val lineSoft: Int, val track: Int,
    val text: Int, val muted: Int, val faint: Int, val accent: Int, val accent2: Int, val onAccent: Int, val accentText: Int,
    val warn: Int, val bad: Int, val ok: Int, val cold: Int, val stop: Int, val onStop: Int,
    val dark: Boolean, val black: Boolean, val glass: Boolean, val strong: Boolean,
) {
    fun colours(): Map<String, Int> = mapOf(
        "bg" to bg, "glow" to glow, "surface" to surface, "raised" to raised, "menu" to menu, "line" to line, "lineSoft" to lineSoft,
        "track" to track, "text" to text, "muted" to muted, "faint" to faint, "accent" to accent, "accent2" to accent2,
        "onAccent" to onAccent, "accentText" to accentText, "warn" to warn, "bad" to bad, "ok" to ok, "cold" to cold,
        "stop" to stop, "onStop" to onStop,
    )

    /** Everything text can sit on, including the brightest (dark looks) or darkest (light looks) a glass panel gets. */
    fun backgrounds(): List<Int> =
        listOf(bg, surface, raised, menu) + if (glass) listOf(glow, if (dark) Looks.GLASS_DARK else Looks.GLASS_LIGHT) else emptyList()
}

/**
 * The theme engine: one seed colour and a mode give every colour the app uses, always readable. A port of the Windows
 * app's `looks.js`; `tools/gen_looks.js` writes the vectors `LooksTest` holds this to.
 */
object Looks {
    class Theme(val key: String, val name: String, val seed: String, val turn: Double, val lean: Double = 0.0, val strong: Boolean = false)

    val THEMES = listOf(
        Theme("ember", "Ember", "#ff9a4d", -22.0, lean = -14.0),
        Theme("amber", "Amber", "#efc05f", -28.0),
        Theme("sunset", "Sunset", "#ff8fa3", 35.0),
        Theme("forest", "Forest", "#7fd8a4", 40.0),
        Theme("ocean", "Ocean", "#6fc3f7", 35.0),
        Theme("colourful", "Colourful", "#b79cff", 110.0),
        Theme("slate", "Slate", "#a9bfe3", -20.0),
        Theme("mono", "Graphite", "#c6c6c6", 0.0),
        Theme("high-contrast", "High contrast", "#ffd84d", 0.0, strong = true),
    )

    const val GLASS_DARK = 0x525252
    const val GLASS_LIGHT = 0xb8b8b8
    private const val CUSTOM_DEFAULT = "#ff8a3d"
    private const val WHITE = 0xffffff
    private val HEX = Regex("#[0-9a-fA-F]{6}")

    fun parse(hex: String): Int = hex.substring(1).toInt(16)
    fun hex(c: Int): String = "#%06x".format(c)

    private fun toLin(v: Double) = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    private fun toGam(v: Double) = if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - 0.055
    private fun lin(c: Int) = DoubleArray(3) { toLin((c shr (16 - 8 * it) and 255) / 255.0) }

    private class Lch(val l: Double, val c: Double, val h: Double)

    private fun toLch(colour: Int): Lch {
        val (r, g, b) = lin(colour)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        val a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val bb = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        val c = sqrt(a * a + bb * bb)
        val light = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
        return if (c < 0.002) Lch(light, 0.0, 0.0) else Lch(light, c, Math.toDegrees(atan2(bb, a)))
    }

    private fun lchLin(l0: Double, c: Double, h: Double): DoubleArray {
        val a = c * cos(Math.toRadians(h))
        val b = c * sin(Math.toRadians(h))
        val l = (l0 + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val m = (l0 - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val s = (l0 - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        return doubleArrayOf(
            4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
        )
    }

    /** OKLCH to a screen colour; what doesn't fit the screen loses chroma, never lightness. */
    fun lch(l: Double, chroma: Double, h: Double): Int {
        var c = chroma
        for (i in 0 until 40) {
            if (lchLin(l, c, h).all { it > -0.0005 && it < 1.0005 }) break
            c *= 0.92
        }
        return lchLin(l, c, h).fold(0) { acc, x ->
            (acc shl 8) or floor(toGam(x.coerceIn(0.0, 1.0)).coerceIn(0.0, 1.0) * 255 + 0.5).toInt()
        }
    }

    private fun lum(c: Int) = lin(c).let { 0.2126 * it[0] + 0.7152 * it[1] + 0.0722 * it[2] }

    fun contrast(a: Int, b: Int): Double {
        val x = lum(a)
        val y = lum(b)
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }

    /** The first lightness from [l0] towards white ([up]) or black that reads on every background. */
    private fun readable(l0: Double, c: Double, h: Double, bgs: List<Int>, need: Double, up: Boolean): Int {
        var l = l0
        while (true) {
            val x = lch(l, c, h)
            if (bgs.all { contrast(x, it) >= need }) return x
            if (if (up) l >= 1 else l <= 0) return if (up) WHITE else 0
            l = if (up) min(1.0, l + 0.01) else max(0.0, l - 0.01)
        }
    }

    fun make(look: Look): Palette {
        val def = THEMES.firstOrNull { it.key == look.colour }
            ?: Theme("custom", "Custom", if (HEX.matches(look.custom)) look.custom else CUSTOM_DEFAULT, -22.0)
        val strong = def.strong
        val dark = look.mode != "light"
        val black = look.mode == "black"
        val glass = look.surface == "glass"
        val seed = toLch(parse(def.seed))
        val sl = seed.l
        val sc = seed.c
        val h = seed.h
        val t = if (strong) 0.0 else min(1.0, sc / 0.13)
        val h2 = h + def.turn
        fun n(l: Double, c: Double) = lch(l, c * t, h + def.lean)
        val base = if (dark) intArrayOf(
            if (black) 0 else n(0.155, 0.014), n(if (black) 0.2 else 0.31, if (black) 0.05 else 0.075), n(if (black) 0.15 else 0.215, 0.02),
            n(if (black) 0.21 else 0.27, 0.024), n(if (black) 0.18 else 0.24, 0.022),
            n(if (strong) 0.8 else 0.4, 0.03), n(if (strong) 0.6 else 0.31, 0.026), n(0.38, 0.03),
        ) else intArrayOf(
            n(0.925, 0.016), n(0.985, 0.012), n(0.975, 0.008), n(0.995, 0.003), n(0.99, 0.005),
            n(if (strong) 0.3 else 0.8, 0.03), n(if (strong) 0.5 else 0.87, 0.022), n(0.82, 0.03),
        )
        val surface = base[2]
        val bgs = listOf(base[0], surface, base[3], base[4]) + if (glass) listOf(base[1], if (dark) GLASS_DARK else GLASS_LIGHT) else emptyList()
        fun ink(l: Double, c: Double, need: Double) = readable(l, c * t, h, bgs, need, dark)
        // On light looks the button colours also carry white labels
        fun onLight(l: Double, c: Double, hue: Double, on: List<Int>) =
            readable(toLch(readable(l, c, hue, listOf(surface), 4.6, false)).l, c, hue, on, 3.0, false)
        val small = if (strong) 7.0 else 4.5
        val accent = if (dark) readable(sl.coerceIn(0.74, 0.88), sc, h, bgs, 3.0, true) else onLight(min(sl, 0.58), max(sc, 0.09 * t), h, bgs)
        val accent2 = if (dark) readable((sl - 0.08).coerceIn(0.66, 0.82), min(sc * 1.15, 0.2), h2, listOf(surface), 3.0, true)
            else onLight(0.54, max(sc, 0.1 * t), h2, listOf(surface))
        // Meaning, not decoration: the same in every theme, moved only as far as reading needs
        fun sig(l: Double, c: Double, hue: Double) = readable(l, c, hue, bgs, 4.5, dark)
        return Palette(
            bg = base[0], glow = base[1], surface = surface, raised = base[3], menu = base[4], line = base[5], lineSoft = base[6], track = base[7],
            text = if (strong) (if (dark) WHITE else 0) else ink(if (dark) 0.975 else 0.23, 0.014, 7.0),
            muted = ink(if (dark) 0.82 else 0.44, 0.03, small),
            faint = ink(if (dark) 0.74 else 0.5, 0.03, small),
            accent = accent, accent2 = accent2,
            onAccent = if (contrast(WHITE, accent) >= 4.5 && contrast(WHITE, accent2) >= 4.5) WHITE
                else readable(0.24, 0.04 * t, h, listOf(accent, accent2), 4.5, false),
            accentText = readable(if (dark) sl.coerceIn(0.76, 0.9) else 0.5, sc, h, bgs, 4.5, dark),
            warn = sig(if (dark) 0.8 else 0.5, 0.13, 75.0),
            bad = sig(if (dark) 0.72 else 0.5, 0.17, 25.0),
            ok = sig(if (dark) 0.78 else 0.48, 0.13, 160.0),
            cold = sig(if (dark) 0.78 else 0.5, 0.09, 235.0),
            stop = 0xc62a30, onStop = WHITE,
            dark = dark, black = black, glass = glass, strong = strong,
        )
    }

    class Reading(val label: String, val ratio: Double, val need: Double)

    /** The legibility check: the worst contrast of each text colour, with what it needs (WCAG AA; AAA for body text). */
    fun check(p: Palette): List<Reading> {
        val bgs = p.backgrounds()
        fun worst(c: Int, on: List<Int> = bgs) = on.minOf { contrast(c, it) }
        return listOf(
            Reading("Text", worst(p.text), 7.0), Reading("Labels", worst(p.muted), 4.5), Reading("Small print", worst(p.faint), 4.5),
            Reading("Highlights", worst(p.accentText), 4.5), Reading("Warnings", worst(p.warn), 4.5), Reading("Faults", worst(p.bad), 4.5),
            Reading("Good", worst(p.ok), 4.5), Reading("Cold", worst(p.cold), 4.5), Reading("Controls", worst(p.accent), 3.0),
            Reading("Buttons", worst(p.onAccent, listOf(p.accent, p.accent2)), 4.5),
            Reading("Emergency stop", contrast(p.onStop, p.stop), 4.5),
        )
    }

    /** The linear value the scene shader's tone curve turns back into [y]. */
    fun inverseTone(y: Double): Double {
        val a = 2.51 - 2.43 * y
        val b = 0.03 - 0.59 * y
        val c = -0.14 * y
        return (-b + sqrt(b * b - 4 * a * c)) / (2 * a)
    }

    fun sceneColour(c: Int): FloatArray = lin(c).map { inverseTone(min(it, 0.98)).toFloat() }.toFloatArray()

    fun random(next: () -> Double): Int = lch(0.78, 0.06 + 0.12 * next(), 360 * next())
}
