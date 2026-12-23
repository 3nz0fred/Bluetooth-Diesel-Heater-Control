package com.dieselheater.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.dieselheater.app.R

/** The app's typeface: Inter (SIL OFL, licence in assets/licenses/), one variable font with its weights pinned. */
@Immutable
class HeaterFonts(
    /** Body copy. */
    val body: FontFamily,
    /** Big numbers, titles and buttons. */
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
    val standard: HeaterFonts by lazy { HeaterFonts(body = inter, display = inter) }
}
