package com.dieselheater.core.programs

import com.dieselheater.core.config.MapConfigView
import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.programs.Action.Level
import com.dieselheater.core.programs.Action.Power
import com.dieselheater.core.programs.Action.Temp
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Port of tests/test_programs.py (31 tests) plus the EngineState persistence test. */

private const val T0 = 1_000_000.0

private fun st(
    phase: String = "running", mode: String? = "level", level: Int? = 5, temp: Double? = null,
    power: Boolean? = null, case: Double? = 150.0, cabin: Double? = 18.0,
): HeaterState {
    val on = power ?: (phase in listOf("self_test", "ignition", "running", "ventilation"))
    return HeaterState(powerOn = on, phase = phase, mode = mode, setLevel = level, setTemp = temp,
        caseTemp = case, cabinTemp = cabin)
}

private fun engine(burnOffMinutes: Int = 10, burnOffOnStart: Boolean = false, burnOffOnStop: Boolean = false): ProgramEngine {
    val cfg = MapConfigView(mapOf(
        "burn_off_minutes" to burnOffMinutes,
        "burn_off_on_start" to burnOffOnStart,
        "burn_off_on_stop" to burnOffOnStop,
    ))
    return ProgramEngine { cfg }
}

private val none = emptyList<Action>()

class ProgramEngineTest {
    @Test
    fun restricted_heater_skips_both_automatic_burns_but_stops() {
        val e = engine(burnOffOnStart = true, burnOffOnStop = true)
        val s = st(mode = "temperature", temp = 22.0)
        assertEquals(none, e.tick(st(phase = "standby"), T0))
        assertEquals(none, e.tick(s, T0 + 1, allowBurn = false))
        assertEquals(none, e.tick(s, T0 + 2, allowBurn = true))
        assertEquals(listOf(Power(false)), e.requestStop(s, T0 + 3, skipBurnOff = true))
    }

    @Test
    fun `test_turbo_goes_to_max_and_restores_thermostat`() {
        val e = engine()
        val s = st(mode = "temperature", temp = 22.0)
        assertEquals(listOf(Level(10)), e.startTurbo(s, T0, minutes = 15.0))
        assertEquals(none, e.tick(st(level = 10), T0 + 899))
        assertEquals(listOf(Temp(22.0)), e.tick(st(level = 10), T0 + 900))
        assertNull(e.status(st(), T0 + 901).program)
    }

    @Test
    fun `test_turbo_from_off_starts_heater_and_counts_from_running`() {
        val e = engine()
        assertEquals(listOf(Level(10), Power(true)), e.startTurbo(st(phase = "standby", level = 4), T0, minutes = 30.0))
        assertEquals(none, e.tick(st(phase = "ignition", level = 10), T0 + 60))
        assertEquals(1800.0, e.status(st(phase = "ignition"), T0 + 60).remainingS)
        assertEquals(none, e.tick(st(level = 10), T0 + 120))                       // timer starts now
        assertEquals(none, e.tick(st(level = 10), T0 + 120 + 1799))
        assertEquals(listOf(Level(4)), e.tick(st(level = 10), T0 + 120 + 1800))
    }

    @Test
    fun `test_turbo_until_changed_has_no_end`() {
        val e = engine()
        e.startTurbo(st(), T0, minutes = null)
        assertEquals(none, e.tick(st(level = 10), T0 + 10_000))
        assertNull(e.status(st(), T0 + 10_000).remainingS)
    }

    @Test
    fun `test_burn_off_now_when_off_stops_afterwards`() {
        val e = engine()
        assertEquals(listOf(Level(10), Power(true)), e.startBurnOff(st(phase = "standby"), T0))
        e.tick(st(level = 10), T0 + 100)
        assertEquals(listOf(Level(5), Power(false)), e.tick(st(level = 10), T0 + 100 + 600))   // restore first, then stop
    }

    @Test
    fun `test_burn_off_on_start_runs_once_per_heating_cycle`() {
        val e = engine(burnOffOnStart = true)
        assertEquals(none, e.tick(st(phase = "standby"), T0))
        assertEquals(none, e.tick(st(phase = "ignition"), T0 + 30))
        assertEquals(listOf(Level(10)), e.tick(st(level = 5), T0 + 90))
        assertEquals("start", e.status(st(), T0 + 91).reason)
        assertEquals(listOf(Level(5)), e.tick(st(level = 10), T0 + 90 + 600))
        assertEquals(none, e.tick(st(level = 5), T0 + 700))                         // not again this cycle
        e.tick(st(phase = "cooldown", power = false), T0 + 800)
        e.tick(st(phase = "standby", power = false), T0 + 900)
        assertEquals(listOf(Level(10)), e.tick(st(level = 5), T0 + 1000))           // next start: again
    }

