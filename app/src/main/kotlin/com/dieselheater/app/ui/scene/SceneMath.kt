package com.dieselheater.app.ui.scene

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.dieselheater.app.ui.DialMath
import com.dieselheater.app.ui.partWord
import com.dieselheater.core.alerts.exchangerTemp
import com.dieselheater.core.model.HeaterState
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** What each part of the heater is doing, 0..1 (heat a little over), worked out from the readings the heater sends. */
data class Parts(val fan: Float = 0f, val flame: Float = 0f, val glow: Float = 0f, val pump: Float = 0f, val heat: Float = 0f)

/**
 * app.js `heaterParts`. Ignition starts with the glow plug alone. When the pump joins in is known only on heaters that report
 * it, so nothing is pumped or lit without that.
 */
fun heaterParts(s: HeaterState?): Parts {
    if (s == null) return Parts()
    val level = (s.gear?.takeIf { it != 0 } ?: s.setLevel?.takeIf { it != 0 } ?: 5).coerceIn(1, 10) / 10f
    val p = when {
        s.phase == "ventilation" || (s.phase == "running" && s.mode == "ventilation") -> Parts(fan = 0.3f + 0.6f * level)
        s.phase == "running" -> Parts(fan = 0.35f + 0.6f * level, flame = 0.25f + 0.75f * level, pump = 0.2f + 0.8f * level)
        s.phase == "cleaning" -> Parts(fan = 0.95f, flame = 1f, pump = 1f)
        s.phase == "self_test" -> Parts(fan = 0.3f)
        s.phase == "ignition" -> Parts(fan = 0.35f, glow = 1f, flame = if (s.pumpOn == true) 0.12f else 0f)
        s.phase == "cooldown" || s.phase == "shutting_down" -> Parts(fan = 0.8f)
        s.phase == "priming" -> Parts(pump = 1f)
        else -> Parts()
    }
    return p.copy(
        pump = when (s.pumpOn) { null -> p.pump; true -> if (p.pump > 0) p.pump else 0.3f; else -> 0f },
        glow = when (s.glowOn) { null -> p.glow; true -> 1f; else -> 0f },
        heat = s.exchangerTemp?.let { ((it - 20) / 190).coerceIn(0.0, 1.1).toFloat() } ?: (p.flame * 0.7f),
    )
}

/** Where each label points on the heater. */
internal val PARTS: Map<String, FloatArray> = linkedMapOf(
    "Fan" to floatArrayOf(-2.04f, 0.68f, 0f), "Glow plug" to floatArrayOf(-1f, 1.02f, 0.1f), "Burner" to floatArrayOf(-0.35f, 0.4f, 0f),
    "Exchanger" to floatArrayOf(1.7f, 0.76f, 0f), "Fuel pump" to floatArrayOf(0.55f, -1.28f, 0.4f),
)

/** The estimates, each shown in the first section and in the close-up of its own part. */
internal val TANK_MARK = floatArrayOf(3.25f, -0.2f, 1.55f)
internal val TANK_FOOT = floatArrayOf(3.05f, -1.45f, 1.55f)      // the label goes under it where the tank runs off a narrow screen
internal val SOOT_MARK = floatArrayOf(0.1f, -0.4f, 0f)

/** Where an estimate's label goes: its [box], and the [point] it belongs to. [cut]: under the tank, which runs off a narrow screen. */
internal class Spot(val box: Rect, val point: Offset, val cut: Boolean)

/**
 * The label of the tank ([above] it) or the soot (below it), [size] big, for a part at [mark] on a picture [width] wide whose free space
 * ends at [end]. Null where there is no room for it. All in px, [dp] of them to a dp.
 */
internal fun estimateSpot(mark: Offset, foot: Offset, above: Boolean, size: Size, width: Float, end: Float, dp: Float): Spot? {
    val cut = above && mark.x > width - 32 * dp
    val p = if (cut) foot else mark
    val gap = (if (cut) 4 else 14) * dp
    val y = if (above && !cut) max(p.y - gap - size.height, 0f) else p.y + gap
    if (p.x < 0 || y + size.height > end) return null
    val pad = 6 * dp
    val x = p.x.coerceIn(size.width / 2 + pad, width - size.width / 2 - if (cut) 36 * dp else pad)
    return Spot(Rect(x - size.width / 2 - pad, y - 2 * dp, x + size.width / 2 + pad, y + size.height + 2 * dp), p, cut)
}

/**
 * The fuel pump's label: under the pump at [p], or beside it where the free space ends ([area]) before the label would. It keeps clear
 * of the labels in [taken]. There is always a place for it: how far the heater is turned must not decide whether it shows.
 */
