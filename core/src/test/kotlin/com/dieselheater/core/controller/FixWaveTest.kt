package com.dieselheater.core.controller

import com.dieselheater.core.alerts.Alert
import com.dieselheater.core.alerts.AlertKind
import com.dieselheater.core.protocols.build
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** Task 18 fix wave: Bluetooth off without a GATT callback (I2), stale hints (M4), failed credential reconnect (M7), direct retries (M10). */
@OptIn(ExperimentalCoroutinesApi::class)
class FixWaveTest {
    private val cfg = mapOf("poll_interval_s" to 1.0, "reconnect_min_s" to 2.0)
    private val btOff = TransportException(TransportException.Kind.BLUETOOTH_OFF, "Bluetooth is off")
    private val outOfRange = TransportException(TransportException.Kind.FAILED, "out of range")

    private fun HeaterController.snap() = snapshot.value

    private suspend fun TestScope.until(from: Long, ms: Long) {
        val left = from + ms - testScheduler.currentTime
        if (left > 0) delay(left)
    }

    @Test
    fun `bluetooth_off_without_a_disconnect_callback_drops_to_reconnecting_and_recovers`() = ctest { r ->
        val (c, t) = connected(r, cfg)
        val alerts = mutableListOf<Alert>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { c.alerts.collect { alerts += it } }
        assertTrue(c.turbo(15.0).ok)
        t.failConnect = btOff                                  // Bluetooth is off: connects fail; onDisconnect is never called
        val closes = t.disconnects
        c.linkLost()
        assertEquals("reconnecting", c.snap().link)
        assertFalse(c.snap().fresh)
        assertTrue(t.disconnects > closes, "the dead link was released")
        assertEquals("turbo", c.snap().program!!.program)       // the owed ending is kept
        assertTrue(alerts.any { it.kind == AlertKind.LINK_LOST_DURING_PROGRAMME }, "$alerts")
        delay(30_000)
        assertEquals("reconnecting", c.snap().link)
        assertEquals(Messages.BT_OFF, c.snap().error)
        t.failConnect = null                                    // Bluetooth is back
        c.kickReconnect()
        assertTrue(waitFor(10.0) { c.snap().link == "connected" && c.snap().fresh })
        assertEquals("turbo", c.snap().program!!.program)
        assertNull(c.snap().error)
    }

    @Test
    fun `link_lost_is_a_no_op_when_not_connected`() = ctest { r ->
        val (c, t) = r.make(cfg)
        c.linkLost()
        assertEquals("idle", c.snap().link)
        assertEquals(0, t.connects)
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        c.disconnect()
        c.linkLost()
        assertEquals("idle", c.snap().link)
    }

    @Test
    fun `watchdog_drops_a_link_that_stops_answering_without_a_callback`() = ctest { r ->
        val (c, t) = connected(r, cfg)
        t.silent = true                                         // nothing comes back, and Android never says the link is gone
        t.failConnect = outOfRange
        val t0 = testScheduler.currentTime
        until(t0, 20_000)
        assertEquals("connected", c.snap().link)                // not yet: a short silence is only "No reply"
        assertTrue(waitFor(30.0) { c.snap().link == "reconnecting" })
        assertTrue(c.log.value.any { it.note.contains("No reply") })
        t.silent = false
        t.failConnect = null
        assertTrue(waitFor(30.0) { c.snap().link == "connected" && c.snap().fresh })
    }

    @Test
    fun `repeated poll write failures drop the link`() = ctest { r ->
        val (c, t) = connected(r, cfg)
        t.failStatus = true
        t.failConnect = outOfRange
        assertTrue(waitFor(15.0) { c.snap().link == "reconnecting" })
        t.failStatus = false
        t.failConnect = null
        assertTrue(waitFor(30.0) { c.snap().link == "connected" && c.snap().fresh })
    }

    @Test
    fun `a_healthy_link_is_never_dropped_by_the_watchdog`() = ctest { r ->
        val (c, t) = connected(r, cfg)
        delay(120_000)
        assertEquals("connected", c.snap().link)
        assertEquals(1, t.connects)
    }

    @Test
    fun `kick_clears_a_stale_bluetooth_hint`() = ctest { r ->
        val (c, t) = connected(r, cfg)
        t.failConnect = btOff
        val t0 = testScheduler.currentTime
        t.onDisconnect!!()
        until(t0, 20_000)
        assertEquals(Messages.BT_OFF, c.snap().error)
        t.failConnect = null                                    // Bluetooth is back, the heater not yet answering
        t.hangBackground = true
        c.kickReconnect()
        delay(100)
        assertEquals("reconnecting", c.snap().link)
        assertNull(c.snap().error, "the 'Bluetooth is off' hint must not linger")
    }

