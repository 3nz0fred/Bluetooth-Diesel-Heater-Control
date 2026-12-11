package com.dieselheater.app.ui.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext

/** The `theme` setting (config.AppConfig `theme`): system | light | dark | colourful | colourful_light | neon | neon_light | glass | glass_light. */
enum class ThemeChoice(val configKey: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    COLOURFUL("colourful"),
    COLOURFUL_LIGHT("colourful_light"),
    NEON("neon"),
    NEON_LIGHT("neon_light"),
    GLASS("glass"),
    GLASS_LIGHT("glass_light");

    companion object {
        fun fromConfig(s: String?): ThemeChoice =
            entries.firstOrNull { it.configKey == s } ?: SYSTEM
    }
}

/** The neon colour presets of the mockup's picker: (glow, accent). */
enum class NeonPreset(val glow: Color, val accent: Color) {
    Synthwave(Color(0xFFFF2BD6), Color(0xFF00F0FF)),
    Acid(Color(0xFFB6FF00), Color(0xFFFF00A0)),
    Blade(Color(0xFFFF7A00), Color(0xFF00FFD0)),
    Ice(Color(0xFF00B3FF), Color(0xFFA855FF)),
    Inferno(Color(0xFFFF1F3D), Color(0xFFFFD400)),
}

/** A button's look: a fill (gradient fillA -> fillB, equal for flat), label colour and outline. */
@Immutable
data class ButtonLook(val fillA: Color, val fillB: Color, val label: Color, val border: Color)

/**
 * Design tokens, from the approved mockup's CSS: `.ph` (Dark base), `.ph.light`, `.ph.colour`, `.ph.neon`.
 * Colours with alpha (surface, line, muted in Colourful/Neon) are composited over [bg] / [backdrops].
 */
@Immutable
data class HeaterTokens(
    val bg: Color,
    val surface: Color,
    val line: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val accent2: Color,
    val cold: Color,
    val ok: Color,
    val danger: Color,
    val neonGlow: Color,
    val neonAccent: Color,
    val isNeon: Boolean,
    val isColourful: Boolean,
    val isGlass: Boolean = false,
    val fonts: HeaterFonts,
    // -- beyond the mockup's variables: what the contrast rules need ----------------------------
    val isDark: Boolean,
    /** Every colour the page can be behind text: [bg] plus (Colourful) the gradient's brightest peaks. */
    val backdrops: List<Color>,
    /** Accent used for text (target line, values): [accent] where that reads, a deeper/lighter shade where not. */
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
    /** Gradient stops of the dial's value arc (cold -> amber -> ember); a single colour in Neon. */
    val arcStops: List<Color>,
)

object HeaterPalettes {
    private val Red = Color(0xFFC62A30)          // E-STOP fill: white label 5.6:1 (mockup #e5484d gave 3.9:1)

    private fun plain(
        dark: Boolean, bg: Long, sur: Long, line: Long, tx: Long, mu: Long, ac: Long, ac2: Long, ok: Long,
        accentText: Long, dangerText: Long,
    ): HeaterTokens {
        val bgC = Color(bg); val surC = Color(sur); val txC = Color(tx)
        val flat = ButtonLook(surC, surC, txC, Color(line))
        val neonDefault = NeonPreset.Synthwave
        return HeaterTokens(
            bg = bgC, surface = surC, line = Color(line), text = txC, muted = Color(mu),
            accent = Color(ac), accent2 = Color(ac2), cold = Color(0xFF6FA8D8), ok = Color(ok),
            danger = Red, neonGlow = neonDefault.glow, neonAccent = neonDefault.accent,
            isNeon = false, isColourful = false, fonts = HeaterTypefaces.standard,
            isDark = dark, backdrops = listOf(bgC),
            accentText = Color(accentText), dangerText = Color(dangerText),
            dangerFill = Red, onDanger = Color.White, onAccent = if (dark) bgC else txC,
            main = ButtonLook(txC, txC, bgC, Color.Transparent),   // `.btn.main{background:var(--tx);color:var(--bg)}`
            turbo = flat, burn = flat,
            arcStops = listOf(Color(0xFF6FA8D8), Color(0xFFF0A840), Color(0xFFEC6534)),
        )
    }

    /** `.ph.light` */
    val light: HeaterTokens by lazy {
        plain(false, 0xFFEEF2F6, 0xFFFFFFFF, 0xFFD6DEE6, 0xFF15202C, 0xFF5B6B7C, 0xFFD98B16, 0xFFD9531F, 0xFF1F9B6E,
            accentText = 0xFF8A5300, dangerText = 0xFFB3202A)
    }

