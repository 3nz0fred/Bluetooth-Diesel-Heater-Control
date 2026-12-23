package com.dieselheater.app.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

/**
 * Debug builds only. Open with
 *   adb shell am start -n com.dieselheater.app/.debug.ThemeGalleryActivity --es mode light --es colour ocean [--ez calm true] [--ez switcher false]
 * `mode` = dark | light | black; `colour` is a colour theme of the settings (see Looks.THEMES).
 */
class ThemeGalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = intent.getStringExtra("mode") ?: "dark"
        if (mode == "light") enableEdgeToEdge()
        else enableEdgeToEdge(statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val start = GalleryThemes.firstOrNull { it.look.mode == mode && it.look.colour == (intent.getStringExtra("colour") ?: "ember") } ?: GalleryThemes[0]
        val calm = intent.getBooleanExtra("calm", false)
        val switcher = intent.getBooleanExtra("switcher", true)
        setContent { ThemeGalleryScreen(start, calm, switcher) }
    }
}
