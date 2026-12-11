package com.dieselheater.app.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

/**
 * Debug builds only. Open with
 *   adb shell am start -n com.dieselheater.app/.debug.ThemeGalleryActivity --es theme neon --es preset Acid [--ez calm true] [--ez switcher false]
 * `theme` = light | dark | colourful | colourful_light | neon | neon_light | glass | glass_light.
 */
class ThemeGalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val theme = intent.getStringExtra("theme")
        if (theme in setOf("light", "colourful_light", "neon_light", "glass_light")) enableEdgeToEdge()
        else enableEdgeToEdge(statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val preset = intent.getStringExtra("preset")
        val start = GalleryThemes.firstOrNull { g ->
            when (theme) {
                "light" -> g.label == "Light"
                "colourful" -> g.label == "Colourful"
                "colourful_light" -> g.label == "Colourful Light"
                "glass" -> g.label == "Glass"
                "glass_light" -> g.label == "Glass Light"
                "neon" -> g.label == "Neon ${preset ?: "Synthwave"}"
                "neon_light" -> g.label == "Neon Light ${preset ?: "Synthwave"}"
                else -> g.label == "Dark"
            }
        } ?: GalleryThemes[1]
        val calm = intent.getBooleanExtra("calm", false)
        val switcher = intent.getBooleanExtra("switcher", true)
        setContent { ThemeGalleryScreen(start, calm, switcher) }
    }
}
