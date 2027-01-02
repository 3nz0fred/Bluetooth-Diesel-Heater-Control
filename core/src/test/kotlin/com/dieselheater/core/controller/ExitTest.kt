package com.dieselheater.core.controller

import com.dieselheater.core.alerts.AlertKind
import com.dieselheater.core.alerts.AlertRules
import com.dieselheater.core.programs.FINISH_MAX_ATTEMPTS
import com.dieselheater.core.protocols.build
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** Swiping the app away = closing the Windows app, except that an ending owed while out of range is still sent. */
@OptIn(ExperimentalCoroutinesApi::class)
class ExitTest {
    private val outOfRange = TransportException(TransportException.Kind.FAILED, "out of range")
    private val cfg = mapOf("poll_interval_s" to 1.0, "reconnect_min_s" to 2.0)

    private fun HeaterController.snap() = snapshot.value

    private suspend fun TestScope.until(from: Long, ms: Long) {
        val left = from + ms - testScheduler.currentTime
        if (left > 0) delay(left)
    }

    private suspend fun TestScope.connectedWithStore(r: Rig, store: MemoryProgramStore): Pair<HeaterController, FakeTransport> {
        val t = r.fake()
        val c = r.controller({ t }, cfg, programStore = store)
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        return c to t
    }

    private fun seqOf(c: HeaterController, note: String) = c.log.value.first { it.note.startsWith(note) }.seq