    @Test
    fun `test_stop_runs_burn_off_first_when_enabled`() {
        val e = engine(burnOffOnStop = true, burnOffMinutes = 5)
        assertEquals(listOf(Level(10)), e.requestStop(st(level = 3), T0))
        assertEquals("shutdown", e.status(st(), T0).program)
        assertEquals(none, e.tick(st(level = 10), T0 + 299))
        assertEquals(listOf(Level(3), Power(false)), e.tick(st(level = 10), T0 + 300))
    }

    @Test
    fun `test_second_stop_during_shutdown_stops_now`() {
        val e = engine(burnOffOnStop = true)
        e.requestStop(st(), T0)
        assertEquals(listOf(Level(5), Power(false)), e.requestStop(st(level = 10), T0 + 20))   // not a restarted burn-off
        assertNull(e.status(st(), T0 + 21).program)
    }

    @Test
    fun `test_stop_now_skips_burn_off`() {
        val e = engine(burnOffOnStop = true)
        assertEquals(listOf(Power(false)), e.requestStop(st(), T0, skipBurnOff = true))
        val e2 = engine(burnOffOnStop = true)
        e2.requestStop(st(), T0)
        assertEquals(listOf(Level(5), Power(false)), e2.cancel(st(level = 10), T0 + 10))   // restores, then stops
    }

    @Test
    fun `test_plain_stop_when_burn_off_disabled_or_not_heating`() {
        assertEquals(listOf(Power(false)), engine().requestStop(st(), T0))
        assertEquals(listOf(Power(false)), engine(burnOffOnStop = true).requestStop(st(phase = "ignition"), T0))
    }

    @Test
    fun `test_emergency_cancels_everything_and_retries_until_off`() {
        val e = engine()
        e.startTurbo(st(), T0, minutes = 30.0)
        assertEquals(listOf(Power(false)), e.emergencyStop(T0))
        assertNull(e.status(st(), T0).program)
        assertEquals(none, e.tick(st(level = 10), T0 + 0.5))
        assertEquals(listOf(Power(false)), e.tick(st(level = 10), T0 + 1.1))
        assertEquals("sending", e.status(st(), T0 + 1.2).emergency)
        assertEquals(none, e.tick(st(phase = "cooldown", power = false), T0 + 2))
        assertEquals("sending", e.status(st(phase = "cooldown", power = false), T0 + 3).emergency)   // still watching
        assertEquals(none, e.tick(st(phase = "cooldown", power = false), T0 + 9))
        assertEquals("confirmed", e.status(st(phase = "cooldown", power = false), T0 + 9).emergency)
    }

    @Test
    fun `test_emergency_gives_up_after_ten_attempts`() {
        val e = engine()
        e.emergencyStop(T0)
        val sent = (1 until 30).sumOf { i -> e.tick(st(), T0 + i * 1.1).size }
        assertEquals(9, sent)                                                     // 10 attempts in total
        assertEquals("failed", e.status(st(), T0 + 40).emergency)
    }

    @Test
    fun `test_heater_stopped_elsewhere_drops_restore_programs`() {
        val e = engine()
        e.startTurbo(st(), T0, minutes = 30.0)
        assertEquals(none, e.tick(st(phase = "cooldown", power = false), T0 + 60))
        assertNull(e.status(st(), T0 + 61).program)
    }

    @Test
    fun `test_user_override_cancels_program`() {
        val e = engine()
        e.startBurnOff(st(), T0)
        e.userOverride()
        assertNull(e.status(st(), T0).program)
        assertEquals(none, e.tick(st(level = 10), T0 + 10_000))
    }

    @Test
    fun `test_new_program_keeps_the_original_setting_to_restore`() {
        val e = engine()
        e.startBurnOff(st(level = 3), T0)
        e.startTurbo(st(level = 10), T0 + 5, minutes = 15.0)                     // 10 is the burn-off's level
        assertEquals(listOf(Level(3)), e.tick(st(level = 10), T0 + 5 + 900))
    }

    @Test
    fun `test_on_exit_finishes_programs_safely`() {
        val e = engine(burnOffOnStop = true)
        e.requestStop(st(), T0)
        assertEquals(listOf(Level(5), Power(false)), e.onExit(st(level = 10), T0 + 5))
        val e2 = engine()
        e2.startTurbo(st(mode = "temperature", temp = 21.0), T0, minutes = 30.0)
        assertEquals(listOf(Temp(21.0)), e2.onExit(st(level = 10), T0 + 5))
        assertEquals(none, engine().onExit(st(), T0))
    }

