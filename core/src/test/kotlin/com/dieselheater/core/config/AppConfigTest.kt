package com.dieselheater.core.config

import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

private fun s(v: String) = JsonPrimitive(v)
private fun n(v: Number) = JsonPrimitive(v)
private fun b(v: Boolean) = JsonPrimitive(v)

class AppConfigTest {
    @Test
    fun `test_config_roundtrip`() {
        val cfg = AppConfig.load(null)
        assertTrue(cfg.pin == 1234 && cfg.theme == "glass")
        cfg.set("pin", n(4321))
        assertEquals(4321, AppConfig.load(cfg.toJson()).pin)
    }

    @Test
    fun `test_corrupt_config_falls_back_to_defaults`() {
        assertEquals(AppConfig.DEFAULTS, AppConfig.load("{not json").toMap())
        assertEquals(AppConfig.DEFAULTS, AppConfig.load(null).toMap())
    }

    @Test
    fun `test_load_coerces_hand_edited_values`() {
        var cfg = AppConfig.load("""{"poll_interval_s": "abc", "pin": "12x", "theme": 5, "auto_connect": "yes"}""")
        assertTrue(cfg.pollIntervalS == 1.0 && cfg.pin == 1234 && cfg.theme == "glass")
        assertTrue(cfg.autoConnect)
        cfg = AppConfig.load("""{"poll_interval_s": "2", "pin": "0042"}""")
        assertTrue(cfg.pollIntervalS == 2.0 && cfg.pin == 42)
    }

    @Test
    fun `test_programme_and_style_settings_are_validated`() {
        val cfg = AppConfig.load(null)
        cfg.setConfig(mapOf(
            "style" to s("colourful"), "burn_off_minutes" to s("45"), "turbo_minutes" to s("0"),
            "burn_off_on_stop" to b(true), "low_fuel_pct" to n(2), "fan_only_opt_in" to s("yes"),
        ))
        assertFalse("style" in cfg.toMap())                // the style setting is gone on Android
        assertEquals(45, cfg.burnOffMinutes)               // 1-60 allowed
        cfg.setConfig(mapOf("burn_off_minutes" to s("90")))
        assertEquals(60, cfg.burnOffMinutes)               // clamped to 1-60
        assertEquals(0, cfg.turboMinutes)                  // 0 = until changed
        assertTrue(cfg.burnOffOnStop)
        assertEquals(5, cfg.lowFuelPct)                    // clamped to 5-50
        assertFalse(cfg.fanOnlyOptIn)                      // only real booleans
    }

    @Test
    fun `legacy experimental opt-in keys load cleanly and are dropped`() {
        val cfg = AppConfig.load("""{"hcalory_controls_opt_in": false, "heatgenie_controls_opt_in": true, "pin": 4321}""")
        assertEquals(4321, cfg.pin)
        assertFalse("hcalory_controls_opt_in" in cfg.toMap())
        assertFalse("heatgenie_controls_opt_in" in cfg.toMap())
    }

    @Test
    fun `test_infinity_in_settings_file_does_not_crash`() {
        val cfg = AppConfig.load("""{"poll_interval_s": Infinity, "burn_off_minutes": -Infinity, "low_fuel_pct": NaN}""")
        assertTrue(cfg.pollIntervalS == 1.0 && cfg.burnOffMinutes == 10 && cfg.lowFuelPct == 15)
    }

    @Test
    fun `test_set_config_rejects_bad_values`() {
        val cfg = AppConfig.load(null)
        cfg.setConfig(mapOf("pin" to s("abc"), "theme" to s("purple")))
        assertTrue(cfg.pin == 1234 && cfg.theme == "glass")
    }

    @Test
    fun `test_set_config_clamps_and_ignores_unknown_keys`() {
        val cfg = AppConfig.load(null)
        cfg.setConfig(mapOf("pin" to s("4321"), "theme" to s("dark"), "bogus" to n(1), "poll_interval_s" to s("0.01")))
        assertTrue(cfg.pin == 4321 && cfg.theme == "dark")
        assertFalse("bogus" in cfg.toMap())
        assertEquals(0.25, cfg.pollIntervalS)
    }

    @Test
    fun `theme_accepts_the_nine_themes_only`() {
        for (t in listOf(
            "system", "light", "dark",
            "colourful", "colourful_light",
            "neon", "neon_light",
            "glass", "glass_light",
        )) {
            val cfg = AppConfig.load(null)
            cfg.set("theme", s(t))
            assertEquals(t, cfg.theme)
        }
        val cfg = AppConfig.load(null)
        cfg.set("theme", s("neon"))
        for (bad in listOf(s("purple"), s("Neon"), s("Colourful_Light"), s(""), n(5), b(true), JsonNull)) {
            cfg.set("theme", bad)
            assertEquals("neon", cfg.theme)
        }
    }

    @Test
    fun `neon_colours_must_be_hex`() {
        val cfg = AppConfig.load(null)
        assertEquals("#ff2bd6", cfg.neonGlow)
        assertEquals("#00f0ff", cfg.neonAccent)
        cfg.set("neon_glow", s("#123abc"))
        cfg.set("neon_accent", s("#FFAA00"))
        assertEquals("#123abc", cfg.neonGlow)
        assertEquals("#FFAA00", cfg.neonAccent)
        for (bad in listOf("red", "#fff", "123abc", "#12345g", "#1234567", "", "#12 456")) {
            cfg.set("neon_glow", s(bad))
            cfg.set("neon_accent", s(bad))
            assertEquals("#123abc", cfg.neonGlow, bad)
            assertEquals("#FFAA00", cfg.neonAccent, bad)
        }
        cfg.set("neon_glow", n(5))
        assertEquals("#123abc", cfg.neonGlow)
    }