    /** `.ph` base */
    val dark: HeaterTokens by lazy {
        plain(true, 0xFF121A24, 0xFF1A2533, 0xFF2A3849, 0xFFE7EEF6, 0xFF8D9FB3, 0xFFF0A840, 0xFFEC6534, 0xFF49C296,
            accentText = 0xFFF0A840, dangerText = 0xFFFF6B70)
    }

    /**
     * `.ph.colour`. The mockup's radial glows are capped so that white text still reads at their peaks
     * (violet 50%, teal 30%, orange 35% instead of full strength): see [colourfulGlows].
     */
    val colourful: HeaterTokens by lazy {
        val base = Color(0xFF1B1036)
        val peaks = colourfulGlows.map { it.peak.over(base) }
        HeaterTokens(
            bg = base, surface = Color(0x1AFFFFFF), line = Color(0x2EFFFFFF), text = Color.White,
            muted = Color(0xCCFFFFFF), accent = Color(0xFFFFB547), accent2 = Color(0xFFFF5E7E),
            cold = Color(0xFF6FA8D8), ok = Color(0xFF3FF2C1),
            danger = Red, neonGlow = NeonPreset.Synthwave.glow, neonAccent = NeonPreset.Synthwave.accent,
            isNeon = false, isColourful = true, fonts = HeaterTypefaces.standard,
            isDark = true, backdrops = listOf(base) + peaks,
            accentText = Color(0xFFFFC566), dangerText = Color(0xFFFFC9CD),
            dangerFill = Red, onDanger = Color.White, onAccent = Color(0xFF2A1100),
            main = ButtonLook(Color(0xFF3FF2C1), Color(0xFF3A8BFF), Color(0xFF04121F), Color.Transparent),
            turbo = ButtonLook(Color(0xFFFFB547), Color(0xFFFF6A3D), Color(0xFF2A1100), Color.Transparent),
            burn = ButtonLook(Color(0xFFD42A55), Color(0xFF8F2FE0), Color.White, Color.Transparent),
            arcStops = listOf(Color(0xFF3FF2C1), Color(0xFFFFB547), Color(0xFFFF5E7E)),
        )
    }

    val colourfulLight: HeaterTokens by lazy {
        val base = Color(0xFFEFE9FF)
        val peaks = colourfulLightGlows.map { it.peak.over(base) }
        HeaterTokens(
            bg = base, surface = Color(0xDCF7F2FF), line = Color(0x2E1A1033), text = Color(0xFF1A1033),
            muted = Color(0xFF4F436E), accent = Color(0xFFF59E0B), accent2 = Color(0xFFE11D48),
            cold = Color(0xFF0284C7), ok = Color(0xFF0F8A62),
            danger = Red, neonGlow = NeonPreset.Synthwave.glow, neonAccent = NeonPreset.Synthwave.accent,
            isNeon = false, isColourful = true, fonts = HeaterTypefaces.standard,
            isDark = false, backdrops = listOf(base) + peaks,
            accentText = Color(0xFF5B21B6), dangerText = Color(0xFF8E0E19),
            dangerFill = Red, onDanger = Color.White, onAccent = Color(0xFF1A1033),
            main = ButtonLook(Color(0xFF0F766E), Color(0xFF1D4ED8), Color.White, Color.Transparent),
            turbo = ButtonLook(Color(0xFFFBBF24), Color(0xFFFB923C), Color(0xFF231000), Color.Transparent),
            burn = ButtonLook(Color(0xFFBE185D), Color(0xFF7E22CE), Color.White, Color.Transparent),
            arcStops = listOf(Color(0xFF0D9488), Color(0xFFF59E0B), Color(0xFFE11D48)),
        )
    }

    val glass: HeaterTokens by lazy {
        val base = Color(0xFF081120)
        val peaks = glassGlows.map { it.peak.over(base) }
        HeaterTokens(
            bg = base, surface = Color(0x18FFFFFF), line = Color(0x40FFFFFF), text = Color(0xFFF4F8FF),
            muted = Color(0xE6E8F1FC), accent = Color(0xFF38BDF8), accent2 = Color(0xFFF59E0B),
            cold = Color(0xFF7DD3FC), ok = Color(0xFF34D399),
            danger = Red, neonGlow = NeonPreset.Synthwave.glow, neonAccent = NeonPreset.Synthwave.accent,
            isNeon = false, isColourful = false, isGlass = true, fonts = HeaterTypefaces.standard,
            isDark = true, backdrops = listOf(base) + peaks,
            accentText = Color(0xFFB3E5FC), dangerText = Color(0xFFFFC9CD),
            dangerFill = Red, onDanger = Color.White, onAccent = Color(0xFF04131F),
            main = ButtonLook(Color(0xFF38BDF8), Color(0xFF60A5FA), Color(0xFF04101C), Color(0x55FFFFFF)),
            turbo = ButtonLook(Color(0x2EFFFFFF), Color(0x1AFFFFFF), Color(0xFFF4F8FF), Color(0x55FFFFFF)),
            burn = ButtonLook(Color(0x2EFFFFFF), Color(0x1AFFFFFF), Color(0xFFF4F8FF), Color(0x55FFFFFF)),
            arcStops = listOf(Color(0xFF7DD3FC), Color(0xFF38BDF8), Color(0xFFF59E0B)),
        )
    }

