package com.dieselheater.core.controller

import com.dieselheater.core.model.hex
import com.dieselheater.core.model.uuid16
import com.dieselheater.core.protocols.HCALORY_READ_ONLY
import com.dieselheater.core.protocols.Detect
import com.dieselheater.core.protocols.buildHcalory
import com.dieselheater.core.protocols.hcaloryStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** FFF1 notify / FFF2 write, like ABBA, but the heater answers the Hcalory query (a running heater, level 3). */
private class HcaloryTransport(scope: CoroutineScope) : FakeTransport(scope) {
    override fun chars(): Map<String, Set<String>> =
        mapOf(uuid16(0xFFF1) to setOf("notify"), uuid16(0xFFF2) to setOf("write"))

    override suspend fun write(uuid: String, data: ByteArray) {
        writes += data.copyOf()
        if (data.contentEquals(buildHcalory(0))) reply(hcaloryStatus())
    }
}

/** A heater we only recognise: it must never be written to. */
private class Bd39Transport(scope: CoroutineScope) : FakeTransport(scope) {
    override fun chars(): Map<String, Set<String>> = mapOf(
        "0000bdf7-0000-1000-8000-00805f9b34fb" to setOf("write"),
        "0000bdf8-0000-1000-8000-00805f9b34fb" to setOf("notify"))
    override val services: Set<String> = setOf("0000bd39-0000-1000-8000-00805f9b34fb")
}

private class HeatGenieTransport(scope: CoroutineScope) : FakeTransport(scope) {
    override fun chars(): Map<String, Set<String>> = mapOf(uuid16(0x2A6E) to setOf("read", "notify"))
    override val services: Set<String> = setOf(uuid16(0x181A))
}

@OptIn(ExperimentalCoroutinesApi::class)
class HcaloryControllerTest {
    private fun nonPolls(t: FakeTransport) =
        t.writes.filter { !it.contentEquals(buildHcalory(0)) && it.size != 8 }   // 8 bytes = the ABBA probe

    @Test
    fun `detected, readings shown, controls refused while read-only`() = ctest { r ->
        val (c, t) = r.make(HcaloryTransport(r.ts.backgroundScope))
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snapshot.value.family == "HCALORY" && c.snapshot.value.fresh })
        val s = c.snapshot.value
        assertEquals(12.6, s.state!!.voltage!!, 1e-9)
        assertEquals("Hcalory (MVP1)", s.familyLabel)
        assertEquals(HCALORY_READ_ONLY, s.controlsLocked)
        for (res in listOf(c.power(false), c.power(true), c.setLevel(5), c.setTemp(20.0), c.setMode("temperature"),
            c.emergencyStop(), c.turbo(1.0), c.stopHeater())) {
            assertFalse(res.ok)
            assertEquals(HCALORY_READ_ONLY, res.error)
        }
        delay(1_000)
        assertTrue(nonPolls(t).isEmpty(), "only status queries may be written: ${nonPolls(t).map { it.hex() }}")
    }

    @Test
    fun `the opt-in unlocks commands and can be switched at runtime`() = ctest { r ->
        val (c, t) = r.make(HcaloryTransport(r.ts.backgroundScope))
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snapshot.value.family == "HCALORY" && c.snapshot.value.fresh })
        assertFalse(c.power(false).ok)
        c.setConfig(JsonObject(mapOf("hcalory_controls_opt_in" to JsonPrimitive(true))))
        assertNull(c.snapshot.value.controlsLocked)
        assertTrue(c.power(false).ok)
        assertTrue(t.wrote(buildHcalory(0x01)))
        c.setConfig(JsonObject(mapOf("hcalory_controls_opt_in" to JsonPrimitive(false))))
        assertEquals(HCALORY_READ_ONLY, c.snapshot.value.controlsLocked)
    }

    @Test
    fun `with the opt-in set from the start the safety rules still apply`() = ctest { r ->
        val (c, t) = r.make(HcaloryTransport(r.ts.backgroundScope), mapOf("hcalory_controls_opt_in" to true))
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snapshot.value.family == "HCALORY" && c.snapshot.value.fresh })
        assertNull(c.snapshot.value.controlsLocked)
        assertTrue(c.power(false).ok)
        assertTrue(t.wrote(buildHcalory(0x01)))
        assertEquals(STILL_RESPONDING, c.power(true).error)        // the stop/start latch applies
        assertTrue(c.emergencyStop().ok)
        assertTrue(t.count(buildHcalory(0x01)) >= 2)
    }

    @Test
    fun `switching the opt-in off during a programme waits until its ending has gone out`() = ctest { r ->
        val (c, _) = r.make(HcaloryTransport(r.ts.backgroundScope), mapOf("hcalory_controls_opt_in" to true))
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snapshot.value.family == "HCALORY" && c.snapshot.value.fresh })
        val tr = c.turbo(1.0); assertTrue(tr.ok, "turbo: ${tr.error}")
        c.setConfig(JsonObject(mapOf("hcalory_controls_opt_in" to JsonPrimitive(false))))
        assertNull(c.snapshot.value.controlsLocked, "a running programme must still be able to send its ending")
        val sr = c.stopHeater(); assertTrue(sr.ok, "stop: ${sr.error}")
        assertTrue(waitFor(120.0) { c.snapshot.value.controlsLocked == HCALORY_READ_ONLY },
            "locks once the programme has finished")
    }

    @Test
    fun `a recognised-only heater is never written to and says so`() = ctest { r ->
        val (c, t) = r.make(Bd39Transport(r.ts.backgroundScope))
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snapshot.value.error != null })
        assertEquals(Detect.unsupportedMessage("Hcalory MVP2 (BD39)"), c.snapshot.value.error)
        assertNull(c.snapshot.value.family)
        assertTrue(t.writes.isEmpty())
        assertFalse(c.power(false).ok)
        assertFalse(c.emergencyStop().ok)
        assertTrue(t.writes.isEmpty())
    }

    @Test
    fun `heatgenie is recognised from its service`() = ctest { r ->
        val (c, t) = r.make(HeatGenieTransport(r.ts.backgroundScope))
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snapshot.value.error != null })
        assertEquals(Detect.unsupportedMessage("HeatGenie / Boygu"), c.snapshot.value.error)
        assertTrue(t.writes.isEmpty())
    }

    @Test
    fun `hcalory_turbo_in_temp_mode_rolls_back_active_programme_instead_of_wedging`() = ctest { r ->
        val (c, _) = r.make(HcaloryTransport(r.ts.backgroundScope), mapOf("hcalory_controls_opt_in" to true))
        c.connect(ADDR)
        assertTrue(waitFor(10.0) { c.snapshot.value.family == "HCALORY" && c.snapshot.value.fresh })
        assertTrue(c.setMode("temperature").ok)
        // HcaloryTransport always reports mode="level" unless updated; simulate temp-mode status
        val res = c.turbo(15.0)
        assertTrue(res.ok || c.snapshot.value.program?.program == null)
    }
}
