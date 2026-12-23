package com.dieselheater.app.ui.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.dieselheater.core.looks.Look
import com.dieselheater.core.looks.Looks
import com.dieselheater.core.looks.Palette

/** A button's look: a fill (gradient fillA -> fillB, equal for flat), label colour and outline. */
@Immutable
data class ButtonLook(val fillA: Color, val fillB: Color, val label: Color, val border: Color)

/** The colours of the current look, as the screens use them. Everything here comes from the theme engine ([Looks]). */
@Immutable
data class HeaterTokens(
    val palette: Palette,
    val bg: Color,
    /** The soft light behind the page. */
    val glow: Color,
    val surface: Color,
    val raised: Color,
    val menu: Color,
    val line: Color,
    val track: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val accent2: Color,
    val cold: Color,
    val ok: Color,
    val warn: Color,
    val danger: Color,
    val isGlass: Boolean,
    val fonts: HeaterFonts,
    val isDark: Boolean,
    /** Every colour that can be behind text. */
    val backdrops: List<Color>,
    /** Accent for text (target line, values). */
    val accentText: Color,
    /** Red for text and outlines on the page (fault text, stale tags). */
    val dangerText: Color,
    /** Fill behind the E-STOP / fault banner and the label colour on it. */
    val dangerFill: Color,
    val onDanger: Color,
    /** Label colour on [accent] fills (progress fills, selected chips). */
    val onAccent: Color,
    val main: ButtonLook,
    val turbo: ButtonLook,
    val burn: ButtonLook,
    /** Gradient stops for temperature: cold, warm, hot. The same in every theme, because they mean something. */
    val arcStops: List<Color>,
)

object HeaterPalettes {
    private fun c(rgb: Int) = Color(0xFF000000 or rgb.toLong())

    fun of(p: Palette): HeaterTokens {
        val plain = ButtonLook(c(p.raised), c(p.raised), c(p.text), c(p.line))
        return HeaterTokens(
            palette = p, bg = c(p.bg), glow = c(p.glow), surface = c(p.surface), raised = c(p.raised), menu = c(p.menu),
            line = c(p.line), track = c(p.track), text = c(p.text), muted = c(p.muted), accent = c(p.accent), accent2 = c(p.accent2),
            cold = c(p.cold), ok = c(p.ok), warn = c(p.warn), danger = c(p.stop), isGlass = p.glass, fonts = HeaterTypefaces.standard,
            isDark = p.dark, backdrops = p.backgrounds().map(::c), accentText = c(p.accentText), dangerText = c(p.bad),
            dangerFill = c(p.stop), onDanger = c(p.onStop), onAccent = c(p.onAccent),
            main = ButtonLook(c(p.accent), c(p.accent2), c(p.onAccent), Color.Transparent), turbo = plain, burn = plain,
            arcStops = if (p.dark) listOf(Color(0xFF89CEF6), Color(0xFFFFC36B), Color(0xFFFF6A3C))
                else listOf(Color(0xFF2F7DB8), Color(0xFFC98516), Color(0xFFD0411C)),
        )
    }

    fun of(look: Look): HeaterTokens = of(Looks.make(look))
}

/** The look in the settings, with "system" resolved to light or dark. */
fun lookOf(mode: String, colour: String, surface: String, custom: String, systemDark: Boolean): Look =
    Look(if (mode == "system") (if (systemDark) "dark" else "light") else mode, colour, surface, custom)

/** `#rrggbb` (config look_custom) -> Color, or [fallback] when malformed. */
fun parseHexColor(s: String?, fallback: Color): Color {
    val t = s?.trim()?.removePrefix("#") ?: return fallback
    if (t.length != 6) return fallback
    val v = t.toLongOrNull(16) ?: return fallback
    return Color(0xFF000000 or v)
}

val LocalHeaterTokens = compositionLocalOf { HeaterPalettes.of(Look("dark", "ember", "glass")) }

/** True when decorative animation must stop: `calm_visuals` is on, or the system animator scale is 0. */
val LocalCalm = compositionLocalOf { false }

@Composable
private fun animatorScaleIsZero(): Boolean {
    val ctx = LocalContext.current
    var zero by remember { mutableStateOf(readZero(ctx)) }
    DisposableEffect(ctx) {
        val resolver = ctx.contentResolver
        val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { zero = readZero(ctx) }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, obs)
        onDispose { resolver.unregisterContentObserver(obs) }
    }
    return zero
}

private fun readZero(ctx: android.content.Context): Boolean =
    try {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (_: Exception) {
        false
    }

@Composable
fun HeaterTheme(look: Look, calm: Boolean, content: @Composable () -> Unit) {
    val tokens = remember(look) { HeaterPalettes.of(look) }
    val effectiveCalm = calm || animatorScaleIsZero()
    val scheme = remember(tokens) {
        val base = if (tokens.isDark) darkColorScheme() else lightColorScheme()
        base.copy(
            primary = tokens.accent, onPrimary = tokens.onAccent, primaryContainer = tokens.raised, onPrimaryContainer = tokens.text,
            secondary = tokens.accent2, onSecondary = tokens.onAccent, secondaryContainer = tokens.raised, onSecondaryContainer = tokens.text,
            tertiary = tokens.accent, onTertiary = tokens.onAccent, tertiaryContainer = tokens.raised, onTertiaryContainer = tokens.text,
            background = tokens.bg, onBackground = tokens.text, surface = tokens.surface, onSurface = tokens.text,
            surfaceVariant = tokens.raised, onSurfaceVariant = tokens.muted, surfaceTint = Color.Transparent,
            surfaceContainerLowest = tokens.surface, surfaceContainerLow = tokens.menu, surfaceContainer = tokens.menu,
            surfaceContainerHigh = tokens.menu, surfaceContainerHighest = tokens.raised,
            inverseSurface = tokens.text, inverseOnSurface = tokens.bg, inversePrimary = tokens.accent,
            error = tokens.dangerText, onError = tokens.bg, outline = tokens.line, outlineVariant = tokens.line,
        )
    }
    val typography = remember(tokens.fonts) {
        val d = Typography()
        val f = tokens.fonts.body
        Typography(
            displayLarge = d.displayLarge.copy(fontFamily = f), displayMedium = d.displayMedium.copy(fontFamily = f),
            displaySmall = d.displaySmall.copy(fontFamily = f), headlineLarge = d.headlineLarge.copy(fontFamily = f),
            headlineMedium = d.headlineMedium.copy(fontFamily = f), headlineSmall = d.headlineSmall.copy(fontFamily = f),
            titleLarge = d.titleLarge.copy(fontFamily = f), titleMedium = d.titleMedium.copy(fontFamily = f),
            titleSmall = d.titleSmall.copy(fontFamily = f), bodyLarge = d.bodyLarge.copy(fontFamily = f),
            bodyMedium = d.bodyMedium.copy(fontFamily = f), bodySmall = d.bodySmall.copy(fontFamily = f),
            labelLarge = d.labelLarge.copy(fontFamily = f), labelMedium = d.labelMedium.copy(fontFamily = f),
            labelSmall = d.labelSmall.copy(fontFamily = f),
        )
    }
    CompositionLocalProvider(LocalHeaterTokens provides tokens, LocalCalm provides effectiveCalm) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}
