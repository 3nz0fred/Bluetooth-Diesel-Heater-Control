package com.dieselheater.app.ui.screens

import androidx.compose.ui.platform.LocalDensity
import com.dieselheater.app.ui.components.wholeWords
import com.dieselheater.app.ui.components.BesideOrBelow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.components.Panel
import com.dieselheater.app.ui.theme.LocalHeaterTokens

/** A titled card of settings (Heater, Appearance, Fuel...). */
@Composable
internal fun SettingsPanel(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val t = LocalHeaterTokens.current
    Panel(modifier.fillMaxWidth()) {
        Text(
            title,
            Modifier.padding(bottom = 4.dp),
            style = TextStyle(
                color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold,
                fontSize = 16.sp, letterSpacing = 0.sp,
                shadow = null,
            ),
        )
        content()
    }
}

/** The small "Experimental" tag beside a setting that is not confirmed on every heater model. */
@Composable
internal fun ExperimentalBadge() {
    val t = LocalHeaterTokens.current
    val shape = RoundedCornerShape(6.dp)
    Text(
        "Experimental",
        Modifier.padding(start = 8.dp).border(1.dp, t.accentText, shape).padding(horizontal = 6.dp, vertical = 1.dp),
        style = TextStyle(color = t.accentText, fontFamily = t.fonts.body, fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 0.4.sp),
    )
}

/**
 * One setting: its title (with the Experimental tag), its help, and the control on the right ([stacked]: below, for
 * text fields and wide controls). [warn] shows the help as a warning (the timer starts the heater unattended).
 */
@Composable
internal fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    help: String? = null,
    experimental: Boolean = false,
    warn: Boolean = false,
    saving: Boolean = false,
    stacked: Boolean = false,
    control: @Composable () -> Unit,
) {
    val t = LocalHeaterTokens.current
    val text: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = TextStyle(color = t.text, fontFamily = t.fonts.body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp), modifier = Modifier.weight(1f, fill = false))
                if (experimental) ExperimentalBadge()
            }
            if (help != null) {
                val style = TextStyle(
                    color = if (warn) t.dangerText else t.muted, fontFamily = t.fonts.body, fontSize = 12.sp,
                    fontWeight = if (warn) FontWeight.Bold else FontWeight.Normal,
                )
                Text(help, Modifier.padding(top = 1.dp).wholeWords(help, style), style = style)
            }
            if (saving) Text("Saving …", style = TextStyle(color = t.accentText, fontFamily = t.fonts.body, fontSize = 11.sp))
        }
    }
    if (stacked) {
        Column(modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            text(Modifier.fillMaxWidth())
            control()
        }
    } else {
        BesideOrBelow(modifier.fillMaxWidth().padding(vertical = 6.dp).heightIn(min = 48.dp), end = control) { text(Modifier) }
    }
}

@Composable
internal fun SettingSwitch(checked: Boolean, onChange: (Boolean) -> Unit, tag: String, description: String, enabled: Boolean = true) {
    val t = LocalHeaterTokens.current
    Switch(
        checked, onChange,
        Modifier.testTag(tag).semantics { contentDescription = description },
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedTrackColor = t.accent, checkedThumbColor = t.onAccent, checkedBorderColor = t.accent,
            uncheckedTrackColor = Color.Transparent, uncheckedThumbColor = t.muted, uncheckedBorderColor = t.muted,
        ),
    )
}

/** A row of choices, one selected; wraps on a narrow screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> ChoiceChips(
    options: List<Pair<T, String>>,
    selected: T?,
    tagPrefix: String,
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
) {
    val t = LocalHeaterTokens.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            val shape = RoundedCornerShape(10.dp)
            Box(
                Modifier.heightIn(min = 44.dp).clip(shape).alpha(if (enabled) 1f else 0.5f)
                    .background(if (on) t.accent else Color.Transparent)
                    .border(1.dp, if (on) t.accent else t.line, shape)
                    .semantics { role = Role.RadioButton; this.selected = on }
                    .clickable(enabled = enabled && !on) { onSelect(value) }
                    .padding(horizontal = 14.dp).testTag("$tagPrefix$label"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = TextStyle(
                        color = if (on) t.onAccent else t.text, fontFamily = t.fonts.body, fontSize = 13.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    ),
                )
            }
        }
    }
}

/** [-] value [+]. */
@Composable
internal fun Stepper(
    value: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    tag: String,
    what: String,
    canMinus: Boolean = true,
    canPlus: Boolean = true,
) {
    val t = LocalHeaterTokens.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        StepBox("−", "Decrease $what", canMinus, Modifier.testTag("${tag}_minus"), onMinus)
        Text(
            value, Modifier.widthIn(min = 52.dp).testTag("${tag}_value"),
            style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 15.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center),
        )
        StepBox("+", "Increase $what", canPlus, Modifier.testTag("${tag}_plus"), onPlus)
    }
}

@Composable
private fun StepBox(label: String, description: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val t = LocalHeaterTokens.current
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.size(44.dp).clip(shape).border(1.dp, t.line, shape).alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TextStyle(color = t.text, fontFamily = t.fonts.display, fontWeight = FontWeight.Bold, fontSize = 20.sp))
    }
}

/** A text field that commits on Done or when it loses focus with a changed value. [reset] is the stored value. */
@Composable
internal fun CommitField(
    reset: String,
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Decimal,
    placeholder: String? = null,
    onCommit: (String) -> Unit,
) {
    val t = LocalHeaterTokens.current
    var text by remember(reset) { mutableStateOf(reset) }
    val commit = { if (text.trim() != reset.trim()) onCommit(text.trim()) }
    OutlinedTextField(
        text, { text = it },
        modifier.widthIn(min = 96.dp * maxOf(1f, LocalDensity.current.fontScale)).testTag(tag).onFocusChanged { if (!it.isFocused) commit() },
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        singleLine = true,
        textStyle = TextStyle(color = t.text, fontFamily = t.fonts.body, fontSize = 15.sp),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { commit() }),
    )
}

/** The number in a field: decimal comma or point, null when it is not one. */
internal fun parseNumber(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

/** A smaller title inside a card. */
@Composable
internal fun SubHeading(text: String) {
    val t = LocalHeaterTokens.current
    Text(text, Modifier.padding(top = 12.dp, bottom = 2.dp), style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontWeight = FontWeight.Bold, fontSize = 13.sp))
}

@Composable
internal fun Note(text: String) {
    val t = LocalHeaterTokens.current
    Text(text, Modifier.padding(vertical = 4.dp), style = TextStyle(color = t.muted, fontFamily = t.fonts.body, fontSize = 12.sp))
}

@Composable
internal fun Gap(h: Int = 8) = Spacer(Modifier.size(width = 1.dp, height = h.dp))
