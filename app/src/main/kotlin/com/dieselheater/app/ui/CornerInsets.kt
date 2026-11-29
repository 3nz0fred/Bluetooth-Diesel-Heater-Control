package com.dieselheater.app.ui

import android.os.Build
import android.view.RoundedCorner
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.max

/**
 * Extra padding, beyond the system-bar and cut-out insets already applied, that keeps content near a rounded display
 * corner inside the visible area. [topLeft] .. [bottomRight] are horizontal paddings for a bar at the top or bottom
 * edge; [railTop] and [railBottom] are vertical paddings for a rail on the left edge.
 */
data class CornerInsets(
    val topLeft: Dp = 0.dp,
    val topRight: Dp = 0.dp,
    val bottomLeft: Dp = 0.dp,
    val bottomRight: Dp = 0.dp,
    val railTop: Dp = 0.dp,
    val railBottom: Dp = 0.dp,
) {
    companion object { val None = CornerInsets() }
}

val LocalCornerInsets = compositionLocalOf { CornerInsets.None }

/** Reads the real corner radii (Android 12+) and the system-bar / cut-out insets and works out the extra padding. */
@Composable
fun rememberCornerInsets(): CornerInsets {
    val view = LocalView.current
    val density = LocalDensity.current
    val config = LocalConfiguration.current                       // rotation / fold changes the corners
    val ld = LocalLayoutDirection.current
    val bars = WindowInsets.systemBars
    val cut = WindowInsets.displayCutout
    val top = max(bars.getTop(density), cut.getTop(density))
    val bottom = max(bars.getBottom(density), cut.getBottom(density))
    val left = max(bars.getLeft(density, ld), cut.getLeft(density, ld))
    val right = max(bars.getRight(density, ld), cut.getRight(density, ld))
    return remember(config, top, bottom, left, right, density) {
        fun radius(pos: Int): Float =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) view.rootWindowInsets?.getRoundedCorner(pos)?.radius?.toFloat() ?: 0f else 0f
        val tl = radius(RoundedCorner.POSITION_TOP_LEFT)
        val tr = radius(RoundedCorner.POSITION_TOP_RIGHT)
        val bl = radius(RoundedCorner.POSITION_BOTTOM_LEFT)
        val br = radius(RoundedCorner.POSITION_BOTTOM_RIGHT)
        with(density) {
            CornerInsets(
                topLeft = CornerMath.safePadding(tl, top.toFloat(), left.toFloat()).toDp(),
                topRight = CornerMath.safePadding(tr, top.toFloat(), right.toFloat()).toDp(),
                bottomLeft = CornerMath.safePadding(bl, bottom.toFloat(), left.toFloat()).toDp(),
                bottomRight = CornerMath.safePadding(br, bottom.toFloat(), right.toFloat()).toDp(),
                railTop = CornerMath.safePadding(tl, left.toFloat(), top.toFloat()).toDp(),
                railBottom = CornerMath.safePadding(bl, left.toFloat(), bottom.toFloat()).toDp(),
            )
        }
    }
}
