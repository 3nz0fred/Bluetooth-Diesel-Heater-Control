package com.dieselheater.core.model

import java.time.LocalDateTime
import kotlin.time.TimeSource

/** Monotonic seconds. */
fun interface Mono { fun now(): Double }

object SystemMono : Mono {
    // Use a process-wide origin and add 1e6 so every "0.0 = no window" initial value stays in the past.
    private val origin = TimeSource.Monotonic.markNow()
    override fun now(): Double = origin.elapsedNow().inWholeNanoseconds / 1e9 + 1_000_000.0
}

/** Local wall-clock date and time. */
fun interface WallClock {
    fun now(): LocalDateTime
    fun hm(): Pair<Int, Int> = now().let { it.hour to it.minute }
}

object SystemWallClock : WallClock {
    override fun now(): LocalDateTime = LocalDateTime.now()
}
