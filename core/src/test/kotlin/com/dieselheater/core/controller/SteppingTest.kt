package com.dieselheater.core.controller

import com.dieselheater.core.model.uuid16
import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.programs.ProgramEngine
import com.dieselheater.core.model.unhex
import com.dieselheater.core.protocols.buildHcalory
import com.dieselheater.core.protocols.hcaloryStatus
import com.dieselheater.core.protocols.buildAbba
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** A HeaterCC heater that takes one step at a time, shows it one reading late and stops at level [top]. */
private class SteppingAbba(
    scope: CoroutineScope, var mode: Int = 0, var value: Int = 4, val top: Int = 6, val on: Int = 1,
    var holdStatus: Boolean = false,
) : FakeTransport(scope) {
    var revealOnRetry = false
    private var shown = mode to value
    var lose = 0                                 // how many presses never reach the heater

    override fun chars(): Map<String, Set<String>> =
        mapOf(uuid16(0xFFF1) to setOf("notify"), uuid16(0xFFF2) to setOf("write"))

    override suspend fun write(uuid: String, data: ByteArray) {
        if (revealOnRetry && data.contentEquals(buildAbba(0xBB, 0xA3)) && steps().count { it == 0xA3 } == 1) {
            shown = mode to value
            holdStatus = false
        }
        writes += data.copyOf()
        when {
            lose > 0 && (data.contentEquals(buildAbba(0xBB, 0xA2)) || data.contentEquals(buildAbba(0xBB, 0xA3))) -> lose--
            data.contentEquals(buildAbba(0xBB, 0xA2)) -> value = minOf(top, value + 1)
            data.contentEquals(buildAbba(0xBB, 0xA3)) -> value = maxOf(1, value - 1)
            data.contentEquals(buildAbba(0xBB, 0xAC)) -> { mode = 0; value = 3 }   // the heater picks its own level
            data.contentEquals(buildAbba(0xCC, 0)) && !silent -> {
                val f = ABBA_RUNNING_L7.copyOf()
                f[4] = on.toByte(); f[5] = shown.first.toByte(); f[6] = shown.second.toByte()
                if (!holdStatus) shown = mode to value
                reply(f)
            }
        }
    }

    fun steps(): List<Int> = writes.filter { it[3] == 0xBB.toByte() }.map { it[4].toInt() and 0xFF }
}

private class SixLevelTransport(scope: CoroutineScope, val fdik: Boolean) : FakeTransport(scope) {
    private val poll = if (fdik) "aa5502cc00cd".unhex() else buildHcalory(0)
    private val up = if (fdik) "aa5503bb02bf".unhex() else buildHcalory(3)
    private val down = if (fdik) "aa5503bb03c0".unhex() else buildHcalory(4)
    var level = 3
    private var shown = 3
    val presses = mutableListOf<Int>()
    var withholdLevel = false
    var withholdPower = false
    var dropOnDown = false
    var dropOnUp = false
    var changeMode = false
    var off = false
    var stops = 0
    override fun chars() = mapOf(uuid16(0xFFF1) to setOf("notify"), uuid16(0xFFF2) to setOf("write"))

