package com.dieselheater.core.controller

import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.model.Mono
import com.dieselheater.core.programs.Action
import com.dieselheater.core.programs.EmergencyRecord
import com.dieselheater.core.programs.EngineState
import com.dieselheater.core.programs.FinishRecord
import com.dieselheater.core.programs.Program
import com.dieselheater.core.programs.ProgramEngine
import com.dieselheater.core.protocols.build
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** A running programme survives Android stopping the app: saved on every change, resumed in a new process. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProgramResumeTest {
    private val outOfRange = TransportException(TransportException.Kind.FAILED, "out of range")
    private val cfg = mapOf("poll_interval_s" to 1.0, "reconnect_min_s" to 2.0)

    private fun HeaterController.snap() = snapshot.value

    private suspend fun TestScope.until(from: Long, ms: Long) {
        val left = from + ms - testScheduler.currentTime
        if (left > 0) delay(left)
    }

    /** Android stops the process: nothing it does from now on reaches the heater or the programme file. */
    private suspend fun kill(c: HeaterController, t: FakeTransport, store: MemoryProgramStore) {
        store.frozen = true
        t.failWrites = true
        t.silent = true
        c.shutdown()
        store.frozen = false
    }

    private suspend fun TestScope.connectedWithStore(r: Rig, store: MemoryProgramStore): Pair<HeaterController, FakeTransport> {
        val t = r.fake()
        val c = r.controller({ t }, cfg, programStore = store)
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        return c to t
    }

    private fun turboState(now: Double): EngineState {
        val e = ProgramEngine { configOf(CFG) }
        e.startTurbo(HeaterState(powerOn = true, phase = "running", mode = "level", setLevel = 8), now, 15.0)
        return e.saveState()
    }

    /** A turbo saved [ageS] seconds ago by this same clock. */
    private fun savedTurbo(r: Rig, ageS: Double, version: Int = SavedProgramme.VERSION): SavedProgramme {
        val mono = r.mono.now() - ageS
        return SavedProgramme(version, ADDR, "BYD-1", r.wall() - ageS, mono, turboState(mono))
    }

    @Test
    fun `killed_mid_turbo_resumes_and_ends`() = ctest { r ->
        val store = MemoryProgramStore()
        val (a, ta) = connectedWithStore(r, store)
        val t0 = testScheduler.currentTime
        assertTrue(a.turbo(15.0).ok)
        assertEquals("turbo", store.saved?.engine?.active?.kind)           // saved as soon as it starts
        assertEquals(ADDR, store.saved!!.address)
        until(t0, 5 * 60_000L)
        kill(a, ta, store)                                                  // the phone stops the app mid-turbo
        assertEquals("turbo", store.saved!!.engine.active!!.kind)

        until(t0, 6 * 60_000L)
        val b = r.fake()
        b.failConnect = outOfRange                                          // and the heater is out of range when it restarts
        val cb = r.controller({ b }, cfg, programStore = store)
        assertTrue(cb.resumeSaved())
        assertEquals("The phone stopped the app — resumed turbo", cb.snap().notice)
        assertTrue(waitFor { cb.snap().link == "reconnecting" })
        until(t0, 20 * 60_000L)                                             // the turbo should have ended at 15 min
        assertEquals("turbo", store.saved?.engine?.active?.kind)            // still owed, still saved
        assertEquals(0, b.count(build(4, 8)))

        b.failConnect = null                                                // back in range
        assertTrue(waitFor(30.0) { b.count(build(4, 8)) == 1 }, "the restore goes out on return")
        delay(30_000)
        assertEquals(1, b.count(build(4, 8)))                               // exactly once: the heater matches it
        assertFalse(b.wrote(build(4, 10)))
        assertEquals("connected", cb.snap().link)
        assertNull(cb.snap().program!!.program)
        assertNull(cb.snap().program!!.finishing)
        assertNull(store.saved)                                             // nothing left to resume
    }

    @Test
    fun `stale_saved_programme_is_discarded_with_notice`() = ctest { r ->
        val store = MemoryProgramStore(savedTurbo(r, ageS = 13 * 3600.0))
        val t = r.fake()
        val c = r.controller({ t }, cfg, programStore = store)
        assertFalse(c.resumeSaved())
        assertEquals(STALE_PROGRAMME_NOTICE, c.snap().notice)
        assertNull(store.saved)
        delay(5_000)
        assertEquals(0, t.connects)                                         // nothing reconnects
        assertEquals("idle", c.snap().link)

        // just under 12 hours is still resumed (and its long-overdue turbo ends at once)
        val store2 = MemoryProgramStore(savedTurbo(r, ageS = 11.5 * 3600))
        val t2 = r.fake()
        val c2 = r.controller({ t2 }, cfg, programStore = store2)
        assertTrue(c2.resumeSaved())
        assertTrue(waitFor(10.0) { t2.count(build(4, 8)) == 1 })
    }

    @Test
    fun `programme_saved_by_another_version_is_discarded_with_notice`() = ctest { r ->
        val store = MemoryProgramStore(savedTurbo(r, ageS = 60.0, version = SavedProgramme.VERSION + 1))
        val t = r.fake()
        val c = r.controller({ t }, cfg, programStore = store)
        assertFalse(c.resumeSaved())
        assertEquals(UNKNOWN_PROGRAMME_NOTICE, c.snap().notice)
        assertNull(store.saved)
        delay(5_000)
        assertEquals(0, t.connects)
    }

    @Test
    fun `resumed_turbo_ends_on_wall_time_not_process_time`() = ctest { r ->
        val store = MemoryProgramStore()
        val (a, ta) = connectedWithStore(r, store)
        val t0 = testScheduler.currentTime
        assertTrue(a.turbo(15.0).ok)
        until(t0, 60_000L)
        kill(a, ta, store)
        until(t0, 20 * 60_000L)                                             // the app stays dead past the turbo's end
        val b0 = testScheduler.currentTime
        val newProcess = Mono { 10.0 + (testScheduler.currentTime - b0) / 1000.0 }   // its clock starts near zero
        val b = r.fake()
        val cb = r.controller({ b }, cfg, programStore = store, mono = newProcess)
        assertTrue(cb.resumeSaved())
        // 19 minutes of wall time passed while the app was dead: the turbo is overdue, not 14 minutes from now
        assertTrue(waitFor(10.0) { b.count(build(4, 8)) == 1 }, "the overdue turbo ends at once")
        assertFalse(b.wrote(build(4, 10)))
        assertNull(cb.snap().program!!.program)
    }

    @Test
    fun `killed_during_exit_wait_finishes_the_exit_after_restart`() = ctest { r ->
        val store = MemoryProgramStore()
        val (a, ta) = connectedWithStore(r, store)
        val t0 = testScheduler.currentTime
        assertTrue(a.turbo(0.0).ok)
        until(t0, 5 * 60_000L)
        ta.failConnect = outOfRange
        ta.onDisconnect!!()
        assertTrue(waitFor { a.snap().link == "reconnecting" })
        assertEquals(ExitOutcome.WAITING_FOR_HEATER, a.exit())             // swiped away while out of range
        assertEquals(true, store.saved?.exitRequested)
        kill(a, ta, store)                                                  // and then Android stops the app

        val b = r.fake()
        b.failConnect = outOfRange
        val cb = r.controller({ b }, cfg, programStore = store)
        assertTrue(cb.resumeSaved())
        assertTrue(cb.snap().exitPending)                                   // still leaving
        assertTrue(waitFor { cb.snap().link == "reconnecting" })
        assertEquals(true, store.saved?.exitRequested)                      // and still saved as leaving
        until(t0, 8 * 60_000L)
        b.failConnect = null                                                // back in range, before the turbo's end
        assertTrue(waitFor(30.0) { cb.snap().link == "idle" }, "sends the ending, then leaves")
        assertEquals(1, b.count(build(4, 8)))
        assertFalse(b.wrote(build(4, 10)))
        assertFalse(cb.snap().exitPending)
        assertNull(store.saved)
    }

    @Test
    fun `resume_with_wall_clock_moved_backwards_never_extends_the_programme`() = ctest { r ->
        // saved with 15 minutes to go; the phone's clock has since been put back an hour
        val saveMono = r.mono.now()
        val store = MemoryProgramStore(
            SavedProgramme(SavedProgramme.VERSION, ADDR, "BYD-1", r.wall() + 3600.0, saveMono, turboState(saveMono)))
        val b0 = testScheduler.currentTime
        val newProcess = Mono { 10.0 + (testScheduler.currentTime - b0) / 1000.0 }
        val t = r.fake()
        val c = r.controller({ t }, cfg, programStore = store, mono = newProcess)
        assertTrue(c.resumeSaved())
        assertTrue(waitFor(10.0) { c.snap().fresh && c.snap().program?.program == "turbo" })
        val left = c.snap().program!!.remainingS!!
        assertTrue(left <= 900.0 && left > 880.0, "$left s left: what it had when saved, never more")
    }

    @Test
    fun `a_saved_file_without_exit_requested_still_loads`() {
        // written before exit_requested existed (schema version 1 either way)
        val text = """{"version":1,"address":"AA:BB:CC:DD:EE:FF","name":"BYD-1","saved_at_wall":1.8E9,""" +
            """"saved_at_mono":1000000.0,"engine":{"active":null,"emergency":null,"finishing":{"kind":"restore",""" +
            """"action":{"type":"level","n":8},"attempts":1,"last":1000000.0,"state":"running"},"seen":true,""" +
            """"was_running":true,"burned_this_cycle":false,"cool_from":null}}"""
        val sp = SavedProgramme.fromJson(text)!!
        assertEquals(1, sp.version)
        assertFalse(sp.exitRequested)
        assertEquals("restore", sp.engine.finishing!!.kind)
        val leaving = sp.copy(exitRequested = true)
        assertEquals(leaving, SavedProgramme.fromJson(leaving.toJson()))
    }

    @Test
    fun `engine_state_shift_moves_every_monotonic_time`() {
        val e = EngineState(
            active = Program("turbo", "manual", 900.0, "restore", Action.Level(8),
                startedAt = 100.0, endsAt = 1000.0, seenHeating = true),
            emergency = EmergencyRecord("sending", attempts = 2, last = 50.0, at = 40.0),
            finishing = FinishRecord("restore", Action.Level(8), attempts = 1, last = 70.0, state = "running"),
            seen = true, wasRunning = true, burnedThisCycle = true, coolFrom = 55.0,
        )
        val s = e.shifted(-25.5)
        assertEquals(74.5, s.active!!.startedAt)
        assertEquals(974.5, s.active.endsAt)
        assertEquals(24.5, s.emergency!!.last)
        assertEquals(14.5, s.emergency.at)
        assertEquals(44.5, s.finishing!!.last)
        assertEquals(55.0, s.coolFrom)                                      // a temperature, not a time
        assertEquals(e.copy(active = s.active, emergency = s.emergency, finishing = s.finishing), s)
        assertNull(e.copy(active = e.active!!.copy(endsAt = null)).shifted(3.0).active!!.endsAt)
        assertEquals(EngineState(null, null, null, false, false, false, null),
            EngineState(null, null, null, false, false, false, null).shifted(7.0))
    }

    @Test
    fun `saved_programme_json_always_carries_its_version`() {
        val sp = SavedProgramme(SavedProgramme.VERSION, ADDR, "BYD-1", 1.8e9, 1.0e6, turboState(1.0e6))
        val text = sp.toJson()
        assertTrue(text.startsWith("{\"version\":1,"), text)
        assertEquals(sp, SavedProgramme.fromJson(text))
        assertNull(SavedProgramme.fromJson("not json"))
        assertNull(SavedProgramme.fromJson("{\"version\":1}"))
        val newer = text.replaceFirst("\"version\":1", "\"version\":2").dropLast(1) + ",\"added_later\":true}"
        assertEquals(2, SavedProgramme.fromJson(newer)!!.version)          // still read, so it can be refused by version
    }

    @Test
    fun `saves_while_busy_and_clears_when_idle`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, _) = connectedWithStore(r, store)
        assertTrue(store.writes.isEmpty())                                  // nothing running: nothing written
        assertTrue(c.turbo(15.0).ok)
        val s = store.saved!!
        assertEquals(SavedProgramme.VERSION, s.version)
        assertEquals(ADDR, s.address)
        assertEquals("turbo", s.engine.active!!.kind)
        delay(3_000)
        assertEquals(c.programs.saveState(), store.saved!!.engine)          // every change is saved
        assertTrue(c.cancelProgram().ok)                                    // restore sent; the heater reports level 8
        assertTrue(waitFor { store.saved == null })
        assertNull(store.writes.last())

        assertTrue(c.turbo(0.0).ok)
        assertNotNull(store.saved)
        c.disconnect()                                                      // the user left: nothing to resume
        assertNull(store.saved)
    }

    @Test
    fun `a_saved_programme_is_left_alone_until_resumed`() = ctest { r ->
        val saved = savedTurbo(r, ageS = 60.0)
        val store = MemoryProgramStore(saved)
        val t = r.fake()
        val c = r.controller({ t }, cfg, programStore = store)
        c.scan()                                                            // the app does other things first
        c.applyOptions()
        delay(7_000)
        assertEquals(saved, store.saved)                                    // an idle new controller writes nothing
        assertTrue(c.resumeSaved())
        assertTrue(waitFor(10.0) { c.snap().fresh && c.snap().program?.program == "turbo" })
        assertEquals(840.0, c.snap().program!!.remainingS!!, 15.0)          // 14 of its 15 minutes left
    }

    @Test
    fun `demo_programmes_are_not_saved`() = ctest { r ->
        val store = MemoryProgramStore()
        val t = r.fake()
        val c = r.controller({ t }, cfg, programStore = store)
        c.startDemo()
        assertTrue(waitFor { c.snap().fresh })
        assertTrue(c.turbo(15.0).ok)
        delay(3_000)
        assertTrue(store.writes.all { it == null })
        assertNull(store.saved)
    }

    @Test
    fun `emergency_while_waiting_for_a_resumed_heater_is_sent_first`() = ctest { r ->
        val store = MemoryProgramStore()
        val (a, ta) = connectedWithStore(r, store)
        assertTrue(a.turbo(15.0).ok)
        delay(60_000)
        kill(a, ta, store)
        val b = r.fake()
        b.failConnect = outOfRange
        val cb = r.controller({ b }, cfg, programStore = store)
        assertTrue(cb.resumeSaved())
        assertTrue(waitFor { cb.snap().link == "reconnecting" })
        val res = cb.emergencyStop()                                        // pressed before the heater is even identified
        assertTrue(res.ok && res.queued, "$res")
        assertNull(store.saved!!.engine.active)                             // the saved turbo is cancelled too
        assertEquals("sending", store.saved!!.engine.emergency!!.state)
        delay(10_000)
        b.failConnect = null
        assertTrue(waitFor(30.0) { b.wrote(build(3, 0)) })
        // AA55 commands only (no status requests or other families' detection probes)
        val commands = b.writes.filter { it.size == 8 && it[0] == 0xAA.toByte() && it[1] == 0x55.toByte() && it[4].toInt() != 1 }
        assertArrayEquals(build(3, 0), commands.first(), "the stop is the first command sent")
        assertFalse(b.wrote(build(4, 8)) || b.wrote(build(4, 10)))
        assertEquals("sending", cb.snap().program!!.emergency)
    }

    @Test
    fun `resumed_and_unidentified_snapshot_shows_the_programme`() = ctest { r ->
        // I1: before the heater has answered, the snapshot still says what is owed (the UI needs it to show
        // the programme, offer the emergency stop and warn before "Stop trying" drops it)
        val store = MemoryProgramStore()
        val (a, ta) = connectedWithStore(r, store)
        assertTrue(a.turbo(15.0).ok)
        delay(60_000)
        kill(a, ta, store)
        val b = r.fake()
        b.failConnect = outOfRange
        val cb = r.controller({ b }, cfg, programStore = store)
        assertTrue(cb.resumeSaved())
        assertTrue(waitFor { cb.snap().link == "reconnecting" })
        assertNull(cb.snap().state)                                         // nothing known about the heater yet
        assertEquals("turbo", cb.snap().program?.program)
        assertTrue(cb.snap().program!!.remainingS!! in 1.0..900.0)
        assertEquals(RESUMED_NOTICE_PREFIX + "turbo", cb.snap().notice)
        // a plain idle controller has no programme to show
        val idle = r.controller({ r.fake() }, cfg)
        assertNull(idle.snap().program)
    }

    @Test
    fun `timed_turbo_survives_swipe_and_disconnect_with_wall_clock_delta`() = ctest { r ->
        val store = MemoryProgramStore()
        val (a, ta) = connectedWithStore(r, store)
        val t0 = testScheduler.currentTime
        assertTrue(a.turbo(15.0).ok)
        val n = ta.writes.size
        assertEquals(ExitOutcome.DONE, a.exit())                            // swipe away: does NOT throttle down
        assertFalse(ta.wrote(build(4, 8), from = n))
        assertNotNull(store.saved)

        // 11 minutes pass on wall clock while disconnected; reconnect manually -> 4 min left
        until(t0, 11 * 60_000L)
        val b = r.fake()
        val cb = r.controller({ b }, cfg, programStore = store)
        cb.connect(ADDR)
        assertTrue(waitFor { cb.snap().fresh })
        val prog = cb.snap().program!!
        assertEquals("turbo", prog.program)
        assertTrue(prog.remainingS!! in 225.0..255.0, "expected ~240s left, got ${prog.remainingS}")

        // Disconnect via disconnect() also preserves timed turbo and computes delta
        val dn = b.writes.size
        assertTrue(cb.disconnect().ok)
        assertFalse(b.wrote(build(4, 8), from = dn))
        assertNotNull(store.saved)
    }
}
