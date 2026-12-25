package com.dieselheater.app.ui

import com.dieselheater.core.model.cToF
import com.dieselheater.core.model.fToC
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The dial's arithmetic, kept out of the composable so it can be tested on the JVM. Targets and readings
 * are degrees Celsius everywhere; [unit] is the heater's own display unit ("C" or "F", as `HeaterState.tempUnit`).
 * In Fahrenheit the target steps whole degrees F and is converted back with `fToC`, exactly as `app.js` does
 * (`sendTarget` / `nudgeTarget`, the #17 fix), so every whole degree F is reachable.
 */
object DialMath {
    /** The arc starts at 135 deg (lower left) and sweeps 270 deg clockwise (screen angles: 0 = 3 o'clock, y down). */
    const val START_DEG = 135f
    const val SWEEP_DEG = 270f

    fun isF(unit: String?): Boolean = unit != null && unit.trim().trimStart('°').equals("F", ignoreCase = true)

    /** What the user sees for [c] degrees Celsius, in [unit] (not rounded). */
    fun toDisplay(c: Double, unit: String?): Double = if (isF(unit)) c * 9 / 5 + 32 else c

    /** The fraction (0..1) of the arc that [angleDeg] points at; the 90 deg gap at the bottom snaps to the nearer end. */
    fun fractionFromAngle(angleDeg: Float): Float {
        var a = angleDeg % 360f
        if (a < 0f) a += 360f
        var rel = a - START_DEG
        if (rel < 0f) rel += 360f
        return if (rel <= SWEEP_DEG) rel / SWEEP_DEG else if (rel > SWEEP_DEG + (360f - SWEEP_DEG) / 2f) 0f else 1f
    }

    /**
     * The target (degrees C) under a finger at screen angle [deg] (`atan2(dy, dx)` in degrees, any sign), within
     * [range] (whole degrees C). Whole degrees in Celsius; whole degrees Fahrenheit (converted with `fToC`) in F.
     */
    fun targetFromAngle(deg: Float, range: IntRange, unit: String): Double {
        val f = fractionFromAngle(deg)
        val c = (range.first + f * (range.last - range.first)).toDouble()
        val raw = if (isF(unit)) fToC(cToF(c).toDouble()) else floor(c + 0.5)
        return clamp(raw, range)
    }

    /** One step from [target] (degrees C): one display unit, in whole numbers, as `nudgeTarget`; the caller clamps. */
    fun nudge(target: Double, dir: Int, unit: String): Double =
        if (isF(unit)) fToC((cToF(target) + dir).toDouble())
        else (floor(target + 0.5) + dir)       // JS Math.round: halves go up

    fun clamp(c: Double, range: IntRange): Double = maxOf(range.first.toDouble(), minOf(range.last.toDouble(), c))

    /** A reading in [unit]: one decimal, none when whole ("22", "21.4", "71.6"), like `fmtTemp`. */
    fun formatTemp(c: Double, unit: String?): String {
        val r = (toDisplay(c, unit) * 10).roundToInt() / 10.0
        return if (r == floor(r)) r.toInt().toString() else "%.1f".format(java.util.Locale.ROOT, r)
    }

    /** A target in [unit]: a whole number, like `fmtTarget`. */
    fun formatTarget(c: Double, unit: String?): String = Math.round(toDisplay(c, unit)).toString()

    /**
     * The two lines in the middle of the dial under the room temperature. A target (or level) the heater has not
     * confirmed yet ([pending]) is marked with an ellipsis, never drawn as if it were set.
     */
    fun targetLine(mode: String?, target: Double?, level: Int?, unit: String, pending: Boolean): String? {
        val dots = if (pending) " …" else ""
        return when {
            mode == "temperature" && target != null -> "Target ${formatTarget(target, unit)}°$dots\nThermostat"
            mode == "start_stop" && target != null -> "Target ${formatTarget(target, unit)}°$dots\nAuto start/stop"
            mode == "cleaning" -> "Clean-out"
            mode == "level" && level != null -> "Level $level$dots\nManual"
            mode == "ventilation" -> "Fan only"
            else -> null
        }
    }
}

/**
 * One drag of the target notch. A drag that ends delivers its last value to send; one that is cancelled (a parent
 * took the gesture over, e.g. scrolling) must discard the draft that was shown while dragging and send nothing.
 */
class DragTracker {
    private var active = false
    private var last: Double? = null

    fun begin(grabbed: Boolean) {
        active = grabbed
        last = null
    }

    /** True when [v] is a new value (draft + tick); false when nothing changed or no drag is active. */
    fun move(v: Double): Boolean {
        if (!active || v == last) return false
        last = v
        return true
    }

    /** The value to send when the finger lifts, or null when there is none (never moved, or not dragging). */
    fun end(): Double? {
        val v = if (active) last else null
        active = false
        last = null
        return v
    }

    /** The gesture was cancelled: true when a draft was showing and must be discarded. */
    fun cancel(): Boolean {
        val had = active && last != null
        active = false
        last = null
        return had
    }

    val isActive: Boolean get() = active
}
