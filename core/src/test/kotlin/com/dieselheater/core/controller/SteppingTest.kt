package com.dieselheater.core.controller

import com.dieselheater.core.model.uuid16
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
    private var shown = mode to value

    override fun chars(): Map<String, Set<String>> =
        mapOf(uuid16(0xFFF1) to setOf("notify"), uuid16(0xFFF2) to setOf("write"))

    override suspend fun write(uuid: String, data: ByteArray) {
        writes += data.copyOf()
        when {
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

@OptIn(ExperimentalCoroutinesApi::class)
class SteppingTest {
    private suspend fun kotlinx.coroutines.test.TestScope.ready(c: HeaterController) {
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snapshot.value.family == "ABBA" && c.snapshot.value.fresh })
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
    fun `burn off aborts after an unchanged delayed status`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 4, top = 10, holdStatus = true))
        ready(c)
        val result = c.burnOffNow(1.0)
        assertFalse(result.ok)
        assertEquals(listOf(0xA2), t.steps())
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
        assertEquals(listOf(0xA2, 0xA1), t.steps())
    }

    @Test
    fun `automatic restore retry does not repeat an unconfirmed press`() = ctest { r ->
        val (c, t) = r.make(SteppingAbba(r.ts.backgroundScope, value = 9, top = 10))
        ready(c)
        assertTrue(c.turbo(5.0).ok)
        t.holdStatus = true
        assertFalse(c.cancelProgram().ok)
        waitFor(12.0) { false }
        assertEquals(listOf(0xA2, 0xA3), t.steps())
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
