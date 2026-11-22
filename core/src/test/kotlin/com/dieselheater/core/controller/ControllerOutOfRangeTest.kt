package com.dieselheater.core.controller

import com.dieselheater.core.protocols.build
import com.dieselheater.core.sim.SimHeater
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import kotlin.random.Random

/** Android-only behaviour: the phone walks out of range, background reconnects, split notifications. */
@OptIn(ExperimentalCoroutinesApi::class)
class ControllerOutOfRangeTest {
    private val outOfRange = TransportException(TransportException.Kind.FAILED, "out of range")

    private fun HeaterController.snap() = snapshot.value

    /** Wait (virtual time) until [ms] after [from]. */
    private suspend fun TestScope.until(from: Long, ms: Long) {
        val left = from + ms - testScheduler.currentTime
        if (left > 0) delay(left)
    }

    private fun statusesAfter(c: HeaterController, seq: Int) =
        c.log.value.filter { it.seq > seq && it.dir == "rx" && it.note == "status" }

    @Test
    fun `turbo_end_while_out_of_range_is_sent_on_return`() = ctest { r ->
        val (c, t) = connected(r, mapOf("poll_interval_s" to 1.0, "reconnect_min_s" to 2.0))
        val t0 = testScheduler.currentTime
        assertTrue(c.turbo(15.0).ok)
        until(t0, 5 * 60_000L)
        t.failConnect = outOfRange
        t.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        until(t0, 20 * 60_000L)                               // turbo should have ended at 15 min
        assertEquals("turbo", c.snap().program!!.program)     // still owed: nothing could be sent
        val mark = t.writes.size
        t.failConnect = null
        assertTrue(waitFor(20.0) { c.snap().link == "connected" })
        val back = c.log.value.last { it.note == "Reconnected" }.seq
        assertTrue(waitFor { statusesAfter(c, back).size >= 2 })
        // the first status after the return ends the turbo: the restore is out before the second one
        val firstTx = c.log.value.first { it.seq > back && it.dir == "tx" && it.note == "programme" }
        val statuses = statusesAfter(c, back)
        assertTrue(firstTx.seq > statuses[0].seq && firstTx.seq < statuses[1].seq, "$firstTx / $statuses")
        assertEquals(1, t.count(build(4, 8), from = mark))
        delay(30_000)
        assertEquals(1, t.count(build(4, 8), from = mark))   // exactly once: the heater matches it
        assertNull(c.snap().program!!.program)
        assertNull(c.snap().program!!.finishing)
    }

    @Test
    fun `refused_tap_while_out_of_range_keeps_the_pending_restore`() = ctest { r ->
        val (c, t) = connected(r, mapOf("poll_interval_s" to 1.0, "reconnect_min_s" to 2.0))
        val t0 = testScheduler.currentTime
        assertTrue(c.turbo(15.0).ok)
        until(t0, 5 * 60_000L)
        t.failConnect = outOfRange
        t.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        assertEquals(NOT_CONNECTED, c.setLevel(3).error)      // taps while out of range are refused...
        assertEquals(NOT_CONNECTED, c.power(true).error)
        assertEquals(NOT_CONNECTED, c.setMode("temperature").error)
        assertEquals("turbo", c.snap().program!!.program)     // ...and don't cancel what is still owed
        until(t0, 20 * 60_000L)
        val mark = t.writes.size
        t.failConnect = null
        assertTrue(waitFor(20.0) { c.snap().link == "connected" })
        assertTrue(waitFor { t.count(build(4, 8), from = mark) == 1 })
        delay(30_000)
        assertEquals(1, t.count(build(4, 8), from = mark))
    }

    @Test
    fun `drop_during_reconnect_handshake_retries`() = ctest { r ->
        val (c, t) = connected(r, mapOf("reconnect_min_s" to 2.0))
        t.failConnect = outOfRange
        t.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        val before = t.connects
        t.failConnect = null
        t.dropInStartNotify = 1                               // the next attempt connects, then drops while subscribing
        assertTrue(waitFor(20.0) { c.snap().fresh })
        assertEquals(before + 2, t.connects)                  // the dropped attempt was retried
        assertTrue(c.log.value.any { it.note.startsWith("Connection lost again") })
        assertEquals("connected", c.snap().link)
    }

    @Test
    fun `loss_reported_before_connect_returns_fails_the_attempt`() = ctest { r ->
        val (c, t) = connected(r, mapOf("reconnect_min_s" to 2.0))
        t.failConnect = outOfRange
        t.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        val before = t.connects
        t.failConnect = null
        t.dropBeforeConnectReturns = 1                        // the next attempt's loss is handled before its connect returns
        assertTrue(waitFor(20.0) { c.snap().fresh })
        assertEquals(before + 2, t.connects)                  // that attempt failed and was retried
        assertEquals("connected", c.snap().link)
    }

    @Test
    fun `late_disconnect_from_a_cancelled_attempt_is_ignored`() = ctest { r ->
        val (c, t) = connected(r, mapOf("reconnect_min_s" to 2.0))
        t.hangBackground = true
        t.onDisconnect!!()
        delay(1_000)
        val stale = t.disconnectSinks.last()                  // the pending background attempt's callback
        val closes = t.disconnects
        t.hangBackground = false
        c.kickReconnect()                                     // cancels that attempt and connects again
        assertTrue(waitFor { c.snap().fresh })
        assertEquals(1, t.cancelledConnects)
        assertTrue(t.disconnects > closes)                    // the cancelled attempt was released
        val lost = c.log.value.count { it.note.startsWith("Connection lost") }
        stale()                                               // its late disconnect callback
        delay(1_000)
        assertEquals("connected", c.snap().link)
        assertTrue(c.snap().fresh)
        assertEquals(lost, c.log.value.count { it.note.startsWith("Connection lost") })
    }

