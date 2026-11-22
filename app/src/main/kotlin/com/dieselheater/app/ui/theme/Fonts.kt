package com.dieselheater.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.dieselheater.app.R

/**
 * Typefaces (all SIL OFL, licences in assets/licenses/): Inter for Light/Dark/Colourful, and for Neon
 * Rajdhani (body) with Orbitron (numbers, labels, buttons) as in the approved mockup.
 *
 * Inter and Orbitron ship as a single variable font each (the google/fonts repository has no static
 * files for them); the weights used are pinned with variation settings.
 */
@Immutable
class HeaterFonts(
    /** Body copy. */
    val body: FontFamily,
    /** Big numbers, labels and buttons: same as [body] outside Neon. */
    val display: FontFamily,
)

object HeaterTypefaces {
    private fun variable(res: Int, w: Int) =
        Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

    val inter: FontFamily by lazy {
        FontFamily(
            variable(R.font.inter_var, 400),
            variable(R.font.inter_var, 600),
            variable(R.font.inter_var, 700),
        )
    }
    val rajdhani: FontFamily by lazy {
        FontFamily(
            Font(R.font.rajdhani_medium, FontWeight.Medium),
            Font(R.font.rajdhani_semibold, FontWeight.SemiBold),
            Font(R.font.rajdhani_bold, FontWeight.Bold),
        )
    }
    val orbitron: FontFamily by lazy {
        FontFamily(
            variable(R.font.orbitron_var, 500),
            variable(R.font.orbitron_var, 700),
            variable(R.font.orbitron_var, 900),
        )
    }

    val standard: HeaterFonts by lazy { HeaterFonts(body = inter, display = inter) }
    val neon: HeaterFonts by lazy { HeaterFonts(body = rajdhani, display = orbitron) }
}
