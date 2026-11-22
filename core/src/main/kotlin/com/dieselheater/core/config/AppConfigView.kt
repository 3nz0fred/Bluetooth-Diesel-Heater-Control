package com.dieselheater.core.config

/**
 * Read-only view of the app settings, as the programme engine (and later the controller) reads them:
 * the Kotlin side of Python's `settings().get(key)`. Task 8's `AppConfig` implements it.
 */
interface AppConfigView {
    /** The value as a whole number, or null when absent or not a number. */
    fun int(key: String): Int?

    /** The value as a double, or null when absent or not a number (Python `float(v)` of a number). */
    fun double(key: String): Double?

    /** Python truthiness of `settings.get(key)`: absent, null, false, 0 and "" are false. */
    fun bool(key: String): Boolean
}

/** Map-backed [AppConfigView] (tests, vector replay); values are Boolean, Number, String or null. */
class MapConfigView(private val values: Map<String, Any?>) : AppConfigView {
    override fun int(key: String): Int? = (values[key] as? Number)?.toInt()

    override fun double(key: String): Double? = (values[key] as? Number)?.toDouble()

    override fun bool(key: String): Boolean = when (val v = values[key]) {
        null -> false
        is Boolean -> v
        is Number -> v.toDouble() != 0.0
        is String -> v.isNotEmpty()
        else -> true
    }
}
