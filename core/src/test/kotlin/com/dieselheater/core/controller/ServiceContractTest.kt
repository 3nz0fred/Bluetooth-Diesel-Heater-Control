package com.dieselheater.core.controller

import com.dieselheater.core.alerts.Alert
import com.dieselheater.core.alerts.AlertKind
import com.dieselheater.core.protocols.build
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** What the Android service needs from the controller beyond the snapshot (Task 13 carried items). */
@OptIn(ExperimentalCoroutinesApi::class)
class ServiceContractTest {
    private val cfg = mapOf("poll_interval_s" to 1.0, "reconnect_min_s" to 2.0)

    private fun HeaterController.snap() = snapshot.value

    private suspend fun TestScope.connectedWithStore(r: Rig, store: MemoryProgramStore): Pair<HeaterController, FakeTransport> {
        val t = r.fake()
        val c = r.controller({ t }, cfg, programStore = store)
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        return c to t
    }

    /** A turbo whose restore the heater never takes: exit gives up and leaves the failed ending saved. */
    private suspend fun TestScope.failedEndingExit(c: HeaterController, t: FakeTransport) {
        assertTrue(c.turbo(15.0).ok)
        t.sample = AA55_L10
        delay(2_000)
        assertEquals(ExitOutcome.WAITING_FOR_HEATER, c.exit())
        assertTrue(waitFor(60.0) { c.snap().link == "idle" })
    }

    @Test
    fun `alerts_flow_emits_programme_failed_even_when_snapshot_is_short_lived`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        val alerts = mutableListOf<Alert>()
        backgroundScope.launch { c.alerts.collect { alerts += it } }       // no snapshot collector at all
        delay(1)
        failedEndingExit(c, t)
        assertTrue(alerts.any { it.kind == AlertKind.PROGRAMME_FAILED &&
            it.text == "Couldn't set turbo back — heater still at level 10." }, "$alerts")
        assertEquals(1, alerts.count { it.kind == AlertKind.PROGRAMME_FAILED })
    }

    @Test
    fun `failed_ending_older_than_30_min_is_discarded_on_resume`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        failedEndingExit(c, t)
        assertEquals("failed", store.saved?.engine?.finishing?.state)

        // within 30 minutes of failing: tried again on the next start
        delay(20 * 60_000L)
        val t2 = r.fake()
        t2.sample = AA55_L10
        val c2 = r.controller({ t2 }, cfg, programStore = MemoryProgramStore(store.saved))
        assertTrue(c2.resumeSaved())

        // hours later the user may have changed the heater from its own panel: leave it alone
        delay(11 * 60_000L)
        val t3 = r.fake()
        val c3 = r.controller({ t3 }, cfg, programStore = store)
        assertFalse(c3.resumeSaved())
        assertNull(store.saved)
        delay(5_000)
        assertEquals(0, t3.connects)
        assertFalse(t3.wrote(build(4, 8)))
        assertEquals("idle", c3.snap().link)
    }

    @Test
    fun `disconnect_after_failed_ending_exit_clears_the_saved_file`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        failedEndingExit(c, t)
        assertNotNull(store.saved)                                          // kept for the next start...
        assertTrue(c.disconnect().ok)                                       // ...until the user disconnects
        assertNull(store.saved)
    }

    @Test
    fun `disconnect_after_reconnecting_following_a_failed_ending_exit_clears_the_saved_file`() = ctest { r ->
        val store = MemoryProgramStore()
        val (c, t) = connectedWithStore(r, store)
        failedEndingExit(c, t)
        t.sample = AA55_SAMPLE
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        assertTrue(c.disconnect().ok)
        assertEquals("idle", c.snap().link)
        assertNull(store.saved)
    }
}