    @Test
    fun `new_android_keys_have_defaults_and_validate_as_booleans`() {
        val cfg = AppConfig.load(null)
        assertEquals("system", cfg.lookMode)
        assertEquals("slate", cfg.lookColour)
        assertEquals("glass", cfg.lookSurface)
        assertTrue(cfg.calmVisuals)
        assertFalse(cfg.batteryPromptShown)
        cfg.set("calm_visuals", b(false))
        cfg.set("battery_prompt_shown", s("yes"))
        assertFalse(cfg.calmVisuals)
        assertFalse(cfg.batteryPromptShown)

        val existing = AppConfig.load("""{"look_mode":"dark","look_colour":"ember","look_surface":"glass","calm_visuals":false}""")
        assertEquals("dark", existing.lookMode)
        assertEquals("ember", existing.lookColour)
        assertEquals("glass", existing.lookSurface)
        assertFalse(existing.calmVisuals)
    }

    @Test
    fun `config_view_returns_coerced_values`() {
        val cfg = AppConfig(mutableMapOf(
            "burn_off_minutes" to s("12"), "turbo_minutes" to n(45.0),
            "burn_off_on_start" to b(true), "burn_off_on_stop" to b(false),
        ))
        val v: AppConfigView = cfg
        assertEquals(12, v.int("burn_off_minutes"))
        assertEquals(12.0, v.double("burn_off_minutes"))
        assertEquals(45, v.int("turbo_minutes"))
        assertEquals(45.0, v.double("turbo_minutes"))
        assertTrue(v.bool("burn_off_on_start"))
        assertFalse(v.bool("burn_off_on_stop"))
        assertEquals(1.0, v.double("poll_interval_s"))
        assertNull(v.int("no_such_key"))
        assertFalse(v.bool("no_such_key"))
    }

    @Test
    fun `to_json_keeps_python_key_order_and_loads_back`() {
        val cfg = AppConfig.load(null)
        val keys = Json.parseToJsonElement(cfg.toJson()).jsonObject.keys.toList()
        assertEquals(AppConfig.DEFAULTS.keys.toList(), keys)
        assertEquals(cfg.toMap(), AppConfig.load(cfg.toJson()).toMap())
    }

    @Test
    fun `nan_coerce_behaves_like_python`() {
        // Python's _finite() rejects NaN/Infinity before any min/max, so every key keeps its current value.
        val nan = JsonUnquotedLiteral("NaN")
        val inf = JsonUnquotedLiteral("Infinity")
        for (key in listOf("poll_interval_s", "burn_off_minutes", "turbo_minutes", "low_fuel_pct", "pin", "neo_password")) {
            for (bad in listOf(nan, inf, s("nan"), s("inf"))) {
                assertEquals(n(7), AppConfig.coerce(key, bad, n(7)), "$key $bad")
            }
        }
    }

    @Test
    fun `background_connection_defaults_on_and_only_takes_booleans`() {
        val cfg = AppConfig.load(null)
        assertTrue(cfg.backgroundConnection)
        cfg.set("background_connection", b(false))
        assertFalse(cfg.backgroundConnection)
        cfg.set("background_connection", s("true"))   // not a boolean: keeps the current value
        cfg.set("background_connection", n(1))
        assertFalse(cfg.backgroundConnection)
        cfg.set("background_connection", b(true))
        assertTrue(cfg.backgroundConnection)
        assertFalse(AppConfig.load("""{"background_connection": false}""").backgroundConnection)
        assertTrue(AppConfig.load("""{"background_connection": "no"}""").backgroundConnection)
    }

    @Test
    fun `background_leave_mode_is_finish_or_disconnect`() {
        val cfg = AppConfig.load(null)
        assertEquals("finish", cfg.backgroundLeaveMode)
        cfg.set("background_leave_mode", s("disconnect"))
        assertEquals("disconnect", cfg.backgroundLeaveMode)
        for (bad in listOf(s("Disconnect"), s("stop"), s(""), n(1), b(true), JsonNull)) {
            cfg.set("background_leave_mode", bad)         // unknown values keep the current one
            assertEquals("disconnect", cfg.backgroundLeaveMode, "$bad")
        }
        cfg.set("background_leave_mode", s("finish"))
        assertEquals("finish", cfg.backgroundLeaveMode)
        assertEquals("disconnect", AppConfig.load("""{"background_leave_mode": "disconnect"}""").backgroundLeaveMode)
        assertEquals("finish", AppConfig.load("""{"background_leave_mode": "later"}""").backgroundLeaveMode)
        assertEquals(s("finish"), AppConfig.DEFAULTS["background_leave_mode"])
        assertEquals(b(true), AppConfig.DEFAULTS["background_connection"])
    }

    @Test
    fun `diagnostics_log_defaults_on_and_only_takes_booleans`() {
        val cfg = AppConfig()
        assertTrue(cfg.diagnosticsLog)
        cfg.set("diagnostics_log", b(false))
        assertFalse(cfg.diagnosticsLog)
        cfg.set("diagnostics_log", s("true"))
        cfg.set("diagnostics_log", n(1))
        assertFalse(cfg.diagnosticsLog)
        assertFalse(AppConfig.load("""{"diagnostics_log": false}""").diagnosticsLog)
        assertTrue(AppConfig.load("""{"diagnostics_log": "no"}""").diagnosticsLog)
        assertEquals(b(true), AppConfig.DEFAULTS["diagnostics_log"])
    }

    @Test
    fun `update_check_defaults_off_and_only_takes_booleans`() {
        val cfg = AppConfig.load(null)
        assertFalse(cfg.updateCheck)
        cfg.set("update_check", b(true))
        assertTrue(cfg.updateCheck)
        cfg.set("update_check", s("false"))
        assertTrue(cfg.updateCheck)
    }
}
