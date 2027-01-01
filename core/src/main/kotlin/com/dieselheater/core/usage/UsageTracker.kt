package com.dieselheater.core.usage

import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.model.Timer
import com.dieselheater.core.model.heaterTank
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode

private const val MAX_GAP_S = 15.0
private const val MAX_UNSEEN_S = 24 * 3600.0     // a longer unseen stretch is not taken for the same burn
private const val SAVE_EVERY_S = 30.0
private const val CLEAR_PCT_H = 180.0     // soot cleared per hour at full power (an assumption, like all soot figures: no heater measures it)
private const val MIN_CALIBRATION_L = 1.0
private const val SOOT_DUE_PCT = 75.0
private const val PUMP_ML_DEFAULT = 22         // per 1000 strokes, the usual size
private const val OLD_LPH_MIN = 0.16           // the defaults up to 3.4.0-beta.11, too high
private const val OLD_LPH_MAX = 0.52

/**
 * The pump delivers a fixed volume per stroke, so the fuel changes the heat and the weight, not the litres.
 * Soot by fuel has never been measured in these heaters, so it is the same for all.
 */
data class FuelProfile(
    val id: String,
    val label: String,
    val densityKgL: Double,
    val mjL: Double,
)

val FUEL_PROFILES: Map<String, FuelProfile> = linkedMapOf(
    "diesel" to FuelProfile("diesel", "Standard Diesel", 0.835, 35.8),
    "red_diesel" to FuelProfile("red_diesel", "Red Diesel", 0.840, 35.8),
    "winter_diesel" to FuelProfile("winter_diesel", "Winter Diesel", 0.815, 35.0),
    "kerosene" to FuelProfile("kerosene", "Kerosene / Paraffin", 0.800, 35.3),
    "hvo" to FuelProfile("hvo", "HVO (Renewable)", 0.780, 34.4),
)

/** Python's `max(lo, min(hi, v))`, argument order included: a NaN `v` yields `hi` (comparisons are false). */
private fun clamp(v: Double, lo: Double, hi: Double): Double {
    val m = if (v < hi) v else hi
    return if (m > lo) m else lo
}

/** Python's `round(x, n)` (exact decimal value of the double, ties to even). */
private fun pyRound(x: Double, digits: Int): Double =
    if (x.isNaN() || x.isInfinite()) x else BigDecimal(x).setScale(digits, RoundingMode.HALF_EVEN).toDouble()

/** What the UI shows; field names match Python's `UsageTracker.snapshot()` dict. */
@Serializable
data class UsageSnapshot(
    @SerialName("session_run_s") val sessionRunS: Double,
    @SerialName("total_run_s") val totalRunS: Double,
    @SerialName("tank_l") val tankL: Double,
    @SerialName("fuel_left_l") val fuelLeftL: Double,
    @SerialName("fuel_pct") val fuelPct: Double,
    @SerialName("rate_lph") val rateLph: Double?,
    @SerialName("hours_left") val hoursLeft: Double?,
    @SerialName("lph_min") val lphMin: Double,
    @SerialName("lph_max") val lphMax: Double,
    val factor: Double,
    val low: Boolean,
    @SerialName("fuel_type") val fuelType: String = "diesel",
    @SerialName("fuel_weight_kg") val fuelWeightKg: Double = 0.0,
    @SerialName("tank_weight_kg") val tankWeightKg: Double = 0.0,
    @SerialName("soot_pct") val sootPct: Double = 0.0,
    @SerialName("soot_due") val sootDue: Boolean = false,
    /** False when the user turned the estimates off: the tank shows full and the burner clean. */
    val tracking: Boolean = true,
    /** Part of the heating time was not seen (app closed, out of range). */
    @SerialName("session_est") val sessionEst: Boolean = false,
    @SerialName("pump_factor") val pumpFactor: Double = 1.0,
    /** The heater's own pump speed gives the rate. */
    @SerialName("by_pump") val byPump: Boolean = false,
)

private val NUMBER = Regex("[0-9]+(?:\\.[0-9]+)?")
private val PUMP_ML = Regex("^([0-9]+) ml")
private fun numbers(text: String?): List<Double> = NUMBER.findAll(text.orEmpty()).map { it.value.toDouble() }.toList()

/**
 * L/h from the pump's speed and size as the heater reports them; 0 while it stands still, null if it doesn't say.
 * A Neo that hides the speed but sends its pump and fan ranges is judged by its fan: the two rise together.
 */