    @Test
    fun `test_cooldown_progress_from_heat_exchanger`() {
        val e = engine()
        e.tick(st(phase = "cooldown", power = false, case = 200.0, cabin = 20.0), T0)
        assertEquals(0.0, e.status(st(phase = "cooldown", power = false, case = 200.0, cabin = 20.0), T0).cooldown)
        val s = st(phase = "cooldown", power = false, case = 120.0, cabin = 20.0)
        e.tick(s, T0 + 60)
        assertEquals(0.5, e.status(s, T0 + 60).cooldown)                          // 200 -> 40 target
        assertNull(e.status(st(phase = "standby", power = false), T0 + 600).cooldown)
    }

    @Test
    fun `test_busy_while_programme_or_emergency_runs`() {
        val e = engine()
        assertFalse(e.busy())
        e.startTurbo(st(), T0, minutes = 15.0)
        assertTrue(e.busy())
        e.emergencyStop(T0 + 1)
        assertTrue(e.busy())
    }

    @Test
    fun `test_stop_during_turbo_keeps_the_original_setting`() {
        val e = engine()
        e.startTurbo(st(mode = "temperature", temp = 21.0), T0, minutes = 30.0)
        assertEquals(listOf(Temp(21.0), Power(false)), e.requestStop(st(level = 10), T0 + 60))
        val e2 = engine(burnOffOnStop = true, burnOffMinutes = 5)
        e2.startTurbo(st(mode = "temperature", temp = 21.0), T0, minutes = 30.0)
        assertEquals(listOf(Level(10)), e2.requestStop(st(level = 10), T0 + 60))
        assertEquals(listOf(Temp(21.0), Power(false)), e2.tick(st(level = 10), T0 + 60 + 300))
    }

    @Test
    fun `test_no_burn_off_when_connecting_to_a_running_heater`() {
        val e = engine(burnOffOnStart = true)
        assertEquals(none, e.tick(st(), T0))                      // first status ever: already running
        assertEquals(none, e.tick(st(), T0 + 1))
    }

    @Test
    fun `test_no_auto_burn_off_after_an_emergency`() {
        val e = engine(burnOffOnStart = true)
        e.tick(st(phase = "standby"), T0)
        e.tick(st(phase = "ignition"), T0 + 1)
        e.emergencyStop(T0 + 2)
        val sent = mutableListOf<Action>()
        for (i in 3 until 40) {                                   // heater ignores the stops and reaches running
            sent += e.tick(st(), T0 + i * 1.1)
        }
        assertFalse(Level(10) in sent)
    }

    @Test
    fun `test_emergency_watches_for_a_start_already_in_flight`() {
        val e = engine()
        e.emergencyStop(T0)                                       // pressed right after Start; heater still says off
        assertEquals(none, e.tick(st(phase = "standby"), T0 + 1.2))
        assertEquals("sending", e.status(st(phase = "standby"), T0 + 2).emergency)
        assertEquals(listOf(Power(false)), e.tick(st(phase = "self_test"), T0 + 4))   // the start landed: stop it
    }

    @Test
    fun `test_programme_whose_start_never_happens_is_dropped`() {
        val e = engine()
        e.startBurnOff(st(phase = "standby"), T0)
        assertEquals(none, e.tick(st(phase = "standby"), T0 + 200))
        assertNull(e.status(st(phase = "standby"), T0 + 200).program)
        assertFalse(e.busy())
    }

    @Test
    fun `test_stop_at_programme_end_is_retried_until_the_heater_stops`() {
        val e = engine(burnOffOnStop = true, burnOffMinutes = 5)
        e.requestStop(st(level = 3), T0)
        assertEquals(listOf(Level(3), Power(false)), e.tick(st(level = 10), T0 + 300))
        assertEquals(none, e.tick(st(level = 3), T0 + 303))
        assertEquals(listOf(Power(false)), e.tick(st(level = 3), T0 + 306))          // still burning: again
        assertEquals("stop", e.status(st(level = 3), T0 + 306).finishing)
        assertEquals(none, e.tick(st(phase = "cooldown", power = false), T0 + 312))
        assertNull(e.status(st(phase = "cooldown", power = false), T0 + 312).finishing)
    }