internal fun pumpSpot(p: Offset, size: Size, area: Rect, taken: List<Rect>, dp: Float): Rect {
    val pad = 6 * dp
    val w = size.width + 2 * pad
    val h = size.height + 4 * dp
    fun at(x: Float, y: Float) = Rect(Offset(x.coerceIn(area.left, max(area.left, area.right - w)), y.coerceIn(area.top, max(area.top, area.bottom - h))), Size(w, h))
    val under = p.y + 12 * dp
    val spots = buildList {
        if (under + h <= area.bottom) {
            add(at(p.x - w / 2, under))
            taken.forEach { add(at(it.left - w, under)) }
        }
        for (y in listOf(p.y - h / 2, area.bottom - h)) {
            add(at(p.x + 16 * dp, y))
            add(at(p.x - 16 * dp - w, y))
            taken.forEach { add(at(it.right, y)); add(at(it.left - w, y)) }
        }
    }.filterNot { it.contains(p) }
    fun over(r: Rect) = taken.sumOf { t -> r.intersect(t).let { if (it.width > 0 && it.height > 0) (it.width * it.height).toDouble() else 0.0 } }
    fun away(r: Rect) = (p - Offset(p.x.coerceIn(r.left, r.right), p.y.coerceIn(r.top, r.bottom))).getDistance()
    return spots.minWithOrNull(compareBy(::over, ::away)) ?: at(p.x + 16 * dp, p.y - h)
}

/** A camera stop: what it looks at, the half-width and half-height it must fit, and its turn and tilt. */
private class Stop(val x: Float, val y: Float, val z: Float, val halfW: Float, val halfH: Float, val yaw: Float, val pitch: Float)

// The heater, the tank, the burner's inside, and everything from further back (scene.js WIDE and NARROW)
private val Wide = arrayOf(
    Stop(0.62f, -0.12f, 0f, 4.25f, 1.75f, 0f, 0f), Stop(3.05f, -0.72f, 1.5f, 2.1f, 0.98f, 0.5f, 0.04f),
    Stop(-0.2f, -0.02f, 0f, 1.9f, 0.72f, 0.42f, 0.24f), Stop(0.62f, -0.12f, 0f, 6f, 2.6f, 0.5f, 0.12f),
)
private val Narrow = arrayOf(
    Stop(0f, 0f, 0f, 2.75f, 1.75f, -0.42f, 0f), Stop(3.2f, -0.72f, 1.5f, 1.2f, 0.98f, 0.5f, 0.04f),
    Stop(-0.2f, -0.02f, 0f, 1.18f, 0.8f, 0.42f, 0.26f), Stop(0f, 0f, 0f, 4f, 2.6f, 0.2f, 0.12f),
)

/** One frame's view: eye position, axes (x, y, z) and how it lands on a [w] x [h] window. */
class Camera(val eye: FloatArray, val axes: FloatArray, val fov: Float, val ox: Float, val oy: Float, private val w: Float, private val h: Float) {
    /** Window position (px, from the top left) of a point on the heater. */
    fun project(p: FloatArray): FloatArray {
        val d = FloatArray(3) { p[it] - eye[it] }
        val e = FloatArray(3) { a -> axes[a * 3] * d[0] + axes[a * 3 + 1] * d[1] + axes[a * 3 + 2] * d[2] }
        return floatArrayOf((e[0] / -e[2] / fov + ox) * h / 2 + w / 2, (1 - e[1] / -e[2] / fov - oy) * h / 2)
    }

    companion object {
        private const val DIST = 9f

        /**
         * The view for scroll position [at] (0..3, one stop per section), turned by [yaw] and [pitch], with the subject framed in the
         * free space from [left] to [right] and from [top] to the current section's entry of [bottoms]. [lift] is how far (px) the first
         * section has scrolled inside itself: the picture goes up with it.
         */
        fun frame(
            at: Float, yaw: Float, pitch: Float, left: Float, right: Float, top: Float, bottoms: FloatArray, w: Float, h: Float, narrow: Boolean, lift: Float = 0f,
        ): Camera {
            val stops = if (narrow) Narrow else Wide
            val i = floor(at).toInt().coerceIn(0, 2)
            val e = (at - i).coerceIn(0f, 1f)
            val k = e * e * (3 - 2 * e)
            fun mix(a: Float, b: Float) = a + (b - a) * k
            val p = stops[i]
            val q = stops[i + 1]
            val bottom = mix(bottoms[i], bottoms[i + 1])
            val mid = (top + bottom) / 2 - if (i == 0) lift * (1 - k) else 0f
            val room = max(h * 0.1f, bottom - top)
            val aspect = (right - left) / h
            fun fit(s: Stop) = max(s.halfW / aspect, s.halfH * h / room)
            val yw = yaw + mix(p.yaw, q.yaw)
            val pt = pitch + mix(p.pitch, q.pitch)
            val z = floatArrayOf(sin(yw) * cos(pt), sin(pt), cos(yw) * cos(pt))
            val x = floatArrayOf(cos(yw), 0f, -sin(yw))
            val y = floatArrayOf(z[1] * x[2] - z[2] * x[1], z[2] * x[0] - z[0] * x[2], z[0] * x[1] - z[1] * x[0])
            val eye = floatArrayOf(z[0] * DIST + mix(p.x, q.x), z[1] * DIST + mix(p.y, q.y), z[2] * DIST + mix(p.z, q.z))
            return Camera(eye, x + y + z, mix(fit(p), fit(q)) / DIST, (left + right - w) / h, 1 - mid / h * 2, w, h)
        }
    }
}

