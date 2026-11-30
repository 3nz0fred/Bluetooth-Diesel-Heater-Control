package com.dieselheater.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

const val ENDING_HINT_TITLE = "Why did the heater go back to its previous setting?"

const val ENDING_HINT_BODY =
    "A turbo or burn-off is timed by this app. If the connection drops, or you leave the app, the app finishes the " +
        "programme safely as soon as it can. That puts your previous level or target back, so the heater is never left " +
        "at full power."

const val ENDING_HINT_HOW =
    "To change this, open Settings and look at \"Stay connected in the background\" and \"If a programme is running when you leave\"."

/** The one-time explanation after the app finished a turbo or burn-off by itself. */
@Composable
internal fun EndingHintDialog(onOk: () -> Unit, onNever: () -> Unit, onOpenSettings: () -> Unit) {
    AlertDialog(
        onDismissRequest = onOk,
        title = { Text(ENDING_HINT_TITLE, Modifier.testTag("hint_title")) },
        text = {
            Column {
                Text(ENDING_HINT_BODY)
                Text(ENDING_HINT_HOW, Modifier.padding(top = 8.dp))
                TextButton(onClick = onOpenSettings, Modifier.testTag("hint_open_settings")) { Text("Open settings") }
            }
        },
        confirmButton = { TextButton(onClick = onOk, Modifier.testTag("hint_ok")) { Text("OK") } },
        dismissButton = { TextButton(onClick = onNever, Modifier.testTag("hint_never")) { Text("Don't show this again") } },
    )
}