    val glassLight: HeaterTokens by lazy {
        val base = Color(0xFFD6E9FC)
        val peaks = glassLightGlows.map { it.peak.over(base) }
        HeaterTokens(
            bg = base, surface = Color(0xB8FFFFFF), line = Color(0x380F294A), text = Color(0xFF0F294A),
            muted = Color(0xFF3E5673), accent = Color(0xFF38BDF8), accent2 = Color(0xFFD97706),
            cold = Color(0xFF0284C7), ok = Color(0xFF047857),
            danger = Red, neonGlow = NeonPreset.Synthwave.glow, neonAccent = NeonPreset.Synthwave.accent,
            isNeon = false, isColourful = false, isGlass = true, fonts = HeaterTypefaces.standard,
            isDark = false, backdrops = listOf(base) + peaks,
            accentText = Color(0xFF075985), dangerText = Color(0xFFA6141F),
            dangerFill = Red, onDanger = Color.White, onAccent = Color(0xFF082038),
            main = ButtonLook(Color(0xFF0369A1), Color(0xFF1D4ED8), Color.White, Color(0x60FFFFFF)),
            turbo = ButtonLook(Color(0xCCFFFFFF), Color(0x99FFFFFF), Color(0xFF0F294A), Color(0x450F294A)),
            burn = ButtonLook(Color(0xCCFFFFFF), Color(0x99FFFFFF), Color(0xFF0F294A), Color(0x450F294A)),
            arcStops = listOf(Color(0xFF0284C7), Color(0xFF2563EB), Color(0xFFD97706)),
        )
    }

    /** `.ph.neon` with `--n1` = [glow], `--n2` = [accent] (any pair: text colours are lifted until legible). */
    fun neon(glow: Color, accent: Color): HeaterTokens {
        val bg = Color(0xFF05020C)
        val sur = Color(0xB80A0418)                       // rgba(10,4,24,.72)
        val surOpaque = sur.over(bg)
        val bgs = listOf(bg, surOpaque)
        val text = Color(0xFFF4F0FF)
        // --mu: color-mix(in srgb, var(--n2) 70%, #fff)
        val muted = liftToLegible(lerp(Color.White, accent, 0.7f), bgs)
        val accentText = liftToLegible(accent, bgs)
        val red = Color(0xFFFF3355)
        val dangerFill = Color(0xFF1F050D)
        val yellow = Color(0xFFFFD23F)
        val outline = { c: Color -> ButtonLook(Color.Transparent, Color.Transparent, c, c) }
        return HeaterTokens(
            bg = bg, surface = sur, line = accent.copy(alpha = 0.35f), text = text, muted = muted,
            accent = glow, accent2 = glow, cold = Color(0xFF6FA8D8), ok = accentText,
            danger = red, neonGlow = glow, neonAccent = accent,
            isNeon = true, isColourful = false, fonts = HeaterTypefaces.neon,
            isDark = true, backdrops = listOf(bg),
            accentText = accentText, dangerText = red, dangerFill = dangerFill, onDanger = red,
            onAccent = inkOn(glow),
            main = ButtonLook(glow, glow, inkOn(glow), Color.Transparent),
            turbo = outline(accentText), burn = outline(yellow),
            arcStops = listOf(glow, glow, glow),
        )
    }

