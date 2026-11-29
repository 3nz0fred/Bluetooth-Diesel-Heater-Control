package com.dieselheater.app.ui

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Display-corner geometry. A rounded corner of radius r is a quarter circle centred r in from both screen edges.
 * A point at distance d from one edge (d < r) is only visible if it is at least `arcInset(r, d)` in from the other.
 */
object CornerMath {
    /** The inset from the perpendicular edge at which the arc is reached, [edgeDistance] in from the near edge. */
    fun arcInset(radius: Float, edgeDistance: Float): Float {
        if (radius <= 0f || edgeDistance >= radius) return 0f
        val d = max(0f, edgeDistance)
        val dy = radius - d
        return radius - sqrt(radius * radius - dy * dy)
    }

    /** Extra padding still needed beyond [existing] for a rect whose near edge is [edgeDistance] from the screen edge. */
    fun safePadding(radius: Float, edgeDistance: Float, existing: Float): Float =
        max(0f, arcInset(radius, edgeDistance) - existing)
}