/**
 * How far through the sections a scroll of [scroll] px is: 0 at the first, 3 at the last. Section i starts at [tops] and holds the camera
 * for [extras] px more when it is taller than the screen.
 */
fun sectionAt(scroll: Float, tops: FloatArray, extras: FloatArray): Float {
    if (tops.last() <= 0f) return 0f
    for (i in tops.size - 1 downTo 0) {
        if (scroll < tops[i]) continue
        if (i == tops.size - 1) return i.toFloat()
        val from = tops[i] + extras[i]
        val gap = tops[i + 1] - from
        return if (scroll <= from || gap <= 0f) i.toFloat() else i + min(1f, (scroll - from) / gap)
    }
    return 0f
}

/**
 * Where a swipe ends: one swipe, one section (stages.js `next`). It began at scroll position [from] and let go at [now], moving at
 * [velocity] px/s; [slop] is how far counts as meant. A section taller than the screen ([view]) first shows the rest of itself, a screen at a time.
 */
fun stageStop(from: Float, now: Float, velocity: Float, tops: FloatArray, extras: FloatArray, slop: Float, view: Float): Float {
    var i = tops.size - 1
    while (i > 0 && tops[i] > from + slop) i--             // nearly there counts: the next swipe may come before the last has settled
    val end = tops[i] + extras[i]
    val start = if (from > end + 2f) end else tops[i]                      // it began between two sections: on from there
    if (now in start..end) return when {
        velocity > 200f || (velocity > -200f && now - from >= slop) -> if (end - from <= view * 1.1f) end else (from + view * 0.9f).coerceAtLeast(now)
        velocity < -200f || (velocity < 200f && from - now >= slop) -> if (from - start <= view * 1.1f) start else (from - view * 0.9f).coerceAtMost(now)
        else -> from.coerceIn(start, end)
    }
    if (now > end && end - from > slop) return end                         // the rest of it had not been seen yet
    if (now < start && from - start > slop) return start
    if (now > end) {
        val back = velocity < -200f || (now - end < slop && velocity < 200f)
        return if (back || i == tops.size - 1) end else tops[i + 1]
    }
    val back = velocity > 200f || (start - now < slop && velocity > -200f)
    if (back) return start
    while (i > 0 && tops[i - 1] + extras[i - 1] > start - slop) i--        // side by side, the last few can share a screen
    return if (i == 0) start else tops[i - 1] + extras[i - 1]
}

/**
 * Twelve blades. One that moves near half the gap in a frame looks as if it turns backwards, so a frame never turns the fan
 * further than 0.3 of a gap: at full speed that is a 30th of a second, and a late frame waits instead of jumping (scene.js).
 */
internal const val BLADE_GAP = (Math.PI / 6).toFloat()
internal fun fanTurn(dt: Float, speed: Float): Float = min(dt * speed * 4.7f, BLADE_GAP * 0.3f)

/** Where the air pattern has got to: added up, never time x speed, which throws it about when the speed changes (scene.js). */
internal const val AIR_ROUND = 64f
internal fun airMove(at: Float, dt: Float, speed: Float): Float = (at + dt * speed * 3.2f) % AIR_ROUND

private const val UNSAID = "Not reported"

/** It doesn't say what it is doing, so nothing is "off". */
private fun mute(s: HeaterState?) = s?.phase == "unknown"

/** What each label says (app.js `partWords`), keyed like [PARTS]. */
fun partWords(s: HeaterState?, p: Parts, unit: String = "C"): Map<String, String> = mapOf(
    "Fan" to partWord(s?.info?.get("Fan speed"), if (mute(s)) UNSAID else if (p.fan > 0) "Running" else "Off"),
    "Glow plug" to partWord(s?.info?.get("Glow plug"), if ((mute(s) || s?.phase == "self_test") && s?.glowOn == null) UNSAID else if (p.glow > 0.3f) "On" else "Off"),
    "Burner" to when {
        p.flame > 0.2f && s?.phase == "cleaning" -> "Cleaning"
        p.flame > 0.2f -> "Level ${s?.gear?.takeIf { it != 0 } ?: s?.setLevel?.takeIf { it != 0 } ?: "--"}"
        s?.phase == "ignition" -> "Lighting"
        mute(s) -> UNSAID
        else -> "Off"
    },
    "Exchanger" to (s?.exchangerTemp?.let { DialMath.formatTemp(it, unit) + "°" } ?: "--"),
    "Fuel pump" to partWord(s?.info?.get("Fuel pump"), if ((mute(s) || s?.phase == "ignition") && s?.pumpOn == null) UNSAID else if (p.pump > 0) "Running" else "Off"),
)
