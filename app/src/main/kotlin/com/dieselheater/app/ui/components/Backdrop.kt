package com.dieselheater.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import com.dieselheater.app.ui.scene.LocalScene
import com.dieselheater.app.ui.scene.SceneView
import com.dieselheater.app.ui.theme.LocalHeaterTokens

/**
 * A 0..1 sawtooth over [periodMs] (or a triangle when [reverse]); constant 0 while calm so nothing
 * is scheduled at all. Read it inside draw / graphicsLayer lambdas so only that layer redraws.
 */
@Composable
internal fun loopProgress(periodMs: Int, calm: Boolean, reverse: Boolean = false, ease: Boolean = false): State<Float> {
    if (calm) return remember { mutableFloatStateOf(0f) }
    val t = rememberInfiniteTransition(label = "loop")
    return t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(periodMs, easing = if (ease) FastOutSlowInEasing else LinearEasing),
            if (reverse) RepeatMode.Reverse else RepeatMode.Restart,
        ),
        label = "p",
    )
}

/** What is behind every screen: the page colour with a soft light at the top, and on the Heater tab the live cutaway. Still, so it costs nothing. */
@Composable
fun HeaterBackdrop(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val t = LocalHeaterTokens.current
    Box(
        modifier.fillMaxSize().testTag("backdrop").drawWithCache {
            val glow = Brush.radialGradient(listOf(t.glow, t.bg), Offset(size.width * 0.6f, 0f), size.maxDimension * 0.75f)
            onDrawBehind { if (t.palette.black) drawRect(t.bg) else drawRect(glow) }
        },
    ) {
        LocalScene.current?.let { host ->
            SceneView(host)
            if (host.showing && host.headed) Spacer(
                Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars.add(WindowInsets(top = 92.dp)))
                    .background(Brush.verticalGradient(0f to t.bg.copy(alpha = 0.8f), 0.75f to t.bg.copy(alpha = 0.65f), 1f to t.bg.copy(alpha = 0f))),
            )
        }
        content()
    }
}
