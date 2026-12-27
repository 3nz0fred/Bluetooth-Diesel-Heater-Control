package com.dieselheater.core.controller

import com.dieselheater.core.protocols.build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** Port-specific safety checks: orderings that real time made unlikely on Windows, made deterministic here. */
@OptIn(ExperimentalCoroutinesApi::class)
class ControllerSafetyTest {
    private fun HeaterController.snap() = snapshot.value

    @Test
    fun `turbo_and_manual_burn_off_still_start_with_manual_levels`() = ctest { r ->
        val (c, _) = connected(r)
        assertTrue(c.turbo(0.0).ok)
        assertTrue(c.cancelProgram().ok)
        assertTrue(c.burnOffNow(1.0).ok)
    }

    @Test
    fun `programme_actions_queued_before_an_emergency_are_void`() = ctest { r ->
        // The turbo's end is decided on a status, and its restore batch is scheduled but not yet started
        // when the emergency stop runs: the epoch must void it (cancelling running commands can't reach it).
        val (c, t) = connected(r)
        assertTrue(c.turbo(0.05).ok)                          // 3 s
        t.silent = true
        delay(4_000)
        val mark = t.writes.size
        t.deliver(AA55_SAMPLE)                                // the status that ends the turbo...
        assertTrue(c.emergencyStop().ok)                      // ...handled just before the emergency
        delay(2_000)
        assertTrue(t.wrote(build(3, 0), from = mark))
        assertFalse(t.wrote(build(4, 8), from = mark), "nothing but stops after an emergency")
        assertTrue(c.log.value.any { it.note == "programme failed: $CANCELLED_BY_EMERGENCY" })
    }

    @Test
    fun `a_command_whose_caller_gives_up_never_goes_out_later`() = ctest { r ->
        val (c, t) = connected(r)
        val ev = CompletableDeferred<Unit>()
        t.block = ev                                          // the link stalls
        delay(100)
        val caller = launch { c.power(true) }
        delay(100)
        caller.cancel()                                       // e.g. the screen that asked went away
        t.block = null
        ev.complete(Unit)
        delay(2_000)
        assertFalse(t.wrote(build(3, 1)))                     // a start nobody waits for never goes out
    }

    @Test
    fun `a_stop_whose_caller_gives_up_still_goes_out`() = ctest { r ->
        val (c, t) = connected(r)
        val ev = CompletableDeferred<Unit>()
        t.block = ev
        delay(100)
        val caller = launch { c.power(false) }
        delay(100)
        caller.cancel()                                       // the screen went away while Stop waited
        t.block = null
        ev.complete(Unit)
        delay(2_000)
        assertTrue(t.wrote(build(3, 0)))                      // the user's stop is never dropped...
        assertEquals(STILL_RESPONDING, c.power(true).error)   // ...and latches like any stop
    }

    @Test
    fun `a_detached_stop_still_expires_at_the_command_timeout`() = ctest { r ->
        val (c, t) = connected(r, mapOf("command_timeout_s" to 0.3))
        val ev = CompletableDeferred<Unit>()
        t.block = ev
        delay(100)
        val caller = launch { c.power(false) }
        delay(100)
        caller.cancel()
        delay(800)                                            // the 0.3 s deadline passes with nobody waiting
        t.block = null
        ev.complete(Unit)
        delay(2_000)
        assertFalse(t.wrote(build(3, 0)))                     // reported as timed out: never sent later
        assertTrue(c.log.value.any { it.note == "power off: $COMMAND_TIMED_OUT" })
    }

    @Test
    fun `a_detached_stop_that_fails_is_logged`() = ctest { r ->
        val (c, t) = connected(r)
        val ev = CompletableDeferred<Unit>()
        t.block = ev
        delay(100)
        val caller = launch { c.power(false) }
        delay(100)
        caller.cancel()                                       // nobody waits for the stop's result any more
        t.failWrites = true
        t.block = null
        ev.complete(Unit)
        delay(2_000)
        assertFalse(t.wrote(build(3, 0)))
        assertTrue(c.log.value.any { it.note == "power off failed: write failed" }, "the failure is still reported")
    }

