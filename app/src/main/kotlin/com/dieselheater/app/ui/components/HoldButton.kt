package com.dieselheater.app.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dieselheater.app.ui.theme.ButtonLook
import com.dieselheater.app.ui.theme.HeaterTokens
import com.dieselheater.app.ui.theme.LocalHeaterTokens
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Opacity of a disabled button (Hold and Tap alike): clearly dimmer, the label still readable. */
const val DISABLED_ALPHA = 0.45f

/** Which of the mockup's three button looks a button takes. */
enum class ActionKind { Main, Turbo, Burn }

internal fun HeaterTokens.look(kind: ActionKind): ButtonLook = when (kind) {
    ActionKind.Main -> main
    ActionKind.Turbo -> turbo
    ActionKind.Burn -> burn
}

/** Rounded (16 dp) normally; cut top-left / bottom-right corners (8 dp) in Neon. */
internal fun HeaterTokens.buttonShape(): Shape =
    if (isNeon) CutCornerShape(topStart = NeonCut, topEnd = 0.dp, bottomEnd = NeonCut, bottomStart = 0.dp) else RoundedCornerShape(16.dp)

/**
 * A button that fires only after being held for [holdMs] (default 600 ms), so a touch in a pocket can
 * not start or stop the heater. A fill sweeps across while held; the haptic "confirm" buzz and
 * [onConfirmed] fire exactly once, the instant the hold completes (even if the finger stays down).
 * Releasing early cancels. The gesture lives in one pointer-input coroutine that survives
 * recomposition and theme changes, so swapping the theme mid-hold neither cancels nor repeats it.
 *
 * TalkBack users get a long-press action ("confirm") instead of a hold.
 */
@Composable
fun HoldButton(
    label: String,
    modifier: Modifier = Modifier,
    holdMs: Int = 600,
    enabled: Boolean = true,
    kind: ActionKind = ActionKind.Main,
    onConfirmed: () -> Unit,
) {
    val t = LocalHeaterTokens.current
    val look = t.look(kind)
    val shape = t.buttonShape()
    val haptics = LocalHapticFeedback.current
    val confirmed = rememberUpdatedState(onConfirmed)
    val holdFor = rememberUpdatedState(holdMs)
    val isEnabled = rememberUpdatedState(enabled)
    val hapticNow = rememberUpdatedState(haptics)
    val fill = remember { mutableFloatStateOf(0f) }

    val labelStyle = TextStyle(
        color = look.label,
        fontFamily = t.fonts.display,
        fontWeight = if (t.isNeon) (if (kind == ActionKind.Main) FontWeight.Black else FontWeight.Bold) else FontWeight.Bold,
        fontSize = if (t.isNeon) 11.sp else 13.sp,
        letterSpacing = if (t.isNeon) 1.1.sp else 0.sp,
        shadow = if (t.isNeon && kind != ActionKind.Main) androidx.compose.ui.graphics.Shadow(look.label, Offset.Zero, 10f) else null,
    )
    val brush = remember(look.fillA, look.fillB) {
        if (look.fillA == look.fillB) null else Brush.horizontalGradient(listOf(look.fillA, look.fillB))
    }
    val progressTint = look.label.copy(alpha = 0.28f)
    val glow = if (t.isNeon) look.fillA.takeIf { kind == ActionKind.Main } ?: look.border else Color.Transparent

    Box(
        modifier
            .alpha(if (enabled) 1f else DISABLED_ALPHA)           // a refused control must look refused (as TapButton)
            .neonGlow(glow, 12.dp, shape, enabled = enabled && glow != Color.Transparent)
            .clip(shape)
            .drawBehind {
                if (brush != null) drawRect(brush) else drawRect(look.fillA)
                // hold progress sweeping left to right
                val f = fill.floatValue
                if (f > 0f) drawRect(progressTint, Offset.Zero, Size(size.width * f, size.height))
            }
            .border(1.dp, if (look.border == Color.Transparent) Color.Transparent else look.border, shape)
            .semantics {
                role = Role.Button
                if (!enabled) disabled()
                onLongClick(label = "Confirm: $label") {
                    if (enabled) { onConfirmed(); true } else false
                }
            }
            .pointerInput(Unit) {
                coroutineScope {
                val scope = this
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    if (!isEnabled.value) {
                        waitForUpOrCancellation()
                        return@awaitEachGesture
                    }
                    var released = false
                    val ms = holdFor.value
                    // Visual progress: a frame loop in its own coroutine; the timer below is the authority.
                    val progress = scope.launch { runHoldProgress(ms, fill) }
                    withTimeoutOrNull(ms.toLong()) {
                        waitForUpOrCancellation()
                        released = true
                    }
                    progress.cancel()
                    if (!released) {
                        if (isEnabled.value) {           // disabled mid-hold (link dropped, command in flight): no fire
                            fill.floatValue = 1f
                            hapticNow.value.performHapticFeedback(HapticFeedbackType.Confirm)
                            confirmed.value()
                        }
                        waitForUpOrCancellation()      // fires once per hold: wait for the finger to leave
                    }
                    fill.floatValue = 0f
                }
                }
            }
            .heightIn(min = 48.dp)
            .padding(horizontal = 6.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (t.isNeon) label.uppercase() else label, style = labelStyle, textAlign = TextAlign.Center)
    }
}

/** Drives [fill] from 0 to 1 over [ms] with frame timestamps (so it works even with animator scale 0). */
private suspend fun runHoldProgress(ms: Int, fill: MutableFloatState) {
    val start = withFrameNanos { it }
    while (true) {
        val now = withFrameNanos { it }
        val f = ((now - start) / 1_000_000f / ms).coerceIn(0f, 1f)
        fill.floatValue = f
        if (f >= 1f) break
    }
}