    @Test
    fun `exit_while_connected_finishes_then_disconnects`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        assertTrue(c.turbo(0.0).ok)
        val mark = t.writes.size
        assertEquals(ExitOutcome.DONE, c.exit())
        assertEquals(1, t.count(build(4, 8), from = mark))                 // on_exit: the setting goes back first
        assertTrue(seqOf(c, "finishing programme") < seqOf(c, "Disconnected"))
        assertEquals("idle", c.snap().link)
        assertNull(c.snap().device)
        assertFalse(c.snap().exitPending)
        assertTrue(t.disconnects >= 1)
        assertNull(store.saved)
    }

    @Test
    fun `exit_out_of_range_waits_then_sends_ending_then_disconnects`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        val t0 = testScheduler.currentTime
        assertTrue(c.turbo(0.0).ok)
        until(t0, 5 * 60_000L)
        t.failConnect = outOfRange
        t.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        assertEquals(ExitOutcome.WAITING_FOR_HEATER, c.exit())
        assertTrue(c.snap().exitPending)
        assertEquals("reconnecting", c.snap().link)                        // it keeps trying
        assertEquals("turbo", store.saved?.engine?.active?.kind)           // still owed: still saved
        until(t0, 8 * 60_000L)
        assertEquals("reconnecting", c.snap().link)
        val mark = t.writes.size
        t.failConnect = null                                                // back in range (before the turbo's end)
        assertTrue(waitFor(30.0) { c.snap().link == "idle" }, "disconnects once the ending matches")
        assertEquals(1, t.count(build(4, 8), from = mark))                 // the ending, exactly once
        assertFalse(t.wrote(build(4, 10), from = mark))
        assertFalse(c.snap().exitPending)
        assertNull(store.saved)
        assertTrue(seqOf(c, "finishing programme") < seqOf(c, "Disconnected"))
        val connects = t.connects
        delay(30_000)
        assertEquals(connects, t.connects)                                  // and stays disconnected
    }

    @Test
    fun `abandon_exit_disconnects_and_clears`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        assertTrue(c.turbo(0.0).ok)
        t.failConnect = outOfRange
        t.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        assertEquals(ExitOutcome.WAITING_FOR_HEATER, c.exit())
        assertNotNull(store.saved)
        c.abandonExit()
        assertEquals("idle", c.snap().link)
        assertFalse(c.snap().exitPending)
        assertNull(store.saved)
        val connects = t.connects
        val mark = t.writes.size
        t.failConnect = null                                                // the heater comes back: nobody reconnects
        delay(60_000)
        assertEquals(connects, t.connects)
        assertEquals(mark, t.writes.size)
    }

    @Test
    fun `clean_exit_leaves_nothing_saved`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, _) = connectedWithStore(r, store)
        assertTrue(c.turbo(0.0).ok)
        assertNotNull(store.saved)
        assertEquals(ExitOutcome.DONE, c.exit())
        assertNull(store.saved)
        assertNull(store.writes.last())

        // a programme left by a process that was never resumed is cleared by a clean exit too
        val leftover = MemoryProgramStore()
        run {
            val (a, _) = connectedWithStore(r, leftover)
            assertTrue(a.turbo(0.0).ok)
            leftover.frozen = true                                          // that process dies
            a.shutdown()
            leftover.frozen = false
        }
        assertNotNull(leftover.saved)
        val (c2, _) = connectedWithStore(r, leftover)
        assertEquals(ExitOutcome.DONE, c2.exit())                           // nothing running here: done at once
        assertEquals("idle", c2.snap().link)
        assertNull(leftover.saved)
    }

    @Test
    fun `exit_with_queued_connects_still_finishes_programmes`() = ctest { r ->
        // Taps on another heater queue connects that each supersede the one before; the first one
        // starts finishing this heater's turbo. Exit must still get the restore out, not lose it to a
        // superseding connect or to a timeout while it queues behind them.
        val store = MemoryProgramStore()
        val a = r.fake()
        val b = r.fake(connectDelayMs = 120_000)                            // the other heater never answers
        val c = r.controller({ addr -> if (addr == "B") b else a }, cfg, programStore = store)
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        assertTrue(c.turbo(0.0).ok)
        delay(2_000)
        a.writeDelayMs = 2_000                                              // a slow link: the restore takes a while
        val mark = a.writes.size
        launch { c.connect("B") }
        delay(100)
        launch { c.connect("B") }
        launch { c.connect("B") }
        delay(100)
        assertEquals(ExitOutcome.DONE, c.exit())
        assertEquals(1, a.count(build(4, 8), from = mark), "the restore still went out")
        assertFalse(a.wrote(build(4, 10), from = mark))
        assertEquals("idle", c.snap().link)
        delay(5_000)
        assertEquals("idle", c.snap().link)                                 // nothing queued connects afterwards
        assertEquals(0, b.pendingConnects)
        assertNull(store.saved)
    }

    @Test
    fun `exit_during_an_emergency_waits_for_it_to_be_confirmed`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        assertTrue(c.emergencyStop().ok)
        val stopAt = testScheduler.currentTime
        t.sample = AA55_OFF                                                 // the heater goes off
        assertEquals(ExitOutcome.WAITING_FOR_HEATER, c.exit())              // the 8 s watch must still run
        assertTrue(c.snap().exitPending)
        assertEquals("connected", c.snap().link)
        assertTrue(waitFor(20.0) { c.snap().link == "idle" })
        assertTrue(testScheduler.currentTime - stopAt >= 8_000, "left only after the watch window")
        assertTrue(c.log.value.none { it.note.startsWith("Emergency stop:") })
        assertFalse(c.snap().exitPending)
        assertNull(store.saved)
    }

    @Test
    fun `a_user_connect_cancels_a_pending_exit`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        assertTrue(c.turbo(0.0).ok)
        t.failConnect = outOfRange
        t.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        assertEquals(ExitOutcome.WAITING_FOR_HEATER, c.exit())
        t.failConnect = null
        c.connect(ADDR)                                                     // the user is back in the app
        assertFalse(c.snap().exitPending)
        assertTrue(waitFor(10.0) { c.snap().fresh })
        delay(10_000)
        assertEquals("connected", c.snap().link)                            // it stays
        assertEquals("turbo", c.snap().program!!.program)                   // and so does the programme (same heater)
    }

    @Test
    fun `shutdown_with_an_ending_owed_leaves_it_to_resume`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        assertTrue(c.turbo(0.0).ok)
        t.failConnect = outOfRange
        t.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        c.shutdown()                                                        // the service is torn down, not a deliberate exit
        assertEquals("turbo", store.saved?.engine?.active?.kind)

        // connected with nothing owed: nothing kept, not even a programme a dead process left behind
        val store2 = MemoryProgramStore(store.saved)
        val (c2, _) = connectedWithStore(r, store2)
        c2.shutdown()
        assertNull(store2.saved)

        // connected, but the heater hasn't confirmed the restore: that ending is still owed
        val store3 = MemoryProgramStore()
        val (c3, t3) = connectedWithStore(r, store3)
        assertTrue(c3.turbo(0.0).ok)
        t3.sample = AA55_L10                                                // in turbo at level 10, and it stays there
        delay(2_000)
        c3.shutdown()
        assertTrue(t3.wrote(build(4, 8)))
        assertEquals("restore", store3.saved?.engine?.finishing?.kind)
    }

    @Test
    fun `connected_exit_waits_until_the_heater_confirms_the_restore`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        assertTrue(c.turbo(0.0).ok)
        t.sample = AA55_L10                                                 // running the turbo at level 10
        delay(2_000)
        val mark = t.writes.size
        assertEquals(ExitOutcome.WAITING_FOR_HEATER, c.exit())              // the restore is sent but not confirmed yet
        assertEquals(1, t.count(build(4, 8), from = mark))
        assertTrue(c.snap().exitPending)
        assertEquals("connected", c.snap().link)
        assertEquals(true, store.saved?.exitRequested)
        assertEquals("restore", store.saved?.engine?.finishing?.kind)
        t.sample = AA55_SAMPLE                                              // the heater takes it
        assertTrue(waitFor(10.0) { c.snap().link == "idle" })
        assertEquals(1, t.count(build(4, 8), from = mark))
        assertFalse(c.snap().exitPending)
        assertNull(store.saved)
    }

    @Test
    fun `connected_exit_is_done_when_the_heater_confirms_within_a_moment`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        assertTrue(c.turbo(0.0).ok)
        t.sample = AA55_L10
        delay(2_000)
        val exiting = async { c.exit() }
        delay(1_500)
        t.sample = AA55_SAMPLE                                              // the heater takes the restore a moment later
        assertEquals(ExitOutcome.DONE, exiting.await())
        assertEquals("idle", c.snap().link)
        assertFalse(c.snap().exitPending)
        assertNull(store.saved)
    }

    @Test
    fun `connected_exit_whose_ending_fails_reports_it_and_keeps_the_saved_programme`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        val seen = mutableListOf<Snapshot>()
        backgroundScope.launch { c.snapshot.collect { seen += it } }        // what the service sees
        assertTrue(c.turbo(0.0).ok)
        t.sample = AA55_L10                                                 // and the heater never takes the restore
        delay(2_000)
        val mark = t.writes.size
        assertEquals(ExitOutcome.WAITING_FOR_HEATER, c.exit())
        assertTrue(waitFor(60.0) { c.snap().link == "idle" }, "left once the ending visibly failed")
        assertEquals(FINISH_MAX_ATTEMPTS, t.count(build(4, 8), from = mark)) // retried, then given up
        assertTrue(seen.any { it.program?.finishing == "failed" }, "the failure is in the snapshot")
        val rules = AlertRules()
        var prev: Snapshot? = null
        val alerts = seen.flatMap { s -> rules.next(prev, s).also { prev = s } }
        assertTrue(alerts.any { it.kind == AlertKind.PROGRAMME_FAILED &&
            it.text == "Couldn't set turbo back — heater still at level 10." }, "$alerts")
        assertFalse(c.snap().exitPending)
        val kept = store.saved                                              // not erased: the next start tries again
        assertEquals("failed", kept?.engine?.finishing?.state)
        assertEquals(false, kept?.exitRequested)                            // ...without leaving again

        val b = r.fake()
        b.sample = AA55_L10
        val cb = r.controller({ b }, cfg, programStore = store)
        assertTrue(cb.resumeSaved())
        assertTrue(waitFor(15.0) { b.wrote(build(4, 8)) }, "the next start sends the restore again")
        b.sample = AA55_SAMPLE
        assertTrue(waitFor(10.0) { store.saved == null })
        assertEquals("connected", cb.snap().link)
    }

    @Test
    fun `exit_when_the_link_drops_while_finishing_waits_for_the_heater`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        assertTrue(c.turbo(0.0).ok)
        t.sample = AA55_L10                                                 // the heater runs the turbo at level 10
        delay(2_000)
        t.writeDelayMs = 1_000
        val mark = t.writes.size
        val exiting = async { c.exit() }
        delay(500)
        t.failWrites = true                                                 // the link drops under the restore
        t.failConnect = outOfRange
        t.onDisconnect!!()
        assertEquals(ExitOutcome.WAITING_FOR_HEATER, exiting.await())       // the ending is still owed
        assertTrue(c.snap().exitPending)
        assertEquals(0, t.count(build(4, 8), from = mark))
        delay(60_000)
        t.writeDelayMs = 0
        t.failWrites = false
        t.failConnect = null                                                // back in range, still at level 10
        assertTrue(waitFor(40.0) { t.wrote(build(4, 8), from = mark) }, "the restore is re-sent on return")
        t.sample = AA55_SAMPLE                                              // the heater takes it
        assertTrue(waitFor(30.0) { c.snap().link == "idle" })
        assertEquals(1, t.count(build(4, 8), from = mark))                 // once, then it left
        assertFalse(c.snap().exitPending)
        assertNull(store.saved)
    }

    @Test
    fun `leave_now_sends_the_ending_once_and_keeps_it_saved_when_it_was_not_confirmed`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        assertTrue(c.turbo(0.0).ok)
        t.sample = AA55_L10                                                 // the heater does not take the restore
        delay(2_000)
        val mark = t.writes.size
        val before = testScheduler.currentTime
        assertTrue(c.disconnectKeepingEnding().ok)
        assertTrue(testScheduler.currentTime - before < 8_000, "does not wait for the confirmation")
        assertEquals("idle", c.snap().link)
        assertFalse(c.snap().exitPending)
        assertEquals(1, t.count(build(4, 8), from = mark))                  // sent once, not retried
        assertNotNull(store.saved, "the unconfirmed ending stays saved")
        // back in the app: the saved programme resumes and the ending goes out on reconnect
        val b = r.fake()
        b.sample = AA55_L10
        val cb = r.controller({ b }, cfg, programStore = store)
        assertTrue(cb.resumeSaved())
        assertTrue(waitFor(15.0) { b.wrote(build(4, 8)) }, "the ending is sent after returning")
        b.sample = AA55_SAMPLE
        assertTrue(waitFor(10.0) { store.saved == null })
    }

    @Test
    fun `disconnect_keeping_ending_never_abandons_a_sending_emergency`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, _) = connectedWithStore(r, store)
        assertTrue(c.emergencyStop().ok)
        assertEquals("sending", c.snap().program?.emergency)
        assertFalse(c.disconnectKeepingEnding().ok)
        assertEquals("connected", c.snap().link)
        assertEquals("sending", c.snap().program?.emergency)
        assertTrue(waitFor(30.0) { c.snap().program?.emergency != "sending" })
        assertTrue(c.disconnectKeepingEnding().ok)                          // once settled it may leave
        assertEquals("idle", c.snap().link)
    }

    @Test
    fun `leave_now_out_of_range_keeps_the_programme_saved`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        assertTrue(c.turbo(0.0).ok)
        t.failConnect = outOfRange
        t.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        assertTrue(c.disconnectKeepingEnding().ok)
        assertEquals("idle", c.snap().link)
        assertEquals("turbo", store.saved?.engine?.active?.kind)
        val connects = t.connects
        t.failConnect = null
        delay(60_000)
        assertEquals(connects, t.connects, "nobody reconnects until the app is opened again")
    }

    @Test
    fun `leave_now_with_the_ending_confirmed_clears_the_saved_programme`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, _) = connectedWithStore(r, store)
        assertTrue(c.turbo(0.0).ok)
        delay(2_000)
        assertTrue(c.disconnectKeepingEnding().ok)
        assertEquals("idle", c.snap().link)
        assertNull(store.saved)
    }

    @Test
    fun `heating time survives leaving and coming back in a new process`() = ctest { r ->
        val usage = com.dieselheater.core.usage.MemoryUsageStore()
        suspend fun opened(): HeaterController {
            val t = r.fake()
            val c = r.controller({ t }, cfg, usageStoreFor = { usage })
            c.connect(ADDR)
            assertTrue(waitFor { c.snap().fresh })
            return c
        }
        val a = opened()
        delay(20_000)
        assertEquals(ExitOutcome.DONE, a.exit())
        val before = a.snap().usage!!.sessionRunS
        assertTrue(before >= 19.0)
        delay(300_000)                                                      // the heater burns on with the app closed
        val b = opened()
        assertTrue(waitFor { b.snap().usage!!.sessionRunS > before })       // from the first polled status on
        assertTrue(b.snap().usage!!.sessionRunS in before + 300..before + 310, "${b.snap().usage}")
        assertTrue(b.snap().usage!!.sessionEst)
    }

    @Test
    fun `the log says what closed the connection`() = ctest { r ->
        val (c, _) = connectedWithStore(r, MemoryProgramStore())
        suspend fun closes(note: String, leave: suspend () -> Unit) {
            leave()
            assertEquals(note, c.log.value.last { it.note.startsWith("Disconnected") }.note)
            c.connect(ADDR)
            assertTrue(waitFor { c.snap().fresh })
        }
        closes("Disconnected: you pressed Disconnect") { c.disconnect() }
        closes("Disconnected: the app was closed") { c.exit() }
        closes("Disconnected: the app left the screen") { c.exit("the app left the screen") }
        closes("Disconnected: the app left the screen") { c.disconnectKeepingEnding() }
        assertTrue(c.turbo(15.0).ok)
        closes("Disconnected: the app was closed (timed programme kept running on heater)") { c.exit() }
    }
}