    @Test
    fun `a_kick_whose_caller_is_cancelled_mid_join_still_reconnects`() = ctest { r ->
        val (c, t) = connected(r, mapOf("reconnect_min_s" to 2.0))
        t.hangBackground = true
        t.onDisconnect!!()
        delay(1_000)                                          // a background attempt is waiting
        t.disconnectDelays += 2_000                           // releasing it takes a while
        t.hangBackground = false
        val kicker = launch { c.kickReconnect() }
        delay(500)
        assertEquals(1, t.disconnectsInProgress)              // the kick is joining the old loop
        kicker.cancel()                                       // e.g. the receiver's scope ended
        assertTrue(waitFor(10.0) { c.snap().link == "connected" && c.snap().fresh })   // a new attempt still went out
        assertEquals(0, t.overlaps)
    }

    @Test
    fun `a_second_kick_waits_for_a_loop_still_releasing_its_attempt`() = ctest { r ->
        val (c, t) = connected(r, mapOf("reconnect_min_s" to 2.0))
        t.hangBackground = true
        t.onDisconnect!!()
        delay(1_000)
        t.disconnectDelays += 2_000
        t.hangBackground = false
        val kicker = launch { c.kickReconnect() }
        delay(500)
        kicker.cancel()
        c.kickReconnect()                                     // the next kick, while the old loop is still cancelling
        assertTrue(waitFor(10.0) { c.snap().link == "connected" && c.snap().fresh })
        assertEquals(0, t.overlaps)                           // never a connect while the old attempt was being released
        assertEquals(1, t.maxPendingConnects)
    }

    @Test
    fun `teardown_waits_for_a_loop_that_is_still_releasing_its_attempt`() = ctest { r ->
        // the factory hands back the same transport object for every connect
        val (c, t) = connected(r, mapOf("reconnect_min_s" to 2.0))
        t.hangBackground = true
        t.onDisconnect!!()
        delay(1_000)
        t.disconnectDelays += 3_000                           // only the loop's release is slow
        t.hangBackground = false
        launch { c.kickReconnect() }                          // cancels the waiting loop: it starts releasing
        delay(100)
        assertTrue(c.reconnect())                             // e.g. a new PIN, while that loop is still cancelling
        delay(100)
        assertTrue(c.reconnect())                             // and again, cancelling the first while it waits
        assertTrue(waitFor(15.0) { c.snap().link == "connected" && c.snap().fresh })
        assertEquals(0, t.overlaps)
    }

    /** The link is lost while a background attempt waits, and releasing that attempt will take 3 s. */
    private suspend fun loseLinkWithSlowRelease(t: FakeTransport) {
        t.hangBackground = true
        t.onDisconnect!!()
        delay(1_000)
        t.disconnectDelays += 3_000
        t.hangBackground = false
    }

    /** A: reconnect (its teardown waits for the releasing loop); B supersedes A; B's caller leaves mid-join. */
    private suspend fun kotlinx.coroutines.test.TestScope.abandonSuperseder(c: HeaterController) {
        launch { c.reconnect() }
        delay(100)
        val b = launch { c.reconnect() }
        delay(100)
        b.cancel()
        delay(100)
    }

