package com.dieselheater.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import com.dieselheater.app.ui.theme.LocalCalm
import com.dieselheater.app.ui.theme.LocalHeaterTokens

private val SparkDx = floatArrayOf(-14f, 10f, -4f)
private val SparkDelay = floatArrayOf(0f, 0.8f, 1.6f)
private const val SPARK_PERIOD_S = 2.4f

/**
 * Three embers rising from the middle of the dial while the heater burns (mockup `.spark` / `@keyframes
 * rise`): 2.4 s linear, staggered 0.8 s; fade in over the first 15%, then out while drifting up 110 dp
 * and sideways. Draws nothing at all when calm.
 *
 * Fill the dial's box with it; offsets are in dp.
 */
@Composable
fun Sparks(modifier: Modifier = Modifier, originY: Float = 0.5f) {
    val calm = LocalCalm.current
    if (calm) return
    val t = LocalHeaterTokens.current
    val colour = if (t.isNeon) t.neonGlow else t.accent
    val p = loopProgress((SPARK_PERIOD_S * 1000).toInt(), calm = false)
    Canvas(modifier.graphicsLayer {}) {
        val d = density
        val cx = size.width / 2f
        val cy = size.height * originY
        for (i in 0 until 3) {
            // time within this spark's own cycle
            var u = p.value - SparkDelay[i] / SPARK_PERIOD_S
            u -= kotlin.math.floor(u)
            val a = if (u < 0.15f) u / 0.15f else 1f - (u - 0.15f) / 0.85f
            val y = (30f - 110f * u) * d                     // translate(0,30px) -> (dx,-80px)
            val x = SparkDx[i] * u * d
            val c = Offset(cx + x, cy + y)
            drawCircle(colour.copy(alpha = 0.22f * a), radius = 6f * d, center = c)
            drawCircle(colour.copy(alpha = a), radius = 1.5f * d, center = c)
        }
    }
}