    @Test
    fun `failed_credential_reconnect_with_an_owed_ending_keeps_waiting_instead_of_idling`() = ctest { r ->
        val (c, t) = connected(r, cfg)
        assertTrue(c.turbo(15.0).ok)
        t.failConnect = outOfRange
        val res = c.setConfig(JsonObject(mapOf("mac_override" to JsonPrimitive(ADDR))))
        assertEquals(CREDENTIALS_NOTICE, res.notice)
        assertTrue(waitFor(30.0) { c.snap().link == "reconnecting" })
        delay(10_000)
        assertEquals("reconnecting", c.snap().link)             // never idle: the service would stop with the ending owed
        assertEquals("turbo", c.snap().program!!.program)
        t.failConnect = null
        assertTrue(waitFor(40.0) { c.snap().link == "connected" && c.snap().fresh })
        assertEquals("turbo", c.snap().program!!.program)
    }

    @Test
    fun `failed_connect_with_nothing_owed_still_goes_idle`() = ctest { r ->
        val (c, t) = connected(r, cfg)
        t.failConnect = outOfRange
        c.setConfig(JsonObject(mapOf("mac_override" to JsonPrimitive(ADDR))))
        assertTrue(waitFor(30.0) { c.snap().link == "idle" })
        assertNotNull(c.snap().error)
    }

    @Test
    fun `every_third_reissue_is_a_direct_connect`() = ctest { r ->
        val (c, t) = connected(r, cfg)
        t.failConnect = outOfRange
        val t0 = testScheduler.currentTime
        t.onDisconnect!!()
        until(t0, 50_000)                                       // attempts at about 0, 2, 6, 14, 29, 44 s
        assertEquals(listOf(true, true, false, true, true, false), t.backgroundFlags.drop(1).take(6))
        assertEquals(false, t.backgroundFlags.first())
        t.failConnect = null
        assertTrue(waitFor(30.0) { c.snap().link == "connected" })
    }

    @Test
    fun `emergency_stop_queued_while_waiting_still_goes_first_after_a_watchdog_drop`() = ctest { r ->
        val (c, t) = connected(r, cfg)
        assertTrue(c.turbo(15.0).ok)
        t.failConnect = outOfRange
        c.linkLost()
        val res = c.emergencyStop()
        assertTrue(res.ok && res.queued)
        val mark = t.writes.size
        t.failConnect = null
        assertTrue(waitFor(30.0) { t.wrote(build(3, 0), from = mark) })
        val commands = t.writes.drop(mark).filterNot { it.contentEquals(STATUS_REQ) }
        assertArrayEquals(build(3, 0), commands.first())
    }

    @Test
    fun `v101_a_heater_that_refuses_the_pin_is_not_cycled_by_the_watchdog`() = ctest { r ->
        // N1: a locked CBFF answers every poll, but never with a status; that is a wrong PIN, not a dead link
        val (c, t) = r.make(LockedCbffTransport(backgroundScope), cfg)
        c.connect(ADDR)
        assertTrue(waitFor(8.0) { c.snap().link == "connected" })
        delay(120_000)
        assertEquals("connected", c.snap().link)
        assertEquals(1, t.connects, "no reconnect cycle")
        assertTrue("PIN" in (c.snap().error ?: ""), "the PIN hint stays: ${c.snap().error}")
    }

    @Test
    fun `v101_the_demo_heater_ignores_bluetooth_going_off`() = ctest { r ->
        // N5
        val c = r.controller({ com.dieselheater.core.sim.SimTransport(60.0, com.dieselheater.core.sim.SimHeater(random = kotlin.random.Random(3)), backgroundScope) }, cfg)
        c.startDemo()
        assertTrue(waitFor { c.snap().link == "connected" })
        c.linkLost()
        assertEquals("connected", c.snap().link)
        delay(5_000)
        assertEquals("connected", c.snap().link)
    }

    @Test
    fun `junk_only_link_is_still_dropped_by_the_watchdog`() = ctest { r ->
        val jt = JunkTransport(backgroundScope)
        val (c, t) = r.make(jt, cfg)
        c.connect(ADDR)
        assertTrue(waitFor(8.0) { c.snap().fresh })
        jt.junk = true
        t.failConnect = TransportException(TransportException.Kind.FAILED, "out of range")
        assertTrue(waitFor(60.0) { t.connects >= 2 || c.snap().link == "reconnecting" }, "junk earns no watchdog credit")
    }
}
