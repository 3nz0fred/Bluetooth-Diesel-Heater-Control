package com.dieselheater.core.controller

import com.dieselheater.core.model.uuid16
import com.dieselheater.core.protocols.build
import com.dieselheater.core.protocols.buildAbba
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** The link and the owed stop: what must hold when Bluetooth drops at the worst moment. */
class LinkSafetyTest {
    @Test
    fun stale_actions_cannot_target_another_heater() = ctest { r ->
        val a = r.fake()
        val b = r.fake()
        val c = r.controller({ if (it == ADDR) a else b }, cfg)
        c.connect(ADDR, "Heater")
        assertTrue(waitFor { c.snap().fresh })
        val owner = c.snap().device!!.address
        c.connect("B", "Heater")
        assertTrue(waitFor { c.snap().device?.address == "B" && c.snap().link == "connected" && c.snap().fresh })
        val mark = b.writes.size
        assertFalse(c.forHeater(owner) { it.turbo(5.0) }.ok)
        assertFalse(c.forHeater(owner) { it.burnOffNow() }.ok)
        assertFalse(c.forHeater(owner) { it.stopHeater() }.ok)
        assertFalse(c.forHeater(owner) { it.emergencyStop() }.ok)
        assertFalse(c.forHeater(owner) { it.cancelProgram() }.ok)
        assertFalse(c.forHeater(owner) { it.setTemp(21.0) }.ok)
        assertFalse(c.forHeater(owner) { it.disconnect() }.ok)
        assertFalse(c.forHeater(null) { it.stopHeater() }.ok)
        assertEquals(mark, b.writes.size)
        assertEquals("B", c.snap().device?.address)
        assertTrue(c.forHeater("B") { it.stopHeater() }.ok)
        assertTrue(b.wrote(stop, mark))
    }

    @Test
    fun automatic_burn_settings_do_not_follow_same_name_heater() = ctest { r ->
        val a = r.fake()
        val b = r.fake().apply { sample = AA55_OFF }
        var saved: Pair<Boolean, Boolean>? = null
        val c = r.controller({ if (it == ADDR) a else b },
            cfg + mapOf("last_device" to ADDR, "burn_off_on_start" to true, "burn_off_on_stop" to true),
            saveConfig = { saved = it.burnOffOnStart to it.burnOffOnStop })
        c.connect(ADDR, "Heater")
        assertTrue(waitFor { c.snap().fresh && c.snap().link == "connected" })
        assertEquals(true to true, saved)
        assertTrue(c.connect("B", "Heater").ok)
        assertTrue(waitFor { c.snap().device?.address == "B" && c.snap().state?.phase == "standby" })
        delay(1500)
        b.sample = AA55_SAMPLE
        assertTrue(waitFor { c.snap().state?.phase == "running" })
        delay(500)
        assertFalse(b.wrote(build(4, 10)))
        assertTrue(c.stopHeater().ok)
        assertTrue(b.wrote(stop))
        assertFalse(b.wrote(build(4, 10)))
        assertEquals(false to false, saved)
    }

    @Test
    fun pending_restore_survives_disconnect_until_original_confirms() = ctest { r ->
        val a = r.fake()
        val b = r.fake()
        val store = MemoryProgramStore()
        val c = r.controller({ if (it == ADDR) a else b }, cfg, programStore = store)
        c.connect(ADDR, "Heater")
        assertTrue(waitFor { c.snap().fresh })
        assertTrue(c.turbo(5.0).ok)
        a.sample = AA55_L10
        assertTrue(waitFor { c.snap().state?.setLevel == 10 })
        a.failConnect = gone
        a.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        assertFalse(c.connect("B", "Heater").ok)
        assertTrue(b.writes.isEmpty())
        a.failConnect = null
        assertTrue(waitFor(15.0) { c.snap().fresh })
        assertTrue(c.cancelProgram().ok)
        assertTrue(a.wrote(build(4, 8)))
        assertFalse(c.connect("B", "Heater").ok)
        assertTrue(c.disconnect().ok)
        assertFalse(c.connect("B", "Heater").ok)
        assertEquals(ADDR, store.saved?.address)
        assertTrue(b.writes.isEmpty())
        val mark = a.writes.size
        assertTrue(c.connect(ADDR, "Heater").ok)
        assertTrue(waitFor(12.0) { a.count(build(4, 8), from = mark) > 0 })
        a.sample = AA55_SAMPLE
        assertTrue(waitFor { c.snap().fresh && c.snap().program?.finishing == null })
        assertTrue(c.connect("B", "Heater").ok)
        assertTrue(waitFor { c.snap().device?.address == "B" && c.snap().fresh })
        assertFalse(b.wrote(build(4, 8)))
    }

