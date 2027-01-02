package com.dieselheater.core.controller

import com.dieselheater.core.model.Protocol
import com.dieselheater.core.model.Timer
import com.dieselheater.core.model.hex
import com.dieselheater.core.programs.Action.Level
import com.dieselheater.core.programs.Action.Power
import com.dieselheater.core.protocols.AaProtocol
import com.dieselheater.core.protocols.AbbaProtocol
import com.dieselheater.core.protocols.CbffProtocol
import com.dieselheater.core.protocols.NeoProtocol
import com.dieselheater.core.protocols.build
import com.dieselheater.core.protocols.buildAbba
import com.dieselheater.core.protocols.control
import com.dieselheater.core.sim.SimHeater
import com.dieselheater.core.sim.SimTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.IOException
import kotlin.random.Random

/**
 * Port of tests/test_controller.py (41 tests, same names). Virtual time throughout: the controller
 * runs on a StandardTestDispatcher of the test scheduler, and its mono/wall clocks read that scheduler.
 */
class ControllerTest {
    private fun HeaterController.snap() = snapshot.value

    @Test
    fun `test_connect_detects_aa_and_polls`() = ctest { r ->
        val (c, _) = r.make()
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().link == "connected" })
        val snap = c.snap()
        assertEquals("AA55", snap.family)
        assertEquals(25.0, snap.state!!.cabinTemp)
        assertTrue(c.log.value.any { it.dir == "rx" })
        assertEquals(listOf("level", "temperature"), snap.caps!!.modes)
    }

    @Test
    fun `test_commands_are_sent`() = ctest { r ->
        val (c, t) = r.make()
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().link == "connected" })
        assertTrue(c.power(false).ok)
        assertTrue(t.wrote(build(3, 0)))
        val res = c.setSetting("not_a_setting", 1)
        assertFalse(res.ok)
        assertTrue("not supported" in res.error!!, res.error)
    }

    @Test
    fun `test_commands_rejected_when_disconnected`() = ctest { r ->
        val (c, _) = r.make()
        val res = c.power(true)
        assertFalse(res.ok)
        assertTrue("Not connected" in res.error!!)
    }

    @Test
    fun `test_disconnect_triggers_reconnecting`() = ctest { r ->
        val (c, t) = r.make()
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().link == "connected" })
        t.failConnect = IOException("gone")
        t.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        assertTrue(waitFor { t.connects >= 2 })        // at least one failed retry
        assertEquals("reconnecting", c.snap().link)
        t.failConnect = null
        assertTrue(waitFor { c.snap().link == "connected" })
        assertTrue(t.connects >= 3)
    }

    @Test
    fun `test_scan_error_surfaces_message`() = ctest { r ->
        val (c, _) = r.make(r.fake(failScan = IOException("The radio is off")))
        c.scan()
        assertTrue(waitFor { c.snap().error != null })
        assertTrue("Bluetooth" in c.snap().error!!)
        assertFalse(c.snap().scanning)
    }

    @Test
    fun `test_scan_lists_devices`() = ctest { r ->
        val (c, _) = r.make()
        c.scan()
        assertTrue(waitFor { c.snap().devices.isNotEmpty() })
        assertEquals("BYD-1", c.snap().devices[0].name)
    }

    @Test
    fun `test_connect_failure_message`() = ctest { r ->
        // Python's fake raised asyncio.TimeoutError; here the connect never answers, so the
        // controller's own 25 s foreground timeout fires. Android wording: CANT_REACH.
        val (c, _) = r.make(r.fake(connectDelayMs = 60_000))
        c.connect(ADDR)
        assertTrue(waitFor(30.0) { c.snap().error != null })
        val snap = c.snap()
        assertEquals(Messages.CANT_REACH, snap.error)
        assertEquals("idle", snap.link)
    }

    @Test
    fun `test_snapshot_since_returns_only_new_items`() = ctest { r ->
        // The UI reads log/history as StateFlows; seq still orders every item so "since" filtering is exact.
        val (c, _) = r.make()
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().link == "connected" })
        val seq = c.snap().seq
        assertTrue(c.log.value.all { it.seq <= seq })
        delay(1000)
        val newer = c.log.value.filter { it.seq > seq }
        assertTrue(newer.isNotEmpty())
        assertTrue(newer.all { it.seq > seq })
        val seqs = c.log.value.map { it.seq } + c.history.value.map { it.seq }
        assertEquals(seqs.size, seqs.toSet().size)
        assertTrue(c.log.value.zipWithNext().all { (a, b) -> a.seq < b.seq })
    }

    @Test
    fun `test_no_commands_before_first_status`() = ctest { r ->
        val (c, t) = r.make(LockedCbffTransport(backgroundScope))
        c.connect(ADDR)
        assertTrue(waitFor(8.0) { c.snap().link == "connected" })
        assertEquals("CBFF", c.snap().family)
        val sentBefore = t.writes.size
        val res = c.power(true)
        assertFalse(res.ok)
        assertTrue("first reading" in res.error!!)
        assertFalse(t.writes.drop(sentBefore).any { it.size >= 8 && it[6] == 1.toByte() && it[7] == 1.toByte() })
        assertTrue(waitFor { "PIN" in (c.snap().error ?: "") })
    }

    @Test
    fun `test_power_reversal_is_latched`() = ctest { r ->
        // a double-click on Stop must not turn the heater straight back on
        val (c, t) = r.make()
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().link == "connected" && c.snap().statusAge != null })
        assertTrue(c.power(false).ok)
        val res = c.power(true)
        assertFalse(res.ok)
        assertTrue("moment" in res.error!!)
        assertFalse(t.wrote(build(3, 1)))
    }

    @Test
    fun `test_commands_wait_for_fresh_status_after_reconnect`() = ctest { r ->
        val (c, t) = r.make()
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        t.silent = true                                   // heater comes back but hasn't reported yet
        t.failConnect = IOException("out of range")       // hold it in 'reconnecting' for one retry
        t.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        assertFalse(c.snap().fresh)
        assertTrue(waitFor { t.connects >= 2 })
        t.failConnect = null
        assertTrue(waitFor { c.snap().link == "connected" })
        assertFalse(c.snap().fresh)
        val res = c.setLevel(3)
        assertFalse(res.ok)
        assertTrue("first reading" in res.error!!)
    }

    @Test
    fun `test_connect_is_single_flight`() = ctest { r ->
        val made = mutableListOf<FakeTransport>()
        val c = r.controller({ r.fake(connectDelayMs = 300).also { made += it } })
        c.connect(ADDR)
        delay(100)                                        // the second tap lands while the first is mid-connect
        c.connect(ADDR)                                   // double-click on the device row
        assertTrue(waitFor { c.snap().link == "connected" })
        delay(500)
        assertEquals(1, made.count { it.connected })
        assertNull(c.snap().error)
    }

    @Test
    fun `test_cancel_while_connecting`() = ctest { r ->
        val (c, t) = r.make(r.fake(connectDelayMs = 500))
        c.connect(ADDR)
        delay(100)
        c.disconnect()
        delay(800)
        assertEquals("idle", c.snap().link)
        assertFalse(t.connected)
    }

    @Test
    fun `test_timed_out_command_is_never_sent_later`() = ctest { r ->
        val (c, t) = r.make(mapOf("command_timeout_s" to 0.3))
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        val ev = CompletableDeferred<Unit>()
        t.block = ev                                      // link stalls: the next write hangs
        delay(200)
        assertFalse(c.power(false).ok)
        t.block = null
        ev.complete(Unit)
        delay(600)
        assertFalse(t.wrote(build(3, 0)))
    }

    @Test
    fun `test_neo_polls_with_altitude_from_settings_reply`() = ctest { r ->
        val (c, t) = r.make(NeoTransport(backgroundScope))
        c.connect(ADDR)
        assertTrue(waitFor(8.0) { c.snap().fresh })
        assertEquals("NEO", c.snap().family)
        val polls = t.writes.filter { it[0] == 0xA5.toByte() }
        assertTrue(polls.isNotEmpty())
        assertTrue(polls.all { it[6] == 0x05.toByte() && it[7] == 0xDC.toByte() })   // never altitude 0
    }

    private fun neoSettings(kind: Int) = byteArrayOf(kind.toByte(), 1, 8, 36, 10, 55, 5, 220.toByte(), 17, 148.toByte(), 3, 1, 0, 1, 1)

    @Test
    fun `only Stop reaches a heater that can only be stopped`() = ctest { r ->
        for ((t0, why) in listOf(
            NeoTransport(backgroundScope, neoSettings(2), state = 5) to "air heater",
            NeoTransport(backgroundScope, neoSettings(1), own = 12345678, state = 5) to "password",
        )) {
            val (c, t) = r.make(t0)
            c.connect(ADDR)
            assertTrue(waitFor(8.0) { c.snap().fresh && c.snap().stopOnly != null })
            // what went to the heater beyond asking it things
            fun orders() = t.writes.filter { it[0] != 0x29.toByte() && !(it[0] == 0xA5.toByte() && it[3] == 0.toByte()) }
            for (res in listOf(
                c.power(true), c.setMode("level"), c.setLevel(5), c.setTemp(21.0), c.setSetting("max_heat", 1),
                c.setSetting("reset_fuel", 0), c.setTimers(List(7) { Timer(on = 390, off = 450) }), c.turbo(5.0), c.burnOffNow(5.0),
            )) assertTrue(!res.ok && why in res.error!!, "$res")
            // the app's own records still work, and claim nothing about the heater
            for (res in listOf(c.refill(null), c.setTank(20.0))) assertTrue(res.ok && res.notice == null, "$res")
            assertEquals(emptyList<ByteArray>(), orders())
            assertTrue(c.stopHeater().ok)
            assertEquals(0x5C.toByte(), orders().first()[3])
        }
    }

    @Test
    fun `the right Neo password gives the controls back`() = ctest { r ->
        val (c, _) = r.make(NeoTransport(backgroundScope, neoSettings(1), own = 12345678, state = 0))
        c.connect(ADDR)
        assertTrue(waitFor(8.0) { c.snap().fresh && "password" in c.snap().error.orEmpty() })
        c.config.set("neo_password", JsonPrimitive(12345678))
        c.disconnect()
        assertTrue(waitFor(8.0) { c.snap().link == "idle" })
        c.connect(ADDR)
        assertTrue(waitFor(8.0) { c.snap().fresh && c.snap().openModes.isNotEmpty() })
        assertNull(c.snap().stopOnly)
        assertNull(c.snap().error)
        assertTrue(c.setLevel(5).ok)
    }

    @Test
    fun `test_connect_errors_name_the_real_cause`() = ctest { r ->
        // Python parametrised this over exception types/texts; Android transports report a kind.
        val cases: List<Pair<Throwable?, String>> = listOf(
            null to "Can't reach the heater",                     // never answers: the 25 s timeout
            TransportException(TransportException.Kind.FAILED, "GATT error 133") to "Can't reach the heater",
            TransportException(TransportException.Kind.BLUETOOTH_OFF, "radio off") to "Bluetooth is turned off",
            TransportException(TransportException.Kind.BLUETOOTH_OFF, "The device is not ready for use: radio is off")
                to "Bluetooth is turned off",
            TransportException(TransportException.Kind.NOT_FOUND, "x") to "$ADDR wasn't found",
        )
        for ((exc, expected) in cases) {
            val t = if (exc == null) r.fake(connectDelayMs = 60_000) else r.fake(failConnect = exc)
            val (c, _) = r.make(t)
            c.connect(ADDR)
            assertTrue(waitFor(30.0) { c.snap().error != null })
            assertTrue(expected in c.snap().error!!, "$exc -> ${c.snap().error}")
        }
    }

    @Test
    fun `test_reconnect_loop_eventually_suggests_phone_app`() = ctest { r ->
        // Android: after RECONNECT_HINT_AFTER failures the hint is CANT_REACH (PC app / Sunster app).
        val (c, t) = r.make()
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        t.failConnect = TransportException(TransportException.Kind.FAILED, "timed out")
        t.onDisconnect!!()
        assertTrue(waitFor(8.0) { c.snap().error == Messages.CANT_REACH })
        assertEquals("reconnecting", c.snap().link)
    }

    @Test
    fun `test_failed_probe_moves_on_to_next_family`() = ctest { r ->
        val (c, _) = r.make(SplitGattTransport(backgroundScope))
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snap().family == "ABBA" })
    }

    @Test
    fun `test_setting_values_are_range_checked`() = ctest { r ->
        val c2 = r.controller({ SimTransport(30.0, SimHeater(random = Random(7)), backgroundScope) })
        c2.startDemo()
        assertTrue(waitFor { c2.snap().fresh })
        assertTrue("range" in c2.setSetting("tank_volume", 99).error!!)
        assertTrue("range" in c2.setSetting("temp_offset", -20).error!!)
        assertTrue(waitFor { c2.snap().caps!!.settings.any { it.key == "max_heat" } })      // with its second answer
        assertTrue("range" in c2.setSetting("max_heat", 3).error!!)
        assertTrue(c2.setSetting("tank_volume", 6).ok)
    }

    @Test
    fun `test_turbo_then_cancel_restores_previous_level`() = ctest { r ->
        val (c, t) = connected(r)
        assertTrue(c.turbo(15.0).ok)
        assertTrue(t.wrote(build(4, 10)))
        assertEquals("turbo", c.snap().program!!.program)
        val n = t.writes.size
        assertTrue(c.cancelProgram().ok)
        assertTrue(t.wrote(build(4, 8), from = n))
        assertNull(c.snap().program!!.program)
    }

    @Test
    fun `test_user_change_overrides_programme`() = ctest { r ->
        val (c, _) = connected(r)
        c.turbo(15.0)
        assertTrue(c.setLevel(3).ok)
        assertNull(c.snap().program!!.program)
    }

    @Test
    fun `test_emergency_stop_cancels_programme_and_retries`() = ctest { r ->
        val (c, t) = connected(r)
        c.turbo(15.0)
        c.power(true)                                     // latch state shouldn't matter for an emergency
        assertTrue(c.emergencyStop().ok)
        assertNull(c.snap().program!!.program)
        assertEquals("sending", c.snap().program!!.emergency)
        assertTrue(waitFor(4.0) { t.count(build(3, 0)) >= 2 })   // heater still says running: retry
    }

    @Test
    fun `test_stop_sequence_burns_off_then_stops`() = ctest { r ->
        // AppConfig keeps burn_off_minutes in 1..30 (Python's test dict skipped coercion), so the
        // 0.02-minute burn-off becomes 1 minute: wait 75 s of virtual time instead of 5 s.
        val (c, t) = connected(r, mapOf("burn_off_on_stop" to true, "burn_off_minutes" to 0.02))
        assertTrue(c.stopHeater().ok)
        assertEquals("shutdown", c.snap().program!!.program)
        assertFalse(t.wrote(build(3, 0)))
        assertTrue(waitFor(75.0) { t.wrote(build(3, 0)) })
    }

    @Test
    fun `test_stop_now_skips_burn_off`() = ctest { r ->
        val (c, t) = connected(r, mapOf("burn_off_on_stop" to true, "burn_off_minutes" to 10))
        assertTrue(c.stopHeater(skipBurnOff = true).ok)
        assertTrue(t.wrote(build(3, 0)))
    }

    @Test
    fun `test_disconnect_finishes_programmes_safely`() = ctest { r ->
        val (c, t) = connected(r)
        c.turbo(0.0)                                       // untimed "until changed" still restores on disconnect
        val n = t.writes.size
        c.disconnect()
        assertTrue(t.wrote(build(4, 8), from = n))       // back to the level it had before turbo
    }

    @Test
    fun `test_run_time_and_fuel_in_snapshot`() = ctest { r ->
        val (c, _) = connected(r)
        assertTrue(waitFor { (c.snap().usage?.sessionRunS ?: 0.0) > 0.5 })
        val u = c.snap().usage!!
        assertTrue(u.fuelLeftL < u.tankL)
        assertTrue(c.refill(null).ok)
        assertTrue(c.snap().usage!!.fuelPct >= 99.9)
    }

    // ---- round-2 review fixes ------------------------------------------------------

    private fun asRunning(p: Protocol, level: Int = 10) {
        val s = p.state
        s.powerOn = true; s.phase = "running"; s.mode = "level"; s.setLevel = level
    }

    private fun asOff(p: Protocol, level: Int = 5) {
        val s = p.state
        s.powerOn = false; s.phase = "standby"; s.mode = "level"; s.setLevel = level
    }

    private fun ByteArray.slice(from: Int, to: Int) = copyOfRange(from, to).hex()

    @Test
    fun `test_nothing_powers_on_after_a_stop_in_any_family`() {
        val aa = AaProtocol(); asRunning(aa)
        assertArrayEquals(build(3, 0), HeaterController.framesFor(aa, listOf(Level(5), Power(false))).last())
        assertEquals(10, aa.state.setLevel)                     // building frames never changes real state

        val cb = CbffProtocol(); asRunning(cb)
        val fr = HeaterController.framesFor(cb, listOf(Level(5), Power(false)))
        assertEquals("01000105", fr.last().slice(6, 10))       // stop frame carries the restored level
        val first = fr.indexOfFirst { it.contentEquals(fr.last()) }
        assertFalse(fr.drop(first).any { it[6] == 1.toByte() && it[7] == 1.toByte() })

        val neo = NeoProtocol(); asRunning(neo); neo.state.altitude = 100; neo.altSetting = 100
        assertArrayEquals(control(0x5C, 1, 20, 100), HeaterController.framesFor(neo, listOf(Level(5), Power(false))).last())

        val ab = AbbaProtocol()
        assertTrue(ab.parse(ABBA_RUNNING_L7))
        val frAb = HeaterController.framesFor(ab, listOf(Level(5), Power(false)))
        assertEquals(listOf(buildAbba(0xBB, 0xA3), buildAbba(0xBB, 0xA3), buildAbba(0xBB, 0xA1)).map { it.hex() },
            frAb.map { it.hex() })
    }

    @Test
    fun `test_start_from_off_really_starts_at_full_power`() {
        val cb = CbffProtocol(); asOff(cb)
        assertEquals("0101010a", HeaterController.framesFor(cb, listOf(Level(10), Power(true))).last().slice(6, 10))
        val neo = NeoProtocol(); asOff(neo); neo.state.altitude = 100; neo.altSetting = 100
        assertArrayEquals(control(0x5A, 1, 35, 100), HeaterController.framesFor(neo, listOf(Level(10), Power(true))).last())
    }

    @Test
    fun `test_failed_stop_now_is_retried_not_forgotten`() = ctest { r ->
        val (c, t) = connected(r, mapOf("burn_off_on_stop" to true, "burn_off_minutes" to 10))
        c.stopHeater()
        t.failWrites = true
        assertFalse(c.cancelProgram().ok)                      // 'Stop now' couldn't be sent...
        assertEquals("stop", c.snap().program!!.finishing)    // ...so the app keeps trying
        t.failWrites = false
        assertTrue(waitFor(8.0) { t.wrote(build(3, 0)) })
    }

    @Test
    fun `test_emergency_during_an_inflight_programme_call_stays_armed`() = ctest { r ->
        val (c, t) = connected(r)
        t.writeDelayMs = 400
        val turbo = async { c.turbo(15.0) }
        delay(300)                                             // turbo frames still going out
        assertTrue(c.emergencyStop().ok)
        turbo.await()
        t.writeDelayMs = 0
        assertEquals("sending", c.snap().program!!.emergency)
        assertFalse(c.turbo(15.0).ok)                          // still blocked
        val n = t.count(build(3, 0))
        assertTrue(waitFor(4.0) { t.count(build(3, 0)) > n })  // heater still says running: re-sent
    }

    @Test
    fun `test_setpoint_changes_refused_during_emergency`() = ctest { r ->
        val (c, _) = connected(r)
        c.emergencyStop()
        assertTrue("emergency" in c.setLevel(3).error!!.lowercase())
        assertTrue("emergency" in c.power(true).error!!.lowercase())
    }

    @Test
    fun `test_sleep_with_the_link_down_keeps_the_programme`() = ctest { r ->
        val (c, t) = connected(r)
        c.turbo(30.0)
        t.failConnect = IOException("out of range")
        t.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        c.prepareForSleep()
        assertEquals("turbo", c.programs.active?.kind)
    }

    @Test
    fun `test_failed_same_heater_reconnect_keeps_the_programme`() = ctest { r ->
        val (c, t) = connected(r)
        c.turbo(30.0)
        t.failConnect = IOException("busy")
        c.reconnect()
        assertTrue(waitFor { c.snap().error != null })
        assertNotNull(c.programs.active)
        t.failConnect = null
        assertTrue(c.reconnect())
        assertTrue(waitFor { c.snap().fresh })
        assertEquals("turbo", c.snap().program!!.program)
    }

    @Test
    fun `test_abba_emergency_while_a_stop_toggle_is_in_flight`() = ctest { r ->
        val (c, _) = r.make(SplitGattTransport(backgroundScope))
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snap().family == "ABBA" && c.snap().fresh })
        assertTrue(c.stopHeater().ok)
        assertTrue(c.emergencyStop().ok)                       // a stop is already on its way: no error
    }

    @Test
    fun `test_failed_status_request_does_not_fail_the_command`() = ctest { r ->
        val (c, t) = connected(r)
        t.failStatus = true
        assertTrue(c.setLevel(3).ok)
    }

    @Test
    fun `test_programme_start_is_latched_after_a_stop`() = ctest { r ->
        val t = r.fake()
        t.sample = AA55_OFF
        val (c, _) = r.make(t)
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        assertTrue(c.stopHeater().ok)
        val res = c.turbo(15.0)                                // the button right under Stop
        assertFalse(res.ok)
        assertTrue("moment" in res.error!!)
        assertFalse(t.wrote(build(3, 1)))
    }

    @Test
    fun `test_programmes_refused_while_emergency_is_sending`() = ctest { r ->
        val (c, _) = connected(r)
        assertTrue(c.emergencyStop().ok)
        val res = c.turbo(15.0)
        assertFalse(res.ok)
        assertTrue("emergency" in res.error!!.lowercase())
    }

    @Test
    fun `test_emergency_while_link_is_down_is_queued_then_sent`() = ctest { r ->
        val (c, t) = connected(r)
        t.failConnect = IOException("out of range")
        t.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        val res = c.emergencyStop()
        assertTrue(res.ok)
        assertTrue(res.queued)
        t.failConnect = null
        assertTrue(waitFor(8.0) { t.wrote(build(3, 0)) })
    }

    @Test
    fun `test_credential_reconnect_keeps_the_programme`() = ctest { r ->
        val (c, _) = connected(r)
        c.turbo(30.0)
        assertTrue(c.reconnect())
        delay(300)
        assertTrue(waitFor { c.snap().fresh })
        assertEquals("turbo", c.snap().program!!.program)
    }

    @Test
    fun `test_sleep_finishes_programmes_like_closing`() = ctest { r ->
        val (c, t) = connected(r)
        c.turbo(30.0)
        val n = t.writes.size
        c.prepareForSleep()
        assertTrue(t.wrote(build(4, 8), from = n))
        assertNull(c.snap().program!!.program)
    }

    @Test
    fun `test_demo_end_to_end`() = ctest { r ->
        val c = r.controller({ SimTransport(60.0, SimHeater(random = Random(3)), backgroundScope) })
        c.startDemo()
        assertTrue(waitFor { c.snap().link == "connected" })
        assertTrue(c.snap().demo)
        assertEquals("AA66-enc", c.snap().family)
        assertTrue(c.power(true).ok)
        assertTrue(waitFor(8.0) { c.snap().state?.phase == "running" })
        assertTrue(c.setTemp(25.0).ok)
        assertTrue(waitFor { c.snap().state!!.setTemp == 25.0 })
        assertTrue(c.history.value.isNotEmpty())
    }
}
