package com.dieselheater.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.theme.LocalHeaterTokens

/**
 * A plain tap button in the same three looks as [HoldButton] (Stop, "End turbo", a sheet's "Cancel"...). Used
 * where a tap is safe: stopping, ending a programme. [confirmHaptic] gives the "confirm" buzz of a stop.
 */
@Composable
fun TapButton(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    kind: ActionKind = ActionKind.Main,
    confirmHaptic: Boolean = false,
    onClick: () -> Unit,
) {
    val t = LocalHeaterTokens.current
    val look = t.look(kind)
    val shape = t.buttonShape()
    val haptics = LocalHapticFeedback.current
    val brush = remember(look.fillA, look.fillB) {
        if (look.fillA == look.fillB) null else Brush.horizontalGradient(listOf(look.fillA, look.fillB))
    }
    val glow = if (t.isNeon) look.fillA.takeIf { kind == ActionKind.Main } ?: look.border else Color.Transparent
    Box(
        modifier
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .neonGlow(glow, 12.dp, shape, enabled = enabled && glow != Color.Transparent)
            .clip(shape)
            .then(if (brush != null) Modifier.background(brush) else Modifier.background(look.fillA))
            .border(1.dp, if (look.border == Color.Transparent) Color.Transparent else look.border, shape)
            .semantics { role = Role.Button; if (!enabled) disabled() }
            .clickable(enabled = enabled, role = Role.Button) {
                if (confirmHaptic) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                onClick()
            }
            .heightIn(min = 48.dp)
            .padding(horizontal = 6.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (t.isNeon) label.uppercase() else label,
            style = TextStyle(
                color = look.label,
                fontFamily = t.fonts.display,
                fontWeight = if (t.isNeon) (if (kind == ActionKind.Main) FontWeight.Black else FontWeight.Bold) else FontWeight.Bold,
                fontSize = if (t.isNeon) 11.sp else 13.sp,
                letterSpacing = if (t.isNeon) 1.1.sp else 0.sp,
                shadow = if (t.isNeon && kind != ActionKind.Main) androidx.compose.ui.graphics.Shadow(look.label, androidx.compose.ui.geometry.Offset.Zero, 10f) else null,
            ),
            textAlign = TextAlign.Center,
        )
    }
}