    @Test
    fun `test_restore_at_programme_end_is_retried_and_can_fail_visibly`() {
        val e = engine()
        e.startTurbo(st(mode = "temperature", temp = 22.0), T0, minutes = 15.0)
        assertEquals(listOf(Temp(22.0)), e.tick(st(level = 10), T0 + 900))
        val sent = mutableListOf<Action>()
        for (i in 1 until 40) {
            sent += e.tick(st(level = 10), T0 + 900 + i * 5.1)                    // heater never changes back
        }
        assertEquals(4, sent.count { it == Temp(22.0) })                          // 5 attempts in total
        assertEquals("failed", e.status(st(level = 10), T0 + 1200).finishing)
    }

    @Test
    fun `test_restore_counts_as_done_when_the_heater_matches`() {
        val e = engine()
        e.startTurbo(st(mode = "temperature", temp = 22.0), T0, minutes = 15.0)
        e.tick(st(level = 10), T0 + 900)
        assertEquals(none, e.tick(st(mode = "temperature", temp = 22.0), T0 + 906))
        assertNull(e.status(st(mode = "temperature", temp = 22.0), T0 + 906).finishing)
    }

    @Test
    fun `test_no_full_power_programmes_during_fan_only_or_cooldown`() {
        for (phase in listOf("ventilation", "cooldown")) {
            assertThrows<IllegalArgumentException> { engine().startTurbo(st(phase = phase), T0, minutes = 15.0) }
            assertThrows<IllegalArgumentException> { engine().startBurnOff(st(phase = phase), T0) }
        }
    }

    // ---- third review ------------------------------------------------------------
    @Test
    fun `test_on_exit_retries_a_restore_after_wake`() {
        val e = engine()
        e.startTurbo(st(mode = "temperature", temp = 21.0), T0, minutes = 30.0)
        assertEquals(listOf(Temp(21.0)), e.onExit(st(level = 10), T0 + 5))
        assertEquals("restore", e.status(st(level = 10), T0 + 6).finishing)    // re-sent after wake if lost
    }

    @Test
    fun `test_on_exit_with_a_start_in_flight_cancels_the_start`() {
        val e = engine()
        e.startTurbo(st(phase = "standby", level = 4), T0, minutes = 30.0)
        assertEquals(listOf(Level(4), Power(false)), e.onExit(st(phase = "standby", level = 4), T0 + 1))
    }

    @Test
    fun `test_new_programme_uses_the_restore_still_pending`() {
        val e = engine()
        e.startTurbo(st(mode = "temperature", temp = 22.0), T0, minutes = 15.0)
        e.tick(st(level = 10), T0 + 900)                                        // turbo ended: restore sent
        e.startTurbo(st(level = 10), T0 + 901, minutes = 15.0)                  // pressed again before it landed
        assertEquals(listOf(Temp(22.0)), e.tick(st(level = 10), T0 + 901 + 900))
        val e2 = engine()
        e2.startTurbo(st(mode = "temperature", temp = 22.0), T0, minutes = 15.0)
        e2.tick(st(level = 10), T0 + 900)
        assertEquals(listOf(Temp(22.0), Power(false)), e2.requestStop(st(level = 10), T0 + 901))
    }

    @Test
    fun `test_turbo_after_a_burn_off_from_off_still_stops_afterwards`() {
        val e = engine()
        e.startBurnOff(st(phase = "standby", level = 5), T0)
        e.tick(st(level = 10), T0 + 60)
        e.startTurbo(st(level = 10), T0 + 70, minutes = 15.0)
        assertEquals(listOf(Level(5), Power(false)), e.tick(st(level = 10), T0 + 70 + 900))
    }

    @Test
    fun `test_no_turbo_during_a_shutdown`() {
        val e = engine(burnOffOnStop = true)
        e.requestStop(st(), T0)
        assertThrows<IllegalArgumentException> { e.startTurbo(st(level = 10), T0 + 5, minutes = 15.0) }
    }

    // ---- Android additions ----------------------------------------------------------

    @Test
    fun `cooldown_progress_rounds_like_python`() {
        // expected values computed by heater_app/programs.py: round(x, 2) of the exact binary value, half to even
        fun progress(from: Double, now: Double, cabin: Double?): Double? {
            val e = engine()
            e.tick(st(phase = "cooldown", power = false, case = from, cabin = cabin), 0.0)
            val s = st(phase = "cooldown", power = false, case = now, cabin = cabin)
            e.tick(s, 1.0)
            return e.status(s, 1.0).cooldown
        }
        assertEquals(0.12, progress(200.0, 180.0, 20.0))    // 0.125 exactly: tie, to even
        assertEquals(0.68, progress(200.0, 92.0, 20.0))     // 0.675 is stored just above
        assertEquals(0.03, progress(200.0, 196.0, 20.0))    // 0.025 is stored just above
        assertEquals(0.47, progress(200.0, 124.0, 20.0))    // 0.475 is stored just below
        assertEquals(0.0, progress(200.0, 260.0, 20.0))     // hotter than at the start: max(0.0, ...)
        assertEquals(1.0, progress(200.0, 10.0, 20.0))      // below target: min(1.0, ...)
        assertEquals(1.0, progress(30.0, 25.0, null))       // started below the 40 floor: done
        assertEquals(0.5, progress(41.0, 40.5, null))       // no cabin reading: 20 assumed, floor 40
        assertEquals(0.01, progress(200.0, 199.2, 20.0))
        assertEquals(0.07, progress(200.0, 188.4, 20.0))
    }

