package com.dieselheater.core.config

import kotlinx.serialization.json.*
import kotlin.math.round

private val INT_RE = Regex("^[+-]?[0-9]+$")
private val FLOAT_RE = Regex("^[+-]?([0-9]+\\.?[0-9]*|\\.[0-9]+)([eE][+-]?[0-9]+)?$")
private val HEX_RE = Regex("^#[0-9a-fA-F]{6}$")

private val THEMES = setOf(
    "system", "light", "dark",
    "colourful", "colourful_light",
    "neon", "neon_light",
    "glass", "glass_light",
)
private val LOOK = mapOf(
    "look_mode" to setOf("system", "light", "dark", "black"),
    "look_colour" to setOf("ember", "amber", "sunset", "forest", "ocean", "colourful", "slate", "mono", "high-contrast", "custom"),
    "look_surface" to setOf("glass", "flat"),
)
/** What each theme of version 2.6 and earlier becomes: mode, colour, surface. */
private val OLD_THEMES = mapOf(
    "system" to listOf("system", "slate", "flat"), "light" to listOf("light", "slate", "flat"),
    "dark" to listOf("dark", "slate", "flat"), "colourful" to listOf("dark", "colourful", "flat"),
    "colourful_light" to listOf("light", "colourful", "flat"), "neon" to listOf("black", "custom", "glass"),
    "neon_light" to listOf("light", "custom", "glass"), "glass" to listOf("dark", "ember", "glass"),
    "glass_light" to listOf("light", "ember", "glass"),
)
private val BOOLS = setOf(
    "track_fuel_soot", "label_fuel", "label_soot", "clock_12h",
    "auto_connect", "auto_sync_clock", "fan_only_opt_in",
    "burn_off_on_start", "burn_off_on_stop",
    "calm_visuals", "battery_prompt_shown", "background_connection", "diagnostics_log", "update_check",
    "notify_alerts", "notify_status", "notify_link", "notify_faults", "notify_fuel", "notify_programme",
)
private val UNITS = setOf("", "metric", "imperial", "us")
private val LEAVE_MODES = setOf("finish", "disconnect")
private val FUEL_TYPES = setOf("diesel", "red_diesel", "winter_diesel", "kerosene", "hvo")
private val INT_RANGES = mapOf(
    "burn_off_minutes" to (1 to 60), "turbo_minutes" to (0 to 240), "low_fuel_pct" to (5 to 50),
)
private val TEXT_KEYS = setOf("mac_override", "last_device", "last_device_name", "last_device_advert", "hints_dismissed")

private const val NAME_LENGTH = 30
private const val NAMES_KEPT = 50

/** The names worth keeping (config.py). Curly quotes go: messages put them round a name, and the log hides what is between them. */
private fun cleanNames(value: JsonObject): JsonObject {
    val out = LinkedHashMap<String, JsonElement>()
    for ((address, v) in value) {
        if (out.size >= NAMES_KEPT || address.isEmpty() || v !is JsonPrimitive || !v.isString) continue
        val name = v.content.filter { it != '“' && it != '”' && it.code >= 32 && it.code != 127 }.pyStrip()
        val cut = if (name.codePointCount(0, name.length) > NAME_LENGTH) name.substring(0, name.offsetByCodePoints(0, NAME_LENGTH)).pyStrip() else name
        if (cut.isNotEmpty()) out[address] = JsonPrimitive(cut)
    }
    return JsonObject(out)
}

private fun String.pyStrip(): String = trim { it.isWhitespace() }

private fun JsonElement.isBool(): Boolean =
    this is JsonPrimitive && this !is JsonNull && !isString && (content == "true" || content == "false")

/** A real, finite number (JSON number or numeric string), or null. Python's `_finite`. */
private fun finite(value: JsonElement): Double? {
    val p = value as? JsonPrimitive ?: return null
    if (p is JsonNull || value.isBool()) return null
    val text = p.content.let { if (p.isString) it.pyStrip() else it }
    val v = if (p.isString) {
        if (!FLOAT_RE.matches(text)) return null
        text.toDoubleOrNull()
    } else text.toDoubleOrNull()
    return v?.takeIf { it.isFinite() }
}

