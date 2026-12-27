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