internal fun pumpRate(s: HeaterState): Double? {
    val hz = numbers(s.info["Fuel pump"]).firstOrNull() ?: run {
        val pump = numbers(s.info["Pump range"])
        val fan = numbers(s.info["Fan range"])
        val rpm = numbers(s.info["Fan speed"]).firstOrNull()
        if (pump.size != 2 || fan.size != 2 || rpm == null || fan[1] <= fan[0] || pump[1] <= 0) return null
        if (rpm == 0.0) 0.0 else pump[0] + (pump[1] - pump[0]) * clamp((rpm - fan[0]) / (fan[1] - fan[0]), 0.0, 1.0)
    }
    val size = PUMP_ML.find(s.info["Pump type"]?.ifEmpty { null } ?: s.info["Pump flow"].orEmpty())?.groupValues?.get(1)?.toIntOrNull()
    return hz * 3.6 * (size ?: PUMP_ML_DEFAULT) / 1000      // ml per 1000 strokes
}

/** Run-time tracking and fuel estimation (the heater has no fuel sensor). Port of `usage.py`. */
class UsageTracker(private val store: UsageStore?, val deviceKey: String, var lowPct: Double = 15.0) {
    companion object {
        // Measured on ordinary "5 kW" and "8 kW" heaters: 0.12 at level 1, 0.35 to 0.44 at the highest
        const val LPH_MIN_DEFAULT = 0.13 // L/h at level 1
        const val LPH_MAX_DEFAULT = 0.40 // L/h at level 10
    }

    var totalRunS = 0.0; private set
    /** This burn, or the last one while the heater is off. */
    var sessionRunS = 0.0; private set
    var sessionEst = false; private set
    private var burnOn = false                 // heating when last seen,
    private var burnAt: Double? = null         // and when that was (wall clock: it outlives the process)
    var tankL: Double? = null; private set
    var fuelLeftL: Double? = null; private set
    var lphMin = LPH_MIN_DEFAULT; private set
    var lphMax = LPH_MAX_DEFAULT; private set
    /** Learnt from refills, for the rates by level. */
    var factor = 1.0; private set
    /** The same, for the rate by pump speed. */
    var pumpFactor = 1.0; private set
    private var byPump = false
    var usedSinceRefill = 0.0; private set
    /** The part of it counted by pump speed. */
    private var pumpedSinceRefill = 0.0
    /** Fuel added without filling the tank. */
    var addedSinceRefill = 0.0; private set
    var fuelType = "diesel"; private set
    var sootPct = 0.0; private set
    var rateLph: Double? = null; private set
    /** The time last sent to the heater's clock (minutes), and when. */
    var clockSet: Pair<Int, Double>? = null; private set
    /** The timers last sent to a heater that can't report them. */
    var timers: List<Timer>? = null; private set
    /** False: no fuel or soot estimate; the saved one waits unchanged. */
    var tracking = true
    private var lastNow: Double? = null
    private var lastSave: Double? = null

    init { load() }

    // persistence ---------------------------------------------------------
    private fun readAll(): JsonObject = try {
        store?.read() ?: JsonObject(emptyMap())
    } catch (e: IOException) {
        JsonObject(emptyMap())
    }