    /** Light variant of `.ph.neon` with `--n1` = [glow], `--n2` = [accent]; text colours lifted towards `#0F0921` on `#EAF0FF` / `#FFFFFF`. */
    fun neonLight(glow: Color, accent: Color): HeaterTokens {
        val bg = Color(0xFFEAF0FF)
        val sur = Color(0xCCFFFFFF)
        val surOpaque = sur.over(bg)
        val bgs = listOf(bg, surOpaque, Color.White)
        val ink = Color(0xFF0F0921)
        val muted = liftToLegible(lerp(ink, accent, 0.5f), bgs, target = ink)
        val accentText = liftToLegible(accent, bgs, target = ink)
        val red = Color(0xFFC41030)
        val dangerFill = Color(0xFFFFEAEF)
        val burnInk = Color(0xFF9A4000)
        val outline = { c: Color -> ButtonLook(Color.Transparent, Color.Transparent, c, c) }
        return HeaterTokens(
            bg = bg, surface = sur, line = accentText.copy(alpha = 0.35f), text = ink, muted = muted,
            accent = glow, accent2 = glow, cold = Color(0xFF0284C7), ok = accentText,
            danger = red, neonGlow = glow, neonAccent = accent,
            isNeon = true, isColourful = false, fonts = HeaterTypefaces.neon,
            isDark = false, backdrops = listOf(bg),
            accentText = accentText, dangerText = red, dangerFill = dangerFill, onDanger = red,
            onAccent = inkOn(glow),
            main = ButtonLook(glow, glow, inkOn(glow), Color.Transparent),
            turbo = outline(accentText), burn = outline(burnInk),
            arcStops = listOf(glow, glow, glow),
        )
    }

    fun forChoice(choice: ThemeChoice, systemDark: Boolean, neonGlow: Color, neonAccent: Color): HeaterTokens =
        when (choice) {
            ThemeChoice.LIGHT -> light
            ThemeChoice.DARK -> dark
            ThemeChoice.SYSTEM -> if (systemDark) dark else light
            ThemeChoice.COLOURFUL -> colourful
            ThemeChoice.COLOURFUL_LIGHT -> colourfulLight
            ThemeChoice.NEON -> neon(neonGlow, neonAccent)
            ThemeChoice.NEON_LIGHT -> neonLight(neonGlow, neonAccent)
            ThemeChoice.GLASS -> glass
            ThemeChoice.GLASS_LIGHT -> glassLight
        }
}

/** The colourful backdrop's three radial glows (mockup: violet top-left, teal right, orange bottom). */
data class BackdropGlow(val colour: Color, val strength: Float) {
    val peak: Color get() = colour.copy(alpha = strength)
}

val colourfulGlows = listOf(
    BackdropGlow(Color(0xFF7B3CFF), 0.50f),
    BackdropGlow(Color(0xFF00C2C7), 0.30f),
    BackdropGlow(Color(0xFFFF6A3D), 0.35f),
)

val colourfulLightGlows = listOf(
    BackdropGlow(Color(0xFF9333EA), 0.32f),
    BackdropGlow(Color(0xFF06B6D4), 0.28f),
    BackdropGlow(Color(0xFFF97316), 0.28f),
)

val glassGlows = listOf(
    BackdropGlow(Color(0xFF38BDF8), 0.26f),
    BackdropGlow(Color(0xFF6366F1), 0.28f),
    BackdropGlow(Color(0xFFEC4899), 0.16f),
)

val glassLightGlows = listOf(
    BackdropGlow(Color(0xFF0EA5E9), 0.28f),
    BackdropGlow(Color(0xFF6366F1), 0.24f),
    BackdropGlow(Color(0xFFF43F5E), 0.16f),
)

/** `#rrggbb` (config neon_glow / neon_accent) -> Color, or [fallback] when malformed. */
fun parseHexColor(s: String?, fallback: Color): Color {
    val t = s?.trim()?.removePrefix("#") ?: return fallback
    if (t.length != 6) return fallback
    val v = t.toLongOrNull(16) ?: return fallback
    return Color(0xFF000000 or v)
}

val LocalHeaterTokens = compositionLocalOf { HeaterPalettes.dark }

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
fun HeaterTheme(
    choice: ThemeChoice,
    neonGlow: Color,
    neonAccent: Color,
    calm: Boolean,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val tokens = remember(choice, systemDark, neonGlow, neonAccent) {
        HeaterPalettes.forChoice(choice, systemDark, neonGlow, neonAccent)
    }
    val effectiveCalm = calm || animatorScaleIsZero()
    val scheme = remember(tokens) {
        val onSurface = tokens.text.over(tokens.bg)
        if (tokens.isDark) darkColorScheme(
            primary = tokens.accent, onPrimary = tokens.onAccent, secondary = tokens.accent2,
            background = tokens.bg, onBackground = onSurface, surface = tokens.surface.over(tokens.bg),
            onSurface = onSurface, error = tokens.danger, onError = tokens.onDanger,
            outline = tokens.line.over(tokens.bg), onSurfaceVariant = tokens.muted.over(tokens.bg),
        ) else lightColorScheme(
            primary = tokens.accent, onPrimary = tokens.onAccent, secondary = tokens.accent2,
            background = tokens.bg, onBackground = onSurface, surface = tokens.surface,
            onSurface = onSurface, error = tokens.danger, onError = tokens.onDanger,
            outline = tokens.line, onSurfaceVariant = tokens.muted,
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
