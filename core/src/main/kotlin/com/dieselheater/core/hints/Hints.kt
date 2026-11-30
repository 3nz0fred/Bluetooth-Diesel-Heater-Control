package com.dieselheater.core.hints

import com.dieselheater.core.alerts.Alert
import com.dieselheater.core.alerts.AlertKind

/** The one-time explanation of why the heater went back to its previous setting after a programme. */
const val HINT_PROGRAMME_ENDING = "programme_ending"

const val HINTS_DISMISSED_KEY = "hints_dismissed"

/** The alert for an ending the app sent after the link came back, and which put the previous level/target back. */
fun endingHintTriggered(a: Alert): Boolean = a.kind == AlertKind.ENDING_SENT_AFTER_RETURN && a.restoring

fun hintDismissed(csv: String, id: String): Boolean = csv.split(',').any { it.trim() == id }

fun withHintDismissed(csv: String, id: String): String =
    if (hintDismissed(csv, id)) csv else (csv.split(',').map { it.trim() }.filter { it.isNotEmpty() } + id).joinToString(",")

fun shouldShowHint(pending: Boolean, dismissedCsv: String, id: String): Boolean = pending && !hintDismissed(dismissedCsv, id)