    private fun load() {
        val rec = readAll()[deviceKey] as? JsonObject ?: return

        fun num(key: String): Double? {
            val p = rec[key] as? JsonPrimitive ?: return null
            if (p is JsonNull || p.isString || p.content == "true" || p.content == "false") return null
            val v = p.content.toDoubleOrNull() ?: return null
            return if (v.isFinite()) v else null
        }

        totalRunS = maxOf(0.0, num("total_run_s") ?: 0.0)
        val tank = num("tank_l")
        val fuel = num("fuel_left_l")
        if (tank != null) {
            val t = clamp(tank, 0.5, 200.0)
            tankL = t
            fuelLeftL = clamp(fuel ?: t, 0.0, t)
        }
        lphMin = clamp(num("lph_min") ?: LPH_MIN_DEFAULT, 0.05, 2.0)
        lphMax = clamp(num("lph_max") ?: LPH_MAX_DEFAULT, 0.05, 2.0)
        factor = clamp(num("factor") ?: 1.0, 0.5, 2.0)
        usedSinceRefill = maxOf(0.0, num("used_since_refill") ?: 0.0)
        addedSinceRefill = maxOf(0.0, num("added_since_refill") ?: 0.0)
        pumpFactor = clamp(num("pump_factor") ?: 1.0, 0.5, 2.0)
        pumpedSinceRefill = maxOf(0.0, num("pumped_since_refill") ?: 0.0)
        if ("pump_factor" !in rec && lphMin == OLD_LPH_MIN && lphMax == OLD_LPH_MAX && factor == 1.0) {
            usedSinceRefill *= LPH_MAX_DEFAULT / lphMax      // so the next refill is judged by the new rates
            lphMin = LPH_MIN_DEFAULT
            lphMax = LPH_MAX_DEFAULT
        }
        val ft = (rec["fuel_type"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        fuelType = if (ft != null && ft in FUEL_PROFILES) ft else "diesel"
        sootPct = clamp(num("soot_pct") ?: 0.0, 0.0, 100.0)
        (rec["burn"] as? JsonObject)?.let { b ->
            fun number(key: String) = (b[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.takeIf { it.isFinite() }
            fun flag(key: String) = (b[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()
            val run = number("run_s")
            val at = number("at")
            val on = flag("on")
            val est = flag("est")
            if (run != null && run >= 0 && at != null && on != null && est != null) {
                sessionRunS = run
                burnAt = at
                burnOn = on
                sessionEst = est
            }
        }
        val c = (rec["clock_set"] as? JsonArray)?.map { it as? JsonPrimitive }
        if (c != null && c.size == 2 && c.none { it == null || it.isString }) {
            val minutes = c[0]!!.content.toIntOrNull()?.takeIf { it in 0 until 1440 }
            val at = c[1]!!.content.toDoubleOrNull()?.takeIf { it.isFinite() }
            if (minutes != null && at != null) clockSet = minutes to at
        }
        timers = (rec["timers"] as? JsonArray)?.let { list ->       // checked by the protocol before use
            try { list.map { Json.decodeFromJsonElement(TimerRecord.serializer(), it).timer() } } catch (e: IllegalArgumentException) { null }
        }
    }

    fun save() {
        val st = store ?: return
        try {
            val data = LinkedHashMap(readAll())
            val rec = linkedMapOf<String, JsonElement>(
                "total_run_s" to JsonPrimitive(totalRunS),
                "tank_l" to (tankL?.let(::JsonPrimitive) ?: JsonNull),
                "fuel_left_l" to (fuelLeftL?.let(::JsonPrimitive) ?: JsonNull),
                "lph_min" to JsonPrimitive(lphMin),
                "lph_max" to JsonPrimitive(lphMax),
                "factor" to JsonPrimitive(factor),
                "used_since_refill" to JsonPrimitive(usedSinceRefill),
                "added_since_refill" to JsonPrimitive(addedSinceRefill),
                "pump_factor" to JsonPrimitive(pumpFactor),
                "pumped_since_refill" to JsonPrimitive(pumpedSinceRefill),
                "fuel_type" to JsonPrimitive(fuelType),
                "soot_pct" to JsonPrimitive(sootPct),
            )
            burnAt?.let { at ->
                rec["burn"] = JsonObject(linkedMapOf("run_s" to JsonPrimitive(sessionRunS), "at" to JsonPrimitive(at),
                    "on" to JsonPrimitive(burnOn), "est" to JsonPrimitive(sessionEst)))
            }
            clockSet?.let { (m, at) -> rec["clock_set"] = JsonArray(listOf(JsonPrimitive(m), JsonPrimitive(at))) }
            timers?.let { list -> rec["timers"] = JsonArray(list.map { Json.encodeToJsonElement(TimerRecord.serializer(), TimerRecord(it)) }) }
            data[deviceKey] = JsonObject(rec)
            st.write(JsonObject(data))
        } catch (e: IOException) {
            // like Python's OSError: usage tracking must never break the app
        }
    }

    // updates -------------------------------------------------------------
    private fun profile(): FuelProfile = FUEL_PROFILES[fuelType] ?: FUEL_PROFILES.getValue("diesel")

    private fun rateFor(level: Double): Double =
        (lphMin + (lphMax - lphMin) * (level - 1) / 9) * factor

    /**
     * [now] is a monotonic or wall clock reading in seconds (only differences matter). [top]: the heater's highest level;
     * some have fewer than ten, and theirs is full power too. [wall]: the time of day, when [now] is a monotonic clock
     * that starts again with the app.
     */
    fun update(s: HeaterState, now: Double, burnOffActive: Boolean = false, top: Int = 10, low: Int = 1, wall: Double = now) {
        var dt = lastNow?.let { now - it } ?: 0.0
        if (dt < 0 || dt > MAX_GAP_S) dt = 0.0
        lastNow = now

        if (tankL == null) {
            val t = heaterTank(s.settings)?.second ?: 5.0
            tankL = t
            fuelLeftL = t
        }

        val level = refreshRate(s, top, low)
        val pumped = (pumpRate(s) ?: 0.0) > 0

        val heating = s.phase == "running" && s.mode != "ventilation"
        val turned = s.phase != "unknown" && followBurn(heating, dt, wall)
        if (heating && dt > 0) {
            totalRunS += dt
            if (tracking) {
                use(dt, pumped)
                soot(level, dt, burnOffActive)
            }
        } else if (s.phase == "ignition" && dt > 0 && tracking && pumped) {
            use(dt, true)
        } else if (s.phase == "cleaning" && dt > 0 && tracking) {
            sootPct = clamp(sootPct - CLEAR_PCT_H * dt / 3600.0, 0.0, 100.0)
        }

        if (turned || lastSave == null || now - lastSave!! >= SAVE_EVERY_S) {
            lastSave = now
            save()
        }
    }

    /** Time this burn from ignition to stop, across closed apps and lost links. True when it began or ended. */
    private fun followBurn(heating: Boolean, dt: Double, at: Double): Boolean {
        val was = burnOn
        val away = burnAt?.takeIf { dt == 0.0 }?.let { at - it } ?: 0.0
        burnOn = heating
        burnAt = at
        if (heating && !was) {                 // a new burn; found already lit, its start is not known
            sessionRunS = dt
            sessionEst = dt == 0.0
        } else if (heating) {
            if (away > MAX_UNSEEN_S) sessionRunS = 0.0 else sessionRunS += dt + maxOf(0.0, away)
        }
        if (was && away !in 0.0..MAX_GAP_S) sessionEst = true       // nobody saw whether it burned all that time
        return heating != was
    }

    private fun use(dt: Double, pumped: Boolean) {
        val burned = rateLph!! * dt / 3600.0
        fuelLeftL = maxOf(0.0, fuelLeftL!! - burned)
        usedSinceRefill += burned
        if (pumped) pumpedSinceRefill += burned
    }

    private fun soot(level: Double, dt: Double, burnOffActive: Boolean) {
        val deltaSoot = when {
            burnOffActive || level >= 10 -> -CLEAR_PCT_H * dt / 3600.0      // the same flame, whoever asked for it
            level <= 4 -> 4.0 * dt / 3600.0
            level <= 7 -> 1.4 * dt / 3600.0
            else -> -2.5 * dt / 3600.0
        }
        sootPct = clamp(sootPct + deltaSoot, 0.0, 100.0)
    }

    // user actions --------------------------------------------------------
    private fun ensureTank() {
        if (tankL == null) {
            tankL = 5.0
            fuelLeftL = 5.0
        }
    }

    fun refill(litresAdded: Double? = null) {
        ensureTank()
        // Calibrate only from a real amount after a meaningful burn, and only move halfway
        // towards the measured value: refill amounts are rough, and a typo ("0") must not
        // double the estimate and make the tank run dry unannounced.
        if (litresAdded != null && litresAdded > 0 && usedSinceRefill >= MIN_CALIBRATION_L) {
            val added = minOf(litresAdded, tankL!!) + addedSinceRefill // can't add more than the tank holds
            // one refill (maybe mistyped) can move the estimate by at most 25 %
            val blended = clamp(1 + 0.5 * (added / usedSinceRefill - 1), 0.8, 1.25)
            if (pumpedSinceRefill >= usedSinceRefill / 2) pumpFactor = clamp(pumpFactor * blended, 0.5, 2.0)
            else factor = clamp(factor * blended, 0.5, 2.0)
        }
        fuelLeftL = tankL
        usedSinceRefill = 0.0
        addedSinceRefill = 0.0
        pumpedSinceRefill = 0.0
        save()
    }

    /** Some fuel, without filling the tank. */
    fun addFuel(litres: Double) {
        ensureTank()
        val added = clamp(litres, 0.0, tankL!!)
        fuelLeftL = minOf(tankL!!, fuelLeftL!! + added)
        addedSinceRefill += added
        save()
    }

    fun setTank(l: Double) {
        ensureTank()
        tankL = clamp(l, 0.5, 200.0)
        fuelLeftL = minOf(fuelLeftL!!, tankL!!)
        save()
    }

    fun setFuelLeft(l: Double) {
        ensureTank()
        fuelLeftL = clamp(l, 0.0, tankL!!)
        save()
    }

    fun setRates(min: Double, max: Double) {
        var lo = clamp(min, 0.05, 2.0)
        var hi = clamp(max, 0.05, 2.0)
        if (lo > hi) { val t = lo; lo = hi; hi = t }
        lphMin = lo
        lphMax = hi
        save()
    }

    /** Set the fuel rate, and return the level on the shared 1-10 scale. */
    fun refreshRate(s: HeaterState, top: Int = 10, low: Int = 1): Double {
        val level = levelOf(s, top, low)
        val pumped = pumpRate(s)
        byPump = pumped != null
        val lit = s.phase == "running" || s.phase == "ignition"
        rateLph = if (pumped != null && pumped > 0 && lit) pumped * pumpFactor else rateFor(level)
        return level
    }

    /**
     * The level burning, on a scale of 1 to 10. Most heaters don't say it in temperature mode: the distance to the set
     * temperature tells more than the last level chosen by hand.
     */
    private fun levelOf(s: HeaterState, top: Int, low: Int): Double {
        val most = maxOf(low, top)
        val gear = s.gear?.takeIf { it != 0 }
        val raw = when {
            gear != null -> gear
            s.mode == "boost" -> most
            s.mode == "temperature" || s.mode == "start_stop" -> {
                val want = s.setTemp
                val have = s.cabinTemp
                if (want != null && have != null) return clamp(2 + (want - have) * 1.5, 1.0, 10.0)
                (low + most) / 2
            }
            else -> s.setLevel?.takeIf { it != 0 } ?: 5
        }
        return 1 + (raw.coerceIn(low, most) - low) * 9.0 / maxOf(1, most - low)
    }

    fun resetTotal() {
        totalRunS = 0.0
        save()
    }

    fun setFuelType(type: String) {
        if (type in FUEL_PROFILES && fuelType != type) {
            fuelType = type
            save()
        }
    }

    fun setClock(set: Pair<Int, Double>?) {
        if (set != clockSet) {
            clockSet = set
            save()
        }
    }

    fun setTimers(list: List<Timer>?) {
        if (!list.isNullOrEmpty() && list != timers) {
            timers = list
            save()
        }
    }

    fun resetSoot() {
        sootPct = 0.0
        save()
    }

    fun snapshot(): UsageSnapshot {
        val tank = tankL ?: 5.0
        val fuel = if (tracking) fuelLeftL ?: tank else tank
        val pct = if (!tracking) 100.0 else if (tank > 0) pyRound(clamp(fuel / tank * 100.0, 0.0, 100.0), 1) else 0.0
        val rate = if (tracking) rateLph else null
        val prof = profile()
        val soot = if (tracking) pyRound(sootPct, 1) else 0.0
        return UsageSnapshot(
            sessionRunS = sessionRunS,
            totalRunS = totalRunS,
            tankL = tank,
            fuelLeftL = fuel,
            fuelPct = pct,
            rateLph = rate?.let { pyRound(it, 3) },
            hoursLeft = if (rate != null && rate != 0.0) pyRound(fuel / rate, 2) else null,
            lphMin = lphMin,
            lphMax = lphMax,
            factor = factor,
            low = tracking && pct <= lowPct,
            fuelType = fuelType,
            fuelWeightKg = pyRound(fuel * prof.densityKgL, 2),
            tankWeightKg = pyRound(tank * prof.densityKgL, 2),
            sootPct = soot,
            sootDue = soot >= SOOT_DUE_PCT,
            tracking = tracking,
            sessionEst = sessionEst,
            pumpFactor = pumpFactor,
            byPump = byPump,
        )
    }
}

/** A saved timer, as the Windows app writes it. */
@kotlinx.serialization.Serializable
private data class TimerRecord(val enabled: Boolean = false, val on: Int = 0, val off: Int = 0, val repeat: Boolean = true) {
    constructor(t: Timer) : this(t.enabled, t.on, t.off, t.repeat)
    fun timer() = Timer(enabled = enabled, on = on, off = off, repeat = repeat)
}