/** `int(str(value).strip())` for non-negative whole-number text fitting in UInt32. */
private fun wholeNumber(value: JsonElement): Long? {
    val p = value as? JsonPrimitive ?: return null
    if (p is JsonNull || value.isBool()) return null
    val text = p.content.pyStrip()
    if (!INT_RE.matches(text)) return null
    val neg = text.startsWith("-")
    val digits = text.removePrefix("-").removePrefix("+").trimStart('0').ifEmpty { "0" }
    if (neg && digits != "0") return null
    if (digits.length > 10) return null
    return digits.toLongOrNull()
}

/**
 * User settings (Python `config.py`), held as JSON values. Implements [AppConfigView] for the
 * programme engine; every read goes through [coerce], so a numeric string behaves as the number.
 */
class AppConfig(private val values: MutableMap<String, JsonElement> = LinkedHashMap()) : AppConfigView {
    companion object {
        /** Defaults in the order they are written to the settings file (Python order, `style` dropped). */
        val DEFAULTS: Map<String, JsonElement> = linkedMapOf(
            "theme" to JsonPrimitive("glass"),       // legacy (2.6 and earlier): see OLD_THEMES
            "look_mode" to JsonPrimitive("system"),   // system | light | dark | black
            "look_colour" to JsonPrimitive("slate"),  // a colour theme, or "custom" for look_custom
            "look_surface" to JsonPrimitive("glass"), // glass | flat
            "look_custom" to JsonPrimitive("#ff8a3d"),
            "track_fuel_soot" to JsonPrimitive(true), // false: the tank shows full and the burner clean, nothing is estimated
            "pin" to JsonPrimitive(1234),
            "neo_password" to JsonPrimitive(100000000),
            "mac_override" to JsonPrimitive(""),
            "units" to JsonPrimitive(""),             // what this app shows; "": temperatures as the heater, fuel in litres
            "clock_12h" to JsonPrimitive(false),      // show times as 1:05 PM; the heater is always sent 24-hour time
            "label_fuel" to JsonPrimitive(true),      // the fuel estimate on the heater picture
            "label_soot" to JsonPrimitive(true),      // the soot estimate on the heater picture
            "auto_connect" to JsonPrimitive(true),
            "auto_sync_clock" to JsonPrimitive(true), // set the heater's clock from this phone on each connection
            "last_device" to JsonPrimitive(""),
            "last_device_name" to JsonPrimitive(""),
            "heater_names" to JsonObject(emptyMap()), // your own names: {Bluetooth address: name}
            "last_device_advert" to JsonPrimitive(""), // its maker data: reconnecting may not see an advertisement
            "poll_interval_s" to JsonPrimitive(1.0),
            "fan_only_opt_in" to JsonPrimitive(false), // experimental fan-only on boards not known to support it
            "burn_off_minutes" to JsonPrimitive(10),
            "burn_off_on_start" to JsonPrimitive(false),
            "burn_off_on_stop" to JsonPrimitive(false),
            "turbo_minutes" to JsonPrimitive(30), // 0 = until changed
            "low_fuel_pct" to JsonPrimitive(15),
            "fuel_type" to JsonPrimitive("diesel"), // diesel | red_diesel | winter_diesel | kerosene | hvo
            "neon_glow" to JsonPrimitive("#ff2bd6"),
            "neon_accent" to JsonPrimitive("#00f0ff"),
            "calm_visuals" to JsonPrimitive(true),
            "battery_prompt_shown" to JsonPrimitive(false),
            "background_connection" to JsonPrimitive(true),   // false: leaving the app ends the Bluetooth connection
            "diagnostics_log" to JsonPrimitive(true),         // false: no frames or notes are recorded or kept
            "background_leave_mode" to JsonPrimitive("finish"), // with it off and a programme running: "finish" | "disconnect"
            "update_check" to JsonPrimitive(false),          // true: look for a newer release at most once a day
            "notify_alerts" to JsonPrimitive(true),          // master switch for the optional alerts (CO and emergency stop are always on)
            "notify_status" to JsonPrimitive(true),          // false: the ongoing notification is minimal and silent
            "notify_link" to JsonPrimitive(true),            // lost link, ending sent after return, resumed after a kill
            "notify_faults" to JsonPrimitive(true),          // heater faults, low voltage
            "notify_fuel" to JsonPrimitive(true),
            "notify_programme" to JsonPrimitive(true),       // programme finished, programme ending failed
            "hints_dismissed" to JsonPrimitive(""),          // comma-separated ids of one-time hints the user dismissed for good
        )

        private val pretty = Json { prettyPrint = true; prettyPrintIndent = "  " }
        private val lenient = Json { isLenient = true } // reads Infinity/NaN like Python's json

        /** Validate one setting; returns [current] when [value] isn't acceptable. */
        fun coerce(key: String, value: JsonElement, current: JsonElement): JsonElement {
            val p = value as? JsonPrimitive
            when {
                key == "theme" ->
                    return if (p != null && p.isString && p.content in THEMES) value else current
                key in LOOK ->
                    return if (p != null && p.isString && p.content in LOOK.getValue(key)) value else current
                key == "units" ->
                    return if (p != null && p.isString && p.content in UNITS) value else current
                key == "fuel_type" ->
                    return if (p != null && p.isString && p.content in FUEL_TYPES) value else current
                key == "background_leave_mode" ->
                    return if (p != null && p.isString && p.content in LEAVE_MODES) value else current
                key == "neon_glow" || key == "neon_accent" || key == "look_custom" ->
                    return if (p != null && p.isString && HEX_RE.matches(p.content)) value else current
                key == "pin" || key == "neo_password" -> {
                    val v = wholeNumber(value) ?: return current
                    val max = if (key == "pin") 9999L else 0xFFFFFFFFL
                    return if (v in 0L..max) JsonPrimitive(v) else current
                }
                key in BOOLS -> return if (value.isBool()) value else current
                key in INT_RANGES -> {
                    val (lo, hi) = INT_RANGES.getValue(key)
                    val v = finite(value) ?: return current
                    return JsonPrimitive(minOf(hi.toDouble(), maxOf(lo.toDouble(), round(v))).toInt())
                }
                key == "poll_interval_s" -> {
                    val v = finite(value) ?: return current
                    return JsonPrimitive(minOf(10.0, maxOf(0.25, v)))
                }
                key == "heater_names" -> return if (value is JsonObject) cleanNames(value) else current
                key in TEXT_KEYS ->
                    return if (p != null && p.isString) JsonPrimitive(p.content.pyStrip()) else current
            }
            return current
        }

        /** Parse settings-file text; anything unreadable falls back to the defaults per key. */
        fun load(text: String?): AppConfig {
            val cfg = AppConfig(LinkedHashMap(DEFAULTS))
            if (text == null) return cfg
            try {
                val data = lenient.parseToJsonElement(text) as? JsonObject ?: return cfg
                for ((k, v) in data) {
                    val def = DEFAULTS[k] ?: continue
                    cfg.values[k] = coerce(k, v, def)
                }
                if ("theme" in data && "look_mode" !in data) {
                    val (mode, colour, surface) = OLD_THEMES.getValue(cfg.theme)
                    cfg.values["look_mode"] = JsonPrimitive(mode)
                    cfg.values["look_colour"] = JsonPrimitive(colour)
                    cfg.values["look_surface"] = JsonPrimitive(surface)
                    if (colour == "custom") cfg.values["look_custom"] = JsonPrimitive(cfg.neonAccent)
                }
            } catch (e: Exception) {
                // corrupt file: defaults
            }
            return cfg
        }
    }

