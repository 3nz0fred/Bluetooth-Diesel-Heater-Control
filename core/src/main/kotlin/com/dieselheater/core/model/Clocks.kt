package com.dieselheater.core.model

import java.time.LocalTime
import kotlin.time.TimeSource

/** Monotonic seconds. */
fun interface Mono { fun now(): Double }

object SystemMono : Mono {
    // Use a process-wide origin and add 1e6 so every "0.0 = no window" initial value stays in the past.
    private val origin = TimeSource.Monotonic.markNow()
    override fun now(): Double = origin.elapsedNow().inWholeNanoseconds / 1e9 + 1_000_000.0
}

/** Local wall-clock (hour, minute). */
fun interface WallClock { fun hm(): Pair<Int, Int> }

object SystemWallClock : WallClock {
    override fun hm(): Pair<Int, Int> {
        val t = LocalTime.now()
        return t.hour to t.minute
    }
}