    @Test
    fun emergency_during_switch_keeps_original_target() = ctest { r ->
        val a = r.fake()
        val b = r.fake()
        val c = r.controller({ if (it == ADDR) a else b }, cfg, programStore = MemoryProgramStore())
        c.connect(ADDR, "Heater")
        assertTrue(waitFor { c.snap().fresh })
        a.disconnectDelays += 2_000
        c.connect("B", "Heater")
        assertTrue(waitFor { a.disconnectsInProgress > 0 })
        c.emergencyStop()
        assertTrue(waitFor(12.0) { a.wrote(stop) || b.writes.isNotEmpty() })
        assertTrue(a.wrote(stop))
        assertTrue(b.writes.isEmpty())
        assertEquals(ADDR, c.snap().device?.address)
        a.sample = AA55_OFF
    }

    @Test
    fun pending_stop_blocks_switch_until_original_confirms() {
        for (kind in listOf("stop", "emergency", "shutdown")) ctest { r ->
            val a = r.fake()
            val b = r.fake()
            val store = MemoryProgramStore()
            val c = r.controller({ if (it == ADDR) a else b },
                cfg + ("burn_off_on_stop" to (kind == "shutdown")), programStore = store)
            c.connect(ADDR, "Heater")
            assertTrue(waitFor { c.snap().fresh })
            if (kind != "emergency") assertTrue(c.stopHeater().ok)
            if (kind != "stop") {
                if (kind == "shutdown") assertTrue(a.wrote(build(4, 10)))
                a.failConnect = gone
                a.onDisconnect!!()
                assertTrue(waitFor { c.snap().link == "reconnecting" })
            }
            if (kind == "emergency") assertTrue(c.emergencyStop().queued)
            val result = c.connect("B", "Heater")
            if (result.ok) {
                waitFor { c.snap().device?.address == "B" && c.snap().fresh }
                fail<Unit>("$kind switch accepted, device=${c.snap().device}, saved=${store.saved?.address}, other stop=${b.wrote(stop)}")
            }
            assertTrue("may still be running" in result.error.orEmpty())
            assertEquals(ADDR, c.snap().device?.address)
            assertEquals(ADDR, store.saved?.address)
            assertTrue(b.writes.isEmpty())
            a.failConnect = null
            assertTrue(waitFor(15.0) { c.snap().fresh })
            if (kind == "shutdown") assertTrue(c.stopHeater(true).ok)
            assertTrue(waitFor { a.wrote(stop) })
            a.sample = AA55_OFF
            delay(12_000)
            assertTrue(c.connect("B", "Heater").ok)
            assertTrue(waitFor { c.snap().device?.address == "B" && c.snap().fresh })
            assertFalse(b.wrote(stop))
        }
    }

    @Test
    fun disconnected_stop_survives_switch_attempt_and_restart() = ctest { r ->
        val store = MemoryProgramStore()
        val t = r.fake()
        val c = linked(r, store, t)
        assertTrue(c.stopHeater().ok)
        c.disconnect()
        assertEquals(ADDR, store.saved?.address)
        assertFalse(c.connect("B", "Heater").ok)
        c.shutdown()
        val mark = t.writes.size
        val next = r.controller({ t }, cfg, programStore = store)
        assertTrue(next.resumeSaved())
        assertTrue(waitFor(12.0) { t.wrote(stop, from = mark) })
        t.sample = AA55_OFF
    }

    private val cfg = mapOf("poll_interval_s" to 1.0, "reconnect_min_s" to 0.05)
    private val stop = build(3, 0)
    private val gone = TransportException(TransportException.Kind.FAILED, "out of range")
    private fun HeaterController.snap() = snapshot.value

    private suspend fun TestScope.linked(r: Rig, store: MemoryProgramStore, t: FakeTransport = r.fake()): HeaterController {
        val c = r.controller({ t }, cfg, programStore = store)
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        return c
    }

    @Test
    fun `timed turbo survives swiping the app away and the service being destroyed`() = ctest { r ->
        val store = MemoryProgramStore()
        val t = r.fake()
        val c = linked(r, store, t)
        assertTrue(c.turbo(15.0).ok)
        c.exit()
        c.shutdown()
        assertEquals("turbo", store.saved?.engine?.active?.kind)

        val c2 = r.controller({ t }, cfg, programStore = store)
        t.sample = AA55_L10
        val mark = t.writes.size
        delay(16 * 60_000L)
        assertTrue(c2.resumeSaved())
        assertTrue(waitFor(20.0) { t.wrote(build(4, 8), from = mark) }, "the user's level goes back")
    }

