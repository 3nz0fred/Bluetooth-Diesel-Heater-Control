package com.dieselheater.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.dieselheater.app.ui.components.DISABLED_ALPHA
import com.dieselheater.app.ui.theme.HeaterPalettes
import com.dieselheater.app.ui.theme.HeaterTokens
import com.dieselheater.app.ui.theme.NeonPreset
import com.dieselheater.app.ui.theme.ThemeChoice
import com.dieselheater.app.ui.theme.contrast
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ContrastTest {
    private fun allThemes(): Map<String, HeaterTokens> = buildMap {
        put("Light", HeaterPalettes.light)
        put("Dark", HeaterPalettes.dark)
        put("Colourful", HeaterPalettes.colourful)
        put("Colourful Light", HeaterPalettes.colourfulLight)
        put("Glass", HeaterPalettes.glass)
        put("Glass Light", HeaterPalettes.glassLight)
        NeonPreset.entries.forEach { put("Neon-${it.name}", HeaterPalettes.neon(it.glow, it.accent)) }
        NeonPreset.entries.forEach { put("NeonLight-${it.name}", HeaterPalettes.neonLight(it.glow, it.accent)) }
    }

    private fun check(failures: MutableList<String>, theme: String, what: String, fg: Color, bg: Color, min: Double = 4.5) {
        val c = contrast(fg, bg)
        if (c < min) failures += "$theme: $what = ${"%.2f".format(c)} (< $min)"
    }

    @Test
    fun every_theme_text_pairs_meet_4_5() {
        val failures = mutableListOf<String>()
        for ((name, t) in allThemes()) {
            // Every place the backdrop can be (the Colourful gradient has three peaks).
            for ((i, back) in t.backdrops.withIndex()) {
                val surface = t.surface.compositeOver(back)
                val tag = "backdrop#$i"
                check(failures, name, "text/bg $tag", t.text.compositeOver(back), back)
                check(failures, name, "text/surface $tag", t.text.compositeOver(surface), surface)
                check(failures, name, "muted/bg $tag", t.muted.compositeOver(back), back)
                check(failures, name, "muted/surface $tag", t.muted.compositeOver(surface), surface)
                check(failures, name, "accentText/bg $tag", t.accentText.compositeOver(back), back)
                check(failures, name, "accentText/surface $tag", t.accentText.compositeOver(surface), surface)
                check(failures, name, "dangerText/bg $tag", t.dangerText.compositeOver(back), back)
                check(failures, name, "dangerText/surface $tag", t.dangerText.compositeOver(surface), surface)
            }
            // E-stop / fault banner label on its own fill, and the main button label on its fill.
            check(failures, name, "onDanger/dangerFill", t.onDanger, t.dangerFill)
            check(failures, name, "onAccent/accent", t.onAccent, t.accent)
            // Button labels on both ends of their fill (translucent / transparent fills sit on a backdrop).
            for ((bn, b) in listOf("main" to t.main, "turbo" to t.turbo, "burn" to t.burn)) {
                for (back in t.backdrops) {
                    check(failures, name, "$bn label/fillA", b.label, b.fillA.compositeOver(back))
                    check(failures, name, "$bn label/fillB", b.label, b.fillB.compositeOver(back))
                }
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun disabled_buttons_are_visibly_dimmer_but_their_labels_stay_readable() {
        // I3: a disabled button is drawn at DISABLED_ALPHA over the backdrop. WCAG exempts inactive controls, but the
        // label must still be legible (>= 1.5:1 against its own fill; the dimmest
        // today is about 1.8:1). That it looks different from a live one is
        // HoldButtonTest's pixel check.
        val failures = mutableListOf<String>()
        val a = DISABLED_ALPHA
        for ((name, t) in allThemes()) {
            for (back in t.backdrops) {
                for ((bn, b) in listOf("main" to t.main, "turbo" to t.turbo, "burn" to t.burn)) {
                    val fill = b.fillA.compositeOver(back)
                    val liveLabel = b.label.compositeOver(fill)
                    val dimFill = fill.copy(alpha = a).compositeOver(back)
                    val dimLabel = liveLabel.copy(alpha = a).compositeOver(back)
                    val legible = contrast(dimLabel, dimFill)
                    if (legible < 1.5) failures += "$name $bn: dimmed label/fill = ${"%.2f".format(legible)} (< 1.5)"
                }
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun contrast_matches_wcag_reference_values() {
        assertEquals(21.0, contrast(Color.Black, Color.White), 1e-9)
        assertEquals(1.0, contrast(Color.White, Color.White), 1e-9)
        // #767676 on white is the classic 4.54:1 boundary.
        assertEquals(4.54, contrast(Color(0xFF767676), Color.White), 0.01)
    }

    @Test
    fun custom_neon_colours_are_lifted_to_stay_legible() {
        val failures = mutableListOf<String>()
        // Very dark picks, which the colour picker allows.
        for ((g, a) in listOf(Color(0xFF000080) to Color(0xFF000040), Color.Black to Color.Black, Color(0xFF200010) to Color(0xFF101010))) {
            val t = HeaterPalettes.neon(g, a)
            val name = "custom"
            for (back in t.backdrops) {
                val surface = t.surface.compositeOver(back)
                check(failures, name, "muted/bg", t.muted.compositeOver(back), back)
                check(failures, name, "accentText/surface", t.accentText.compositeOver(surface), surface)
            }
            check(failures, name, "onAccent/accent", t.onAccent, t.accent)
            check(failures, name, "onDanger/dangerFill", t.onDanger, t.dangerFill)
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun custom_neon_light_colours_are_lifted_to_stay_legible() {
        val failures = mutableListOf<String>()
        // Very bright/light and mid-tone picks, which the colour picker allows.
        val picks = listOf(
            Color(0xFFFFFF80) to Color(0xFFE0FFFF),
            Color.White to Color.White,
            Color(0xFFFFD0E0) to Color(0xFFD0FFE0),
            Color(0xFF998888) to Color(0xFF88AAFF),
        )
        for ((g, a) in picks) {
            val t = HeaterPalettes.neonLight(g, a)
            val name = "custom-light"
            for (back in t.backdrops) {
                val surface = t.surface.compositeOver(back)
                check(failures, name, "muted/bg", t.muted.compositeOver(back), back)
                check(failures, name, "muted/surface", t.muted.compositeOver(surface), surface)
                check(failures, name, "accentText/bg", t.accentText.compositeOver(back), back)
                check(failures, name, "accentText/surface", t.accentText.compositeOver(surface), surface)
                for ((bn, b) in listOf("main" to t.main, "turbo" to t.turbo, "burn" to t.burn)) {
                    check(failures, name, "$bn label/fillA", b.label, b.fillA.compositeOver(back))
                    check(failures, name, "$bn label/fillB", b.label, b.fillB.compositeOver(back))
                }
            }
            check(failures, name, "onAccent/accent", t.onAccent, t.accent)
            check(failures, name, "onDanger/dangerFill", t.onDanger, t.dangerFill)
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun all_nine_themes_resolve_from_config() {
        val expectedLight = setOf(
            ThemeChoice.LIGHT, ThemeChoice.COLOURFUL_LIGHT, ThemeChoice.NEON_LIGHT, ThemeChoice.GLASS_LIGHT,
        )
        for (choice in ThemeChoice.entries) {
            assertEquals(choice, ThemeChoice.fromConfig(choice.configKey))
            if (choice != ThemeChoice.SYSTEM) {
                val darkSys = HeaterPalettes.forChoice(choice, systemDark = true, NeonPreset.Synthwave.glow, NeonPreset.Synthwave.accent)
                val lightSys = HeaterPalettes.forChoice(choice, systemDark = false, NeonPreset.Synthwave.glow, NeonPreset.Synthwave.accent)
                assertEquals(choice !in expectedLight, darkSys.isDark, choice.configKey)
                assertEquals(choice !in expectedLight, lightSys.isDark, choice.configKey)
            }
        }
        assertEquals(ThemeChoice.SYSTEM, ThemeChoice.fromConfig("unknown"))
        assertEquals(false, HeaterPalettes.forChoice(ThemeChoice.SYSTEM, systemDark = false, NeonPreset.Synthwave.glow, NeonPreset.Synthwave.accent).isDark)
        assertEquals(true, HeaterPalettes.forChoice(ThemeChoice.SYSTEM, systemDark = true, NeonPreset.Synthwave.glow, NeonPreset.Synthwave.accent).isDark)
    }
}