    @Test
    fun `emergency_while_out_of_range_is_sent_first_on_return`() = ctest { r ->
        val (c, t) = connected(r, mapOf("poll_interval_s" to 1.0, "reconnect_min_s" to 2.0))
        assertTrue(c.turbo(15.0).ok)
        t.failConnect = outOfRange
        t.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        val res = c.emergencyStop()
        assertTrue(res.ok && res.queued)
        delay(10_000)
        val mark = t.writes.size
        t.failConnect = null
        assertTrue(waitFor(20.0) { t.wrote(build(3, 0), from = mark) })
        val commands = t.writes.drop(mark).filterNot { it.contentEquals(STATUS_REQ) }
        assertArrayEquals(build(3, 0), commands.first())      // the stop is the first thing sent
        assertFalse(commands.any { it.contentEquals(build(4, 8)) || it.contentEquals(build(4, 10)) })
        assertEquals("sending", c.snap().program!!.emergency)
    }

    @Test
    fun `reconnect_hint_after_three_failed_attempts_says_cant_reach`() = ctest { r ->
        val (c, t) = connected(r, mapOf("reconnect_min_s" to 2.0))
        t.failConnect = TransportException(TransportException.Kind.FAILED, "GATT error 133")
        val t0 = testScheduler.currentTime
        t.onDisconnect!!()
        until(t0, 5_000)                                      // attempts at 0 s and 2 s have failed
        assertEquals(1 + 2, t.connects)
        assertNull(c.snap().error)
        until(t0, 7_000)                                      // the third, at 6 s, fails too
        assertEquals(1 + 3, t.connects)
        assertEquals(Messages.CANT_REACH, c.snap().error)
        assertEquals("reconnecting", c.snap().link)
    }

    @Test
    fun `background_attempt_is_reissued_after_60_s`() = ctest { r ->
        val (c, t) = connected(r, mapOf("reconnect_min_s" to 2.0))
        assertEquals(listOf(false), t.backgroundFlags)        // the user's connect is a foreground one
        t.hangBackground = true                               // Android auto-connect: waits for the heater
        val t0 = testScheduler.currentTime
        t.onDisconnect!!()
        until(t0, 1_000)
        assertEquals(2, t.connects)
        assertEquals(true, t.backgroundFlags.last())
        until(t0, 59_000)
        assertEquals(2, t.connects)
        assertEquals(0, t.cancelledConnects)
        val closes = t.disconnects
        until(t0, 61_000)                                     // cancelled at 60 s and issued again
        assertEquals(1, t.cancelledConnects)
        assertEquals(3, t.connects)
        assertEquals(closes + 1, t.disconnects)               // the timed-out attempt was released
        assertEquals(1, t.pendingConnects)
        assertTrue(t.backgroundFlags.drop(1).all { it })
        assertEquals("reconnecting", c.snap().link)
        t.hangBackground = false
        assertTrue(waitFor(70.0) { c.snap().link == "connected" })
    }

    @Test
    fun `kick_reconnect_retries_immediately`() = ctest { r ->
        val (c, t) = connected(r, mapOf("reconnect_min_s" to 2.0))
        t.failConnect = TransportException(TransportException.Kind.BLUETOOTH_OFF, "Bluetooth is off")
        val t0 = testScheduler.currentTime
        t.onDisconnect!!()
        until(t0, 20_000)                                     // attempts at 0, 2, 6, 14 s; next one at 29 s
        assertEquals(1 + 4, t.connects)
        assertEquals(Messages.BT_OFF, c.snap().error)         // the hint names the real cause
        t.failConnect = null                                  // Bluetooth switched back on
        c.kickReconnect()
        delay(100)
        assertEquals(1 + 5, t.connects)
        assertEquals("connected", c.snap().link)
        assertNull(c.snap().error)

        // a pending background attempt is cancelled and re-issued at once
        t.hangBackground = true
        val t1 = testScheduler.currentTime
        t.onDisconnect!!()
        until(t1, 10_000)
        assertEquals(1 + 6, t.connects)
        assertEquals(0, t.cancelledConnects)
        t.hangBackground = false
        c.kickReconnect()
        delay(100)
        assertEquals(1, t.cancelledConnects)
        assertEquals(1 + 7, t.connects)
        assertEquals("connected", c.snap().link)
    }

    @Test
    fun `split_notifications_are_reassembled`() = ctest { r ->
        val sim = SimHeater(random = Random(5))
        val t = r.fake()
        t.sample = sim.frame()                                // 48-byte encrypted AA66 status
        t.chunkSize = 20                                      // Android at the default MTU: 20 + 20 + 8
        val (c, _) = r.make(t)
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        assertEquals("AA66-enc", c.snap().family)
        assertEquals(sim.cabin, c.snap().state!!.cabinTemp!!, 0.051)
        delay(2_000)
        val rx = c.log.value.filter { it.dir == "rx" }
        assertTrue(rx.size >= 3)
        assertTrue(rx.all { it.hex.split(" ").size == 48 }, "every frame logged whole")
        assertTrue(rx.drop(1).all { it.note == "status" })
    }
}