    override suspend fun write(uuid: String, data: ByteArray) {
        writes += data.copyOf()
        failConnect?.let { throw it }
        if (data.contentEquals(if (fdik) "aa5503bb01be".unhex() else buildHcalory(1))) {
            off = if (fdik) !off else true
            stops++
        } else if (data.contentEquals(up) || data.contentEquals(down)) {
            presses += level
            level = (level + if (data.contentEquals(up)) 1 else -1).coerceIn(1, 6)
            if ((dropOnDown && data.contentEquals(down)) || (dropOnUp && data.contentEquals(up))) {
                dropOnDown = false
                dropOnUp = false
                shown = level
                failConnect = java.io.IOException("out of range")
                onDisconnect!!()
            }
        } else if (data.contentEquals(poll)) {
            if (fdik) {
                if (!withholdPower) reply((if (off) "aa55bd00320cfa" else "aa55bd01320cfb").unhex())
                if (changeMode && presses.isNotEmpty()) reply("aa55dd011503f5".unhex())
                else if (!withholdLevel) reply("aa55dd000303e2".unhex().also {
                    it[4] = shown.toByte()
                    it[6] = (0xe2 + shown - 3).toByte()
                })
            } else reply(hcaloryStatus(state = if (off) 0 else 0x85, setting = shown))
            shown = level
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SteppingTest {
    @Test
    fun saved_restore_matches_address_not_display_name() {
        for (sameAddress in listOf(true, false)) ctest { r ->
            val engine = ProgramEngine { configOf(CFG) }
            val state = HeaterState(powerOn = true, phase = "running", mode = "level", setLevel = 8)
            engine.startTurbo(state, r.mono.now(), 5.0)
            state.setLevel = 10
            engine.cancel(state, r.mono.now())
            val store = MemoryProgramStore()
            store.save(SavedProgramme(SavedProgramme.VERSION, ADDR, "Test heater", r.wall(), r.mono.now(), engine.saveState()))
            val t = SteppingAbba(backgroundScope, value = 10, top = 10)
            val c = r.controller({ t }, programStore = store)
            if (!sameAddress) {
                assertFalse(c.connect("AA:BB:CC:DD:EE:01", "Test heater").ok)
                assertEquals(ADDR, store.saved?.address)
                assertTrue(t.writes.isEmpty())
            }
            assertTrue(c.connect(ADDR, "Test heater").ok)
            assertTrue(waitFor(10.0) { c.snapshot.value.fresh })
            assertTrue(waitFor(12.0) { t.value == 8 && c.snapshot.value.program?.finishing == null })
            assertEquals(listOf(0xA3, 0xA3), t.steps())
        }
    }

    @Test
    fun automatic_ramp_interruption() {
        for (interrupt in listOf("mode", "emergency", "cancel")) ctest { r ->
            val (c, t) = r.make(SixLevelTransport(backgroundScope, true), mapOf("burn_off_on_start" to true))
            t.off = true
            c.connect(ADDR)
            assertTrue(waitFor(12.0) { c.snapshot.value.state?.setLevel == 3 })
            t.changeMode = interrupt == "mode"
            kotlinx.coroutines.delay(2000)
            t.off = false
            assertTrue(waitFor(10.0) { t.presses == listOf(3) }) {
                "$interrupt presses=${t.presses} program=${c.snapshot.value.program} state=${c.snapshot.value.state}"
            }
            when (interrupt) {
                "emergency" -> {
                    assertTrue(c.emergencyStop().ok)
                    assertTrue(waitFor { t.off })
                }
                "cancel" -> {
                    assertTrue(c.cancelProgram().ok)
                    assertTrue(waitFor(18.0) { t.level == 3 && c.snapshot.value.program?.finishing == null })
                }
                else -> assertTrue(waitFor { c.snapshot.value.state?.mode == "temperature" })
            }
            kotlinx.coroutines.delay(1500)
            assertEquals(if (interrupt == "cancel") listOf(3, 4) else listOf(3), t.presses)
            assertEquals(if (interrupt == "emergency") 1 else 0, t.stops)
        }
    }

    @Test
    fun six_level_programme_round_trip() {
        for (family in listOf("FDIK", "HCALORY")) ctest { r ->
            val (c, t) = r.make(SixLevelTransport(backgroundScope, family == "FDIK"))
            c.connect(ADDR)
            assertTrue(waitFor(12.0) { c.snapshot.value.family == family && c.snapshot.value.state?.setLevel == 3 })
            assertTrue(c.turbo(5.0).ok)
            assertEquals(6, t.level)
            assertTrue(c.cancelProgram().ok)
            assertEquals(3, t.level)
            assertEquals(listOf(3, 4, 5, 6, 5, 4), t.presses)
        }
    }

    @Test
    fun restore_reconnect_after_first_decrement() {
        for (family in listOf("FDIK", "HCALORY")) ctest { r ->
            val (c, t) = r.make(SixLevelTransport(backgroundScope, family == "FDIK"))
            c.connect(ADDR)
            assertTrue(waitFor(12.0) { c.snapshot.value.family == family && c.snapshot.value.state?.setLevel == 3 })
            assertTrue(c.turbo(5.0).ok)
            t.dropOnDown = true
            assertFalse(c.cancelProgram().ok)
            assertTrue(waitFor { c.snapshot.value.link == "reconnecting" })
            assertEquals(5, t.level)
            assertEquals(listOf(3, 4, 5, 6), t.presses)
            assertFalse(c.connect("AA:BB:CC:DD:EE:01", "Other heater").ok)
            t.failConnect = null
            assertTrue(waitFor(25.0) {
                c.snapshot.value.fresh && t.level == 3 && c.snapshot.value.program?.finishing == null
            }, family)
            assertEquals(listOf(3, 4, 5, 6, 5, 4), t.presses)
        }
    }

    @Test
    fun shutdown_interrupted_on_first_increase() {
        for (family in listOf("FDIK", "HCALORY")) ctest { r ->
            val (c, t) = r.make(SixLevelTransport(backgroundScope, family == "FDIK"), mapOf("burn_off_on_stop" to true))
            c.connect(ADDR)
            assertTrue(waitFor(12.0) { c.snapshot.value.family == family && c.snapshot.value.state?.setLevel == 3 })
            t.dropOnUp = true
            c.stopHeater()
            assertTrue(waitFor { c.snapshot.value.link == "reconnecting" })
            assertEquals(listOf(3), t.presses)
            assertEquals(0, t.stops)
            t.failConnect = null
            assertTrue(waitFor(16.0) { t.off && c.snapshot.value.program?.finishing == null }) {
                "$family stops=${t.stops} link=${c.snapshot.value.link} state=${c.snapshot.value.program} " +
                    c.log.value.filter { it.dir == "error" || it.dir == "info" }.takeLast(8).map { it.note }
            }
            assertEquals(1, t.stops)
            assertEquals(listOf(3), t.presses)
        }
    }

    @Test
    fun fdik_reconnect_after_panel_stop() = checkPowerReport(true)

    @Test
    fun fdik_reconnect_still_running() = checkPowerReport(false)

    private fun checkPowerReport(panelOff: Boolean) = ctest { r ->
        val (c, t) = r.make(SixLevelTransport(backgroundScope, true))
        c.connect(ADDR)
        assertTrue(waitFor(12.0) { c.snapshot.value.family == "FDIK" && c.snapshot.value.state?.setLevel == 3 })
        val oldFrame = t.onFrame!!
        t.failConnect = java.io.IOException("gone")
        t.onDisconnect!!()
        assertTrue(waitFor { c.snapshot.value.link == "reconnecting" })
        assertTrue(c.emergencyStop().queued)
        t.off = panelOff
        t.withholdPower = true
        t.failConnect = null
        assertTrue(waitFor { c.snapshot.value.link == "connected" })
        oldFrame("aa55bd01320cfb".unhex())
        kotlinx.coroutines.delay(1_600)
        assertEquals(0, t.stops)
        assertEquals("sending", c.snapshot.value.program?.emergency)
        t.withholdPower = false
        assertTrue(waitFor(10.0) { c.snapshot.value.program?.emergency == "confirmed" })
        assertEquals(if (panelOff) 0 else 1, t.stops)
        assertTrue(t.off)
    }

    @Test
    fun fdik_phase_alone_cannot_confirm_a_press() = ctest { r ->
        val (c, t) = r.make(SixLevelTransport(backgroundScope, true))
        c.connect(ADDR)
        assertTrue(waitFor(12.0) { c.snapshot.value.family == "FDIK" && c.snapshot.value.state?.setLevel == 3 })
        t.withholdLevel = true
        assertFalse(c.turbo(5.0).ok)
        assertEquals(listOf(3), t.presses)
    }

    private suspend fun kotlinx.coroutines.test.TestScope.ready(c: HeaterController) {
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snapshot.value.family == "ABBA" && c.snapshot.value.fresh })
    }

    @Test
    fun `delayed restore reports first step only at retry`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 9, top = 10))
        ready(c)
        assertTrue(c.turbo(5.0).ok)
        t.holdStatus = true
        t.revealOnRetry = true
        assertTrue(c.cancelProgram().ok)
        assertEquals(9, t.value, t.steps().toString())
    }

    @Test
    fun `two lost presses can recover after higher reading`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 5, top = 10))
        ready(c)
        t.lose = 2
        assertFalse(c.turbo(5.0).ok)
        assertEquals(1 to 5, c.snapshot.value.caps!!.levelRange)
        t.value = 6
        assertTrue(waitFor(5.0) { c.snapshot.value.caps!!.levelRange == 1 to 10 })
    }

    @Test
    fun `levels are stepped one at a time and confirmed`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope))
        ready(c)
        assertTrue(c.setLevel(6).ok)
        assertEquals(listOf(0xA2, 0xA2), t.steps())
        assertEquals(6, t.value)
    }

    @Test
    fun `a level after a mode change starts from the heater's own level`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, mode = 1, value = 22))
        ready(c)
        assertTrue(c.setLevel(2).ok)
        assertEquals(listOf(0xAC, 0xA3), t.steps())
    }

    @Test
    fun `stepping stops at the heater's highest level`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 5))
        ready(c)
        val res = c.setLevel(9)
        assertFalse(res.ok)
        assertEquals("The heater stopped at level 6, which may be its highest.", res.error)
        assertEquals(listOf(0xA2, 0xA2), t.steps())
        assertEquals(1 to 6, c.snapshot.value.caps!!.levelRange)
    }

    @Test
    fun `no step while the heater is off`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 0, on = 0))
        ready(c)
        assertEquals("Start the heater before changing its level.", c.setLevel(3).error)
        assertTrue(t.steps().isEmpty())
    }

    @Test
    fun `a new command replaces a level still being stepped`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 1, top = 10))
        ready(c)
        val first = r.ts.backgroundScope.async { c.setLevel(10) }
        assertTrue(waitFor(10.0) { t.value >= 3 })
        assertTrue(c.setLevel(2).ok)
        assertTrue(first.await().ok)
        assertEquals(2, t.value)
    }

    @Test
    fun `an emergency stop ends the stepping`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 1, top = 10))
        ready(c)
        val first = r.ts.backgroundScope.async { c.setLevel(10) }
        assertTrue(waitFor(10.0) { t.value >= 3 })
        c.emergencyStop()
        assertEquals(CANCELLED_BY_EMERGENCY, first.await().error)
        val at = t.value
        waitFor(3.0) { false }
        assertEquals(at, t.value)
        assertEquals(1, t.steps().count { it == 0xA1 })          // one toggle, never repeated blindly
    }

    @Test
    fun `burn off gives up when the reading never moves`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 4, top = 10, holdStatus = true))
        ready(c)
        val result = c.burnOffNow(1.0)
        assertFalse(result.ok)
        assertEquals(listOf(0xA2, 0xA2), t.steps())       // one more try, in case the first was lost
    }

    @Test
    fun `no reply does not cause another press`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 4, top = 10))
        ready(c)
        t.silent = true
        assertFalse(c.turbo(5.0).ok)
        assertEquals(listOf(0xA2), t.steps())
        assertNull(c.snapshot.value.program?.program)
    }

    @Test
    fun `stop still goes out if the shutdown burn stalls`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 4, top = 10, holdStatus = true),
            mapOf("burn_off_on_stop" to true))
        ready(c)
        assertTrue(c.stopHeater().ok)
        assertEquals(listOf(0xA2, 0xA2, 0xA1), t.steps())
    }

    @Test
    fun `a restore waits for readings and then finishes`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 8, top = 10))
        ready(c)
        assertTrue(c.turbo(5.0).ok)
        t.silent = true
        assertFalse(c.cancelProgram().ok)
        waitFor(8.0) { false }
        assertEquals(listOf(0xA2, 0xA2, 0xA3), t.steps())         // no reading, no second press
        t.silent = false
        assertTrue(waitFor(20.0) { c.snapshot.value.program?.finishing == null })
        assertEquals(8, t.value)
    }

    @Test
    fun `turbo on a heater with fewer levels runs and restores`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 5, top = 8))
        ready(c)
        assertTrue(c.turbo(5.0).ok)
        assertEquals(8, t.value)
        assertEquals("turbo", c.snapshot.value.program?.program)
        assertEquals(1 to 8, c.snapshot.value.caps!!.levelRange)
        assertTrue(c.cancelProgram().ok)
        assertEquals(5, t.value)
        val before = t.steps().size
        assertTrue(c.turbo(5.0).ok)                               // the limit is known now
        assertEquals(listOf(0xA2, 0xA2, 0xA2), t.steps().drop(before))
    }

    @Test
    fun `turbo from the highest level works once the limit is known`() = ctest { r ->
        val (c, _) = r.make(SteppingAbba(r.ts.backgroundScope, value = 8, top = 8))
        ready(c)
        assertTrue("may be its highest" in c.turbo(5.0).error.orEmpty())
        assertTrue(c.turbo(5.0).ok)
    }

    @Test
    fun `a lost press on the way up or back is sent again`() {
        for (up in listOf(true, false)) ctest { r ->
            val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 8, top = 10))
            ready(c)
            if (up) t.lose = 1
            assertTrue(c.turbo(5.0).ok)
            assertEquals(10, t.value)
            if (!up) t.lose = 1
            assertTrue(c.cancelProgram().ok)
            assertEquals(8, t.value)
        }
    }

    @Test
    fun `turbo reaches level ten and confirms restore`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 4, top = 10))
        ready(c)
        assertTrue(c.turbo(0.0).ok)
        assertEquals(10, t.value)
        assertEquals(10, c.snapshot.value.state?.setLevel)
        assertTrue(c.cancelProgram().ok)
        assertEquals(4, t.value)
        assertEquals(4, c.snapshot.value.state?.setLevel)
    }

    @Test
    fun `emergency cancels burn off during its ramp`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 1, top = 10))
        ready(c)
        val ramp = r.ts.backgroundScope.async { c.burnOffNow(1.0) }
        assertTrue(waitFor(10.0) { t.value >= 3 })
        c.emergencyStop()
        assertEquals(CANCELLED_BY_EMERGENCY, ramp.await().error)
        val at = t.value
        assertTrue(at < 10)
        waitFor(3.0) { false }
        assertEquals(at, t.value)
        assertEquals(1, t.steps().count { it == 0xA1 })
    }
}