    @Test
    fun `failed connect after a disconnect keeps the saved programme`() = ctest { r ->
        val store = MemoryProgramStore()
        val t = r.fake()
        val c = linked(r, store, t)
        assertTrue(c.turbo(15.0).ok)
        c.disconnectKeepingEnding()
        t.failConnect = gone
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().link == "idle" && c.snap().error != null })
        assertEquals("turbo", store.saved?.engine?.active?.kind)
    }

    @Test
    fun `a drop while identifying the heater never ends connected without a protocol`() = ctest { r ->
        for (reconnectMs in listOf(0L, 300L, 1500L)) {
            val t = r.fake()
            t.silent = true
            val c = r.controller({ t }, cfg)
            c.connect(ADDR)
            assertTrue(waitFor { c.snap().link == "detecting" })
            delay(200)
            t.silent = false
            t.connectDelayMs = reconnectMs
            t.onDisconnect!!()
            delay(8_000)
            assertEquals("connected", c.snap().link)
            assertEquals("AA55", c.snap().family, "reconnect took $reconnectMs ms")
            assertNull(c.snap().error)
        }
    }

    @Test
    fun `a late first reply still identifies the heater`() = ctest { r ->
        val t = r.fake()
        t.silent = true
        val c = r.controller({ t }, cfg)
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().link == "detecting" })
        delay(3_000)                                     // the next family is being tried by now
        t.silent = false
        t.reply(AA55_SAMPLE)
        assertTrue(waitFor(3.0) { c.snap().family == "AA55" })
    }

    @Test
    fun `emergency stop is queued while connecting`() = ctest { r ->
        val t = r.fake(connectDelayMs = 500)
        val c = r.controller({ t }, cfg)
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().link == "connecting" })
        val res = c.emergencyStop()
        assertTrue(res.ok && res.queued)
        assertTrue(waitFor { t.wrote(stop) })
    }

    @Test
    fun `emergency stop pressed while connecting waits for a heater that is out of reach`() = ctest { r ->
        val t = r.fake(connectDelayMs = 500, failConnect = gone)
        val c = r.controller({ t }, cfg)
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().link == "connecting" })
        assertTrue(c.emergencyStop().ok)
        delay(2_000)
        t.failConnect = null
        assertTrue(waitFor(20.0) { t.wrote(stop) })
    }

    @Test
    fun `emergency stop is resent and the link renewed when the heater goes quiet`() = ctest { r ->
        val (c, t) = r.make(cfg)
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        t.silent = true
        val connects = t.connects
        assertTrue(c.emergencyStop().ok)
        delay(3_500)
        assertTrue(t.count(stop) >= 2, "sent ${t.count(stop)} times")
        assertTrue(waitFor(6.0) { t.connects > connects })
    }

    /** HeaterCC: running in turbo; every frame is recorded, status only on request. */
    private class Abba(scope: CoroutineScope) : FakeTransport(scope) {
        init { sample = ABBA_RUNNING_L7 }
        override fun chars() = mapOf(uuid16(0xFFF1) to setOf("notify"), uuid16(0xFFF2) to setOf("write"))
        override suspend fun write(uuid: String, data: ByteArray) {
            writes += data.copyOf()
            // Confirm each Turbo increment. Leave the restore pending for the emergency race.
            if (data.contentEquals(buildAbba(0xBB, 0xA2))) sample = sample.copyOf().also { it[6]++ }
            if (data.contentEquals(buildAbba(0xCC, 0))) reply(sample)
        }
    }

    @Test
    fun `HeaterCC emergency during a normal stop sends the toggle at once`() = ctest { r ->
        val toggle = buildAbba(0xBB, 0xA1)
        val (c, t) = r.make(Abba(backgroundScope), cfg)
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        assertTrue(c.turbo(0.0).ok)
        t.sample = ABBA_RUNNING_L7.copyOf().also { it[6] = 10 }
        assertTrue(waitFor { c.snap().state?.setLevel == 10 })
        backgroundScope.launch { c.stopHeater() }
        delay(100)                                       // the level steps are still going out
        val mark = t.count(toggle)
        c.emergencyStop()
        assertEquals(mark + 1, t.count(toggle))
        delay(3_000)
        assertEquals(mark + 1, t.count(toggle), "never a second toggle on top of it")
    }
}