    @Test
    fun `stale_teardown_never_kills_a_newer_connection`() = ctest { r ->
        // the factory hands back the same transport object for every connect
        run {
            val (c, t) = connected(r, mapOf("reconnect_min_s" to 2.0))
            loseLinkWithSlowRelease(t)
            abandonSuperseder(c)
            assertTrue(c.reconnect())                         // C
            assertTrue(waitFor(15.0) { c.snap().link == "connected" && c.snap().fresh })
            val since = c.snap().seq
            delay(6_000)                                      // long enough for any late teardown
            val n = t.writes.size
            assertTrue(c.power(false).ok, "C's stop is accepted and sent")
            assertTrue(t.wrote(build(3, 0), from = n))        // C's link is alive: the stop goes out
            assertEquals("connected", c.snap().link)
            assertEquals(0, t.overlaps, "no connect while an old attempt was being released")
            assertFalse(c.log.value.any { it.seq > since && it.note.startsWith("Poll failed") })
        }
        // a fresh transport object for every connect
        run {
            val fakes = mutableListOf<FakeTransport>()
            val c = r.controller({ a -> r.fake().also { if (a.isNotEmpty()) fakes += it } }, mapOf("reconnect_min_s" to 2.0))
            c.connect(ADDR)
            assertTrue(waitFor { c.snap().fresh })
            loseLinkWithSlowRelease(fakes.last())
            abandonSuperseder(c)
            assertTrue(c.reconnect())                         // C
            assertTrue(waitFor(15.0) { c.snap().link == "connected" && c.snap().fresh })
            delay(6_000)
            val t2 = fakes.last()
            assertEquals(0, t2.disconnects, "nobody closed C's link")
            assertTrue(c.power(false).ok, "C's stop is accepted and sent")
            assertTrue(t2.wrote(build(3, 0)))
            assertEquals("connected", c.snap().link)
        }
    }

    @Test
    fun `abandoned_superseder_still_reconnects`() = ctest { r ->
        val (c, t) = connected(r, mapOf("reconnect_min_s" to 2.0))
        loseLinkWithSlowRelease(t)
        val connects = t.connects
        abandonSuperseder(c)                                  // and no further connect
        assertTrue(waitFor(10.0) { c.snap().link == "connected" && c.snap().fresh }, "B's connect still went out")
        assertTrue(t.connects > connects)
        assertEquals(0, t.overlaps)
    }

    @Test
    fun `two_concurrent_kicks_run_one_reconnect_loop`() = ctest { r ->
        // e.g. the Bluetooth-on broadcast and a service restart arrive together
        val (c, t) = connected(r, mapOf("reconnect_min_s" to 2.0))
        t.hangBackground = true
        t.onDisconnect!!()
        delay(1_000)
        assertEquals(1, t.pendingConnects)
        val k1 = async { c.kickReconnect() }
        val k2 = async { c.kickReconnect() }
        k1.await()
        k2.await()
        delay(1_000)
        assertEquals(1, t.pendingConnects)
        assertEquals(1, t.maxPendingConnects)                 // never two attempts at once on one transport
        c.disconnect()
        delay(1_000)
        assertEquals(0, t.pendingConnects)                    // nothing left trying to open the heater's only link
    }

    @Test
    fun `a_reading_that_raced_the_link_loss_is_not_fresh`() = ctest { r ->
        val (c, t) = connected(r)
        t.silent = true
        t.failConnect = TransportException(TransportException.Kind.FAILED, "out of range")
        t.onDisconnect!!()
        t.deliver(AA55_SAMPLE)                                // sent before the loss, handled after it
        delay(50)
        assertEquals("reconnecting", c.snap().link)
        assertFalse(c.snap().fresh)
        assertTrue(c.log.value.any { it.dir == "rx" && "ignored" in it.note })
    }

    @Test
    fun `callbacks_from_a_superseded_transport_are_ignored`() = ctest { r ->
        val made = mutableListOf<FakeTransport>()
        val c = r.controller({ r.fake().also { made += it } })
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        assertTrue(c.reconnect())                             // e.g. a new PIN: a new transport
        assertTrue(waitFor { made.size == 2 && c.snap().fresh })
        val old = made[0]
        val lost = c.log.value.count { it.note.startsWith("Connection lost") }
        old.onDisconnect!!()                                  // the old link's late disconnect callback
        old.deliver(AA55_OFF)                                 // and a late frame
        delay(100)
        assertEquals("connected", c.snap().link)
        assertEquals(lost, c.log.value.count { it.note.startsWith("Connection lost") })
        assertEquals(1, made[1].connects)                     // the live link was never dropped
        assertEquals("running", c.snap().state!!.phase)
    }