    init {
        for ((k, d) in DEFAULTS) if (k !in values) values[k] = d
    }

    private fun effective(key: String): JsonElement? {
        val def = DEFAULTS[key] ?: return values[key]
        return coerce(key, values[key] ?: def, def)
    }

    private fun str(key: String) = (effective(key) as JsonPrimitive).content
    private fun num(key: String) = (effective(key) as JsonPrimitive).double
    private fun flag(key: String) = (effective(key) as JsonPrimitive).boolean

    val theme get() = str("theme")
    val lookMode get() = str("look_mode")
    val lookColour get() = str("look_colour")
    val lookSurface get() = str("look_surface")
    val lookCustom get() = str("look_custom")
    val trackFuelSoot get() = flag("track_fuel_soot")
    val pin get() = (effective("pin") as JsonPrimitive).int
    val neoPassword get() = (effective("neo_password") as JsonPrimitive).long
    val macOverride get() = str("mac_override")
    val units get() = str("units")
    val clock12h get() = flag("clock_12h")
    val labelFuel get() = flag("label_fuel")
    val labelSoot get() = flag("label_soot")
    val autoConnect get() = flag("auto_connect")
    val autoSyncClock get() = flag("auto_sync_clock")
    val lastDevice get() = str("last_device")
    val lastDeviceName get() = str("last_device_name")
    val heaterNames: Map<String, String> get() = (effective("heater_names") as JsonObject).mapValues { (it.value as JsonPrimitive).content }
    val lastDeviceAdvert get() = str("last_device_advert")
    val pollIntervalS get() = num("poll_interval_s")
    val fanOnlyOptIn get() = flag("fan_only_opt_in")
    val burnOffMinutes get() = (effective("burn_off_minutes") as JsonPrimitive).int
    val burnOffOnStart get() = flag("burn_off_on_start")
    val burnOffOnStop get() = flag("burn_off_on_stop")
    val turboMinutes get() = (effective("turbo_minutes") as JsonPrimitive).int
    val lowFuelPct get() = (effective("low_fuel_pct") as JsonPrimitive).int
    val fuelType get() = str("fuel_type")
    val neonGlow get() = str("neon_glow")
    val neonAccent get() = str("neon_accent")
    val calmVisuals get() = flag("calm_visuals")
    val batteryPromptShown get() = flag("battery_prompt_shown")
    val backgroundConnection get() = flag("background_connection")
    val diagnosticsLog get() = flag("diagnostics_log")
    val updateCheck get() = flag("update_check")
    val backgroundLeaveMode get() = str("background_leave_mode")
    val hintsDismissed get() = str("hints_dismissed")

