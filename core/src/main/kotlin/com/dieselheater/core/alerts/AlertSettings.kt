package com.dieselheater.core.alerts

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** Alerts that cannot be switched off: carbon monoxide and the emergency stop's outcome are safety messages. */
val ALWAYS_ON_ALERTS = setOf(AlertKind.CO_HIGH, AlertKind.EMERGENCY_CONFIRMED, AlertKind.EMERGENCY_FAILED)

const val NOTIFY_ALERTS = "notify_alerts"       // master switch for the optional alerts
const val NOTIFY_STATUS = "notify_status"       // the ongoing status notification (kept, but minimal, when off)
const val NOTIFY_LINK = "notify_link"
const val NOTIFY_FAULTS = "notify_faults"
const val NOTIFY_FUEL = "notify_fuel"
const val NOTIFY_PROGRAMME = "notify_programme"

/** The category switch of an optional [kind] (null for the always-on kinds). */
fun alertCategoryKey(kind: AlertKind): String? = when (kind) {
    AlertKind.LINK_LOST_DURING_PROGRAMME, AlertKind.ENDING_SENT_AFTER_RETURN, AlertKind.RESUMED_AFTER_KILL -> NOTIFY_LINK
    AlertKind.FAULT, AlertKind.LOW_VOLTAGE -> NOTIFY_FAULTS
    AlertKind.LOW_FUEL -> NOTIFY_FUEL
    AlertKind.PROGRAMME_FINISHED, AlertKind.PROGRAMME_FAILED -> NOTIFY_PROGRAMME
    AlertKind.CO_HIGH, AlertKind.EMERGENCY_CONFIRMED, AlertKind.EMERGENCY_FAILED -> null
}

private fun Map<String, JsonElement>.on(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: true

/** Whether [kind] may be shown (as a notification, or a banner in the app) under the settings [cfg]; missing keys mean on. */
fun alertEnabled(kind: AlertKind, cfg: Map<String, JsonElement>): Boolean {
    if (kind in ALWAYS_ON_ALERTS) return true
    val key = alertCategoryKey(kind) ?: return true
    return cfg.on(NOTIFY_ALERTS) && cfg.on(key)
}

/** True: the ongoing notification is the normal one; false: minimal and silent (Android still needs it). */
fun statusNotificationEnabled(cfg: Map<String, JsonElement>): Boolean = cfg.on(NOTIFY_STATUS)