    @Test
    fun `keeps_the_phone_awake_only_while_a_programme_has_work_left`() = ctest { r ->
        val (c, _) = connected(r)
        assertEquals(emptyList<Boolean>(), r.awake)
        assertTrue(c.turbo(15.0).ok)
        assertTrue(waitFor { r.awake == listOf(true) })       // on the next status
        assertTrue(c.cancelProgram().ok)                      // restore sent; the heater reports level 8
        assertTrue(waitFor { r.awake == listOf(true, false) })
        assertTrue(c.turbo(15.0).ok)
        assertTrue(waitFor { r.awake == listOf(true, false, true) })
        c.disconnect()                                        // leaving finishes it and lets go
        assertEquals(listOf(true, false, true, false), r.awake)
    }

    @Test
    fun `a_single_refused_poll_write_does_not_drop_the_link`() = ctest { r ->
        val (c, t) = connected(r)
        val connects = t.connects
        t.failNextStatusWrites = 1
        assertTrue(waitFor(4.0) { c.log.value.any { it.note == "Poll failed: Characteristic write could not be started" } })
        val rxBefore = c.log.value.count { it.dir == "rx" }
        assertTrue(waitFor(4.0) { c.log.value.count { it.dir == "rx" } > rxBefore })   // polling carried on
        assertEquals("connected", c.snap().link)
        assertEquals(connects, t.connects)
        assertTrue(c.log.value.none { it.note.startsWith("Connection lost") })
    }

    @Test
    fun `the_platform_disconnect_reason_is_logged_with_the_loss`() = ctest { r ->
        val (c, t) = connected(r)
        t.lastDisconnectReason = "status 8"
        t.onDisconnect?.invoke()
        assertTrue(waitFor { c.log.value.any { it.note == "Connection lost (status 8) — reconnecting…" } })
    }

    @Test
    fun `a_stalled_write_times_out_after_5_s`() = ctest { r ->
        val (c, t) = connected(r)
        t.block = CompletableDeferred()                       // the link stalls and never recovers
        val start = testScheduler.currentTime
        val res = c.setLevel(3)
        val took = testScheduler.currentTime - start
        assertFalse(res.ok)
        assertEquals("Write timed out", res.error)            // the write gave up, not the 15 s command timeout
        assertTrue(took < 15_000, "took $took ms")
        assertTrue(waitFor(6.0) { c.log.value.any { it.note == "Poll failed: Write timed out" } })
    }

    @Test
    fun `start_tapped_while_a_stop_is_queued_is_refused_by_the_latch`() = ctest { r ->
        val (c, t) = connected(r)
        val ev = CompletableDeferred<Unit>()
        t.block = ev                                          // the link stalls with the stop on its way
        delay(100)
        val stop = async { c.power(false) }
        delay(100)
        val start = async { c.power(true) }                   // the stop hasn't gone out: the tap-time latch can't see it
        delay(100)
        t.block = null
        ev.complete(Unit)
        assertTrue(stop.await().ok)
        assertEquals(STILL_RESPONDING, start.await().error)   // re-checked just before its frames
        delay(2_000)
        assertTrue(t.wrote(build(3, 0)))
        assertFalse(t.wrote(build(3, 1)), "never flipped straight back on")
    }

    @Test
    fun `reconnect_during_disconnect_stays_disconnected`() = ctest { r ->
        val (c, t) = connected(r)
        t.disconnectDelays += 2_000                           // leaving takes a moment (Android: gatt close)
        val leaving = launch { c.disconnect() }
        delay(100)
        assertFalse(c.reconnect(), "nothing to reconnect to: the user is leaving that heater")
        leaving.join()
        delay(10_000)
        assertEquals("idle", c.snap().link)
        assertEquals(1, t.connects)
    }

