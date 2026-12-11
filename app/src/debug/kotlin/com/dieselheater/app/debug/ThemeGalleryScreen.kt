package com.dieselheater.app.debug

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.components.ActionKind
import com.dieselheater.app.ui.components.Dial
import com.dieselheater.app.ui.components.FaultBanner
import com.dieselheater.app.ui.components.HeaterBackdrop
import com.dieselheater.app.ui.components.HeaterNavBar
import com.dieselheater.app.ui.components.HoldButton
import com.dieselheater.app.ui.components.NavIcon
import com.dieselheater.app.ui.components.PhaseTracker
import com.dieselheater.app.ui.components.ProgramCard
import com.dieselheater.app.ui.components.ReadingTile
import com.dieselheater.app.ui.components.StatusHeader
import com.dieselheater.app.ui.theme.HeaterTheme
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import com.dieselheater.app.ui.theme.NeonPreset
import com.dieselheater.app.ui.theme.ThemeChoice
import com.dieselheater.core.programs.ProgramStatus

/** One entry of the gallery's theme strip. */
data class GalleryTheme(val label: String, val choice: ThemeChoice, val preset: NeonPreset? = null)

val GalleryThemes: List<GalleryTheme> = listOf(
    GalleryTheme("Light", ThemeChoice.LIGHT),
    GalleryTheme("Dark", ThemeChoice.DARK),
    GalleryTheme("Colourful", ThemeChoice.COLOURFUL),
    GalleryTheme("Colourful Light", ThemeChoice.COLOURFUL_LIGHT),
    GalleryTheme("Glass", ThemeChoice.GLASS),
    GalleryTheme("Glass Light", ThemeChoice.GLASS_LIGHT),
) + NeonPreset.entries.map { GalleryTheme("Neon ${it.name}", ThemeChoice.NEON, it) } +
    NeonPreset.entries.map { GalleryTheme("Neon Light ${it.name}", ThemeChoice.NEON_LIGHT, it) }

/**
 * Debug-only: the dashboard parts (header + E-STOP, dial, phase tracker, reading tiles incl. a stale one,
 * action buttons, a programme card, a fault banner, nav bar) in any theme, switchable in place. Lives in
 * the debug source set, so it never ships in release builds.
 */
@Composable
fun ThemeGalleryScreen(initial: GalleryTheme = GalleryThemes[1], calm: Boolean = false, showSwitcher: Boolean = true) {
    var current by remember { mutableStateOf(initial) }
    val preset = current.preset ?: NeonPreset.Synthwave
    HeaterTheme(choice = current.choice, neonGlow = preset.glow, neonAccent = preset.accent, calm = calm) {
        HeaterBackdrop {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                if (showSwitcher) Switcher(current) { current = it }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    DashboardParts()
                }
                var tab by remember { mutableStateOf(0) }
                HeaterNavBar(
                    listOf(
                        NavIcon.Heater to "Heater",
                        NavIcon.History to "History",
                        NavIcon.Settings to "Settings",
                        NavIcon.Log to "Log",
                        NavIcon.Info to "Info",
                    ),
                    selected = tab, onSelect = { tab = it },
                )
            }
        }
    }
}

@Composable
private fun Switcher(current: GalleryTheme, onPick: (GalleryTheme) -> Unit) {
    val t = LocalHeaterTokens.current
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        GalleryThemes.forEach { g ->
            val on = g == current
            Text(
                g.label,
                Modifier.clickable { onPick(g) }.padding(horizontal = 8.dp, vertical = 6.dp),
                style = TextStyle(color = if (on) t.text else t.muted, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, fontSize = 11.sp),
            )
        }
    }
}

@Composable
private fun DashboardParts() {
    val t = LocalHeaterTokens.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        StatusHeader("BYD-E04E7A", "Connected · AA66", onEStop = {})
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Dial(
                room = 21.4, target = 22.0, range = 8..36, mode = "temperature",
                levelRange = 1..10, level = 7, phase = "running",
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }
        Text(
            "Heating to 22°",
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 13.sp, textAlign = TextAlign.Center),
        )
        PhaseTracker("running")
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReadingTile("Exchanger", "216°", modifier = Modifier.weight(1f))
            ReadingTile("Supply", "13.0 V", modifier = Modifier.weight(1f))
            ReadingTile("Fuel est.", "3.1 L", stale = true, modifier = Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HoldButton("■  Stop", Modifier.weight(1.4f), kind = ActionKind.Main) {}
            HoldButton("⚡ Turbo", Modifier.weight(1f), kind = ActionKind.Turbo) {}
            HoldButton("Burn off", Modifier.weight(1f), kind = ActionKind.Burn) {}
        }
        Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ProgramCard(
                ProgramStatus(program = "turbo", reason = "manual", then = "restore", remainingS = 312.0, totalS = 600.0,
                    emergency = null, finishing = null, cooldown = null),
            )
            FaultBanner(code = 5, text = "Fan speed too low. Check the fan and intake.")
        }
        Box(Modifier.padding(bottom = 8.dp))
    }
}
