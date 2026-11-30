package com.dieselheater.core.alerts

import com.dieselheater.core.config.AppConfig
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AlertSettingsTest {
    private val off = JsonPrimitive(false)
    private fun cfg(vararg p: Pair<String, JsonElement>) = AppConfig.load(null).also { it.setConfig(p.toMap()) }.toMap()

    @Test
    fun `everything_is_on_by_default`() {
        val c = AppConfig.load(null).toMap()
        for (k in AlertKind.values()) assertTrue(alertEnabled(k, c), k.name)
        assertTrue(statusNotificationEnabled(c))
    }

    @Test
    fun `new_keys_are_coerced`() {
        val c = AppConfig.load(null)
        c.set("notify_alerts", JsonPrimitive("no"))
        assertEquals(JsonPrimitive(true), c.toMap()["notify_alerts"])
        c.set("notify_fuel", off)
        assertEquals(JsonPrimitive(false), c.toMap()["notify_fuel"])
        c.set("hints_dismissed", JsonPrimitive("  programme_ending "))
        assertEquals(JsonPrimitive("programme_ending"), c.toMap()["hints_dismissed"])
        c.set("hints_dismissed", JsonPrimitive(5))
        assertEquals(JsonPrimitive("programme_ending"), c.toMap()["hints_dismissed"])
        assertEquals(JsonPrimitive(false), AppConfig.load("""{"notify_status": false}""").toMap()["notify_status"])
    }

    @Test
    fun `master_switch_silences_only_the_optional_kinds`() {
        val c = cfg("notify_alerts" to off)
        for (k in AlertKind.values()) assertEquals(k in ALWAYS_ON_ALERTS, alertEnabled(k, c), k.name)
        assertEquals(setOf(AlertKind.CO_HIGH, AlertKind.EMERGENCY_CONFIRMED, AlertKind.EMERGENCY_FAILED), ALWAYS_ON_ALERTS)
    }

    @Test
    fun `category_switches_control_their_kinds`() {
        assertFalse(alertEnabled(AlertKind.LOW_FUEL, cfg("notify_fuel" to off)))
        assertTrue(alertEnabled(AlertKind.FAULT, cfg("notify_fuel" to off)))
        val link = cfg("notify_link" to off)
        for (k in listOf(AlertKind.LINK_LOST_DURING_PROGRAMME, AlertKind.ENDING_SENT_AFTER_RETURN, AlertKind.RESUMED_AFTER_KILL)) assertFalse(alertEnabled(k, link), k.name)
        val faults = cfg("notify_faults" to off)
        assertFalse(alertEnabled(AlertKind.FAULT, faults))
        assertFalse(alertEnabled(AlertKind.LOW_VOLTAGE, faults))
        val prog = cfg("notify_programme" to off)
        assertFalse(alertEnabled(AlertKind.PROGRAMME_FINISHED, prog))
        assertFalse(alertEnabled(AlertKind.PROGRAMME_FAILED, prog))
    }

    @Test
    fun `always_on_kinds_pass_whatever_is_set`() {
        val all = cfg("notify_alerts" to off, "notify_link" to off, "notify_faults" to off, "notify_fuel" to off, "notify_programme" to off)
        for (k in ALWAYS_ON_ALERTS) assertTrue(alertEnabled(k, all), k.name)
        assertTrue(alertEnabled(AlertKind.CO_HIGH, mapOf("notify_alerts" to off)))
    }

    @Test
    fun `missing_keys_mean_on`() {
        assertTrue(alertEnabled(AlertKind.LOW_FUEL, emptyMap()))
        assertTrue(statusNotificationEnabled(emptyMap()))
        assertFalse(statusNotificationEnabled(cfg("notify_status" to off)))
    }
}