    @Test
    fun `reconnect_after_switching_heaters_keeps_the_new_choice`() = ctest { r ->
        val a = r.fake()
        val b = r.fake()
        val c = r.controller({ addr -> if (addr == "B") b else a })
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        a.disconnectDelays += 2_000                           // leaving the first heater takes a moment
        launch { c.connect("B", "Heater B") }
        delay(100)
        assertTrue(c.reconnect())                             // e.g. a new PIN saved while switching
        assertTrue(waitFor(15.0) { c.snap().fresh && c.snap().device?.address == "B" })
        delay(5_000)
        assertEquals("B", c.snap().device?.address)
        assertEquals("connected", c.snap().link)
        assertEquals(1, a.connects)                           // the heater just left was never reconnected
    }

    @Test
    fun `reconnect_after_a_failed_connect_to_another_heater_has_nothing_to_do`() = ctest { r ->
        val a = r.fake()
        val b = r.fake(failConnect = TransportException(TransportException.Kind.NOT_FOUND, "not found"))
        val c = r.controller({ addr -> if (addr == "B") b else a })
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        c.connect("B")
        assertTrue(waitFor { c.snap().link == "idle" && c.snap().device == null })
        assertFalse(c.reconnect())                            // as before: no heater, nothing to reconnect
        delay(5_000)
        assertEquals(1, b.connects)
        assertEquals(1, a.connects)
        assertEquals("idle", c.snap().link)
    }

    @Test
    fun `a_same_heater_reconnect_waits_for_the_ending_in_flight`() = ctest { r ->
        val a = r.fake()
        val b = r.fake(connectDelayMs = 120_000)
        val c = r.controller({ addr -> if (addr == "B") b else a })
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        assertTrue(c.turbo(15.0).ok)
        delay(2_000)
        a.writeDelayMs = 2_000                                // a slow link: the restore takes a while
        val mark = a.writes.size
        launch { c.connect("B") }                             // leaving: the turbo's restore starts going out...
        delay(100)
        launch { c.connect(ADDR) }                            // ...and the user changes their mind at once
        assertTrue(waitFor(30.0) { a.connects == 2 && c.snap().fresh && c.snap().device?.address == ADDR })
        assertEquals(1, a.count(build(4, 8), from = mark), "the restore still went out")
        assertEquals(0, a.writesAcrossClose, "the link was not closed under it")
    }

    @Test
    fun `an_emergency_stops_the_rest_of_a_command_in_flight`() = ctest { r ->
        val (c, t) = connected(r)
        t.writeDelayMs = 50
        val turbo = async { c.turbo(15.0) }                   // mode frame, 250 ms gap, level-10 frame
        delay(250)
        assertTrue(c.emergencyStop().ok)
        assertFalse(turbo.await().ok)
        delay(2_000)
        val stop = t.writes.indexOfFirst { it.contentEquals(build(3, 0)) }
        assertTrue(stop >= 0)
        assertFalse(t.wrote(build(4, 10)), "the rest of the turbo never follows the stop")
    }

    @Test
    fun `power_on_refused_during_cooldown_and_non_finite_inputs_rejected`() = ctest { r ->
        val (c, t) = connected(r)
        assertFalse(c.setTemp(Double.NaN).ok)
        assertFalse(c.turbo(Double.NaN).ok)
        assertFalse(c.burnOffNow(Double.NaN).ok)
        assertFalse(c.burnOffNow(999.0).ok)

        // Deliver a cooldown frame (AA55 byte 3 = runState 0, byte 5 = step 4 -> cooldown)
        val cool = byteArrayOf(
            0xAA.toByte(), 0x55, 0, 0, 0, 4, 1, 0, 0, 0x7E, 0, 0, 0xC8.toByte(), 0, 0x16, 0, 0, 0,
        )
        t.deliver(cool)
        delay(50)
        assertEquals("cooldown", c.snap().state?.phase)
        val res = c.power(true)
        assertFalse(res.ok)
        assertTrue(res.error!!.contains("cooling down", ignoreCase = true))
    }
}