    // ---- Android: the engine state survives the app being killed (Task 11 persists it) ----

    /**
     * Saves [a] mid-programme, sends it through JSON text into a fresh engine, then drives both with
     * [script] and requires identical actions, status, busy and emergency flags at every step.
     * Returns the restored engine's actions per step so callers can also check what it actually did.
     */
    private fun resumeIdentically(a: ProgramEngine, script: List<Pair<HeaterState, Double>>,
                                  make: () -> ProgramEngine = { engine() }): List<List<Action>> {
        val saved = a.saveState()
        val text = Json.encodeToString(saved)
        val decoded = Json.decodeFromString<EngineState>(text)
        assertEquals(saved, decoded, "EngineState changed in a JSON round trip: $text")
        assertEquals(text, Json.encodeToString(decoded), "JSON text is not stable")
        val b = make()
        b.loadState(decoded)
        assertEquals(saved, b.saveState())
        return script.mapIndexed { i, (s, now) ->
            val outA = a.tick(s, now)
            val outB = b.tick(s, now)
            assertEquals(outA, outB, "step $i actions")
            assertEquals(a.status(s, now), b.status(s, now), "step $i status")
            assertEquals(a.busy(), b.busy(), "step $i busy")
            assertEquals(a.emergencyActive(), b.emergencyActive(), "step $i emergency_active")
            assertEquals(a.saveState(), b.saveState(), "step $i state")
            outB
        }
    }

    @Test
    fun `engine_state_round_trips_through_json`() {
        // mid-turbo, started from off, restore is a thermostat target with a fractional value
        val e = engine()
        e.startTurbo(st(phase = "standby", mode = "temperature", temp = 21.5), T0, minutes = 30.0)
        e.tick(st(phase = "ignition", level = 10), T0 + 30)
        e.tick(st(level = 10), T0 + 60.25)                                      // running: timer started
        assertEquals("turbo", e.saveState().active?.kind)
        val out = resumeIdentically(e, listOf(
            st(level = 10) to T0 + 600,
            st(level = 10) to T0 + 60.25 + 1800,                                // turbo ends: restore
            st(level = 10) to T0 + 60.25 + 1806,                                // not taken: re-sent
            st(mode = "temperature", temp = 21.5) to T0 + 60.25 + 1812,         // matches: done
        ))
        assertEquals(listOf(none, listOf(Temp(21.5)), listOf(Temp(21.5)), none), out)

        // a restore still owed (finishing record carrying an action)
        val f = engine()
        f.startTurbo(st(mode = "level", level = 3), T0, minutes = 15.0)
        f.tick(st(level = 10), T0 + 900)
        assertEquals("restore", f.status(st(level = 10), T0 + 900).finishing)
        assertEquals(listOf(listOf(Level(3)), none), resumeIdentically(f, listOf(
            st(level = 10) to T0 + 906,
            st(level = 3) to T0 + 907,
        )))

        // an emergency still being sent, with the auto burn-off flags set
        val g = engine(burnOffOnStart = true)
        g.tick(st(phase = "standby"), T0)
        g.emergencyStop(T0 + 1)
        assertTrue(g.emergencyActive())
        assertEquals(listOf(listOf(Power(false)), none, none), resumeIdentically(g, listOf(
            st() to T0 + 2.5,
            st(phase = "cooldown", power = false, case = 180.0) to T0 + 3,
            st(phase = "cooldown", power = false, case = 170.0) to T0 + 10,
        ), make = { engine(burnOffOnStart = true) }))

        // cooling down: the cool-down start temperature is part of the state
        val h = engine()
        h.tick(st(phase = "cooldown", power = false, case = 200.0, cabin = 20.0), T0)
        assertEquals(200.0, h.saveState().coolFrom)
        resumeIdentically(h, listOf(st(phase = "cooldown", power = false, case = 120.0, cabin = 20.0) to T0 + 60))
        assertEquals(0.5, h.status(st(phase = "cooldown", power = false, case = 120.0, cabin = 20.0), T0 + 60).cooldown)
    }
}