    /** Coerced value of a known key (null for an unknown key). */
    operator fun get(key: String): JsonElement? = if (key in DEFAULTS) effective(key) else null

    /** Set one known key through [coerce] (bad values keep the current one; unknown keys are ignored). */
    fun set(key: String, value: JsonElement) {
        val def = DEFAULTS[key] ?: return
        values[key] = coerce(key, value, effective(key) ?: def)
    }

    /** Python `Api.set_config`: apply a patch of known keys. */
    fun setConfig(patch: Map<String, JsonElement>) {
        for ((k, v) in patch) set(k, v)
    }

    /** The settings as stored (every default key, coerced). */
    fun toMap(): Map<String, JsonElement> = DEFAULTS.keys.associateWithTo(LinkedHashMap()) { effective(it)!! }

    fun toJson(): String = pretty.encodeToString(JsonObject.serializer(), JsonObject(toMap()))

    // AppConfigView -------------------------------------------------------
    override fun int(key: String): Int? = numeric(key)?.let { if (it.isFinite()) it.toInt() else null }

    override fun double(key: String): Double? = numeric(key)

    private fun numeric(key: String): Double? {
        val v = effective(key) ?: return null
        val p = v as? JsonPrimitive ?: return null
        if (v is JsonNull || v.isBool()) return null
        return finite(p)
    }

    override fun bool(key: String): Boolean {
        val v = effective(key) ?: return false
        if (v is JsonNull) return false
        val p = v as? JsonPrimitive ?: return true
        return when {
            v.isBool() -> p.content == "true"
            p.isString -> p.content.isNotEmpty()
            else -> (p.content.toDoubleOrNull() ?: 1.0) != 0.0
        }
    }
}