/** An FDIK heater whose link refuses the first [refuse] presses of its one start/stop button. */
private class RefusingButton(scope: CoroutineScope, val refuse: Int) : FakeTransport(scope) {
    var on = true
    var tried = 0
    override fun chars() = mapOf(uuid16(0xFFF1) to setOf("notify"), uuid16(0xFFF2) to setOf("write"))
    override suspend fun write(uuid: String, data: ByteArray) {
        if (data.contentEquals("aa5503bb01be".unhex())) {
            if (++tried <= refuse) throw java.io.IOException("Characteristic write could not be started")
            on = !on
        } else if (data.contentEquals("aa5502cc00cd".unhex())) {
            reply((if (on) "aa55bd01320cfb" else "aa55bd00320cfa").unhex())
            reply("aa55dd000303e2".unhex())
        }
    }
}

/** A press must wait for the last one; that waiting used to use up the tries, and the heater stayed on. */
class OneButtonStopTest {
    private fun stop(refuse: Int, after: (String?, RefusingButton) -> Unit) = ctest { r ->
        val (c, t) = r.make(RefusingButton(backgroundScope, refuse))
        c.connect(ADDR)
        assertTrue(waitFor(12.0) { c.snapshot.value.family == "FDIK" && c.snapshot.value.state?.setLevel == 3 })
        c.emergencyStop()
        assertTrue(waitFor(60.0) { c.snapshot.value.program?.emergency in setOf("confirmed", "failed") })
        after(c.snapshot.value.program?.emergency, t)
    }

    @Test
    fun `an emergency stop gets through after three refused presses`() = stop(3) { state, t ->
        assertEquals("confirmed", state)
        assertFalse(t.on)
        assertEquals(4, t.tried)
    }

    @Test
    fun `it says so after five real presses`() = stop(99) { state, t ->
        assertEquals("failed", state)
        assertEquals(5, t.tried)
    }
}
