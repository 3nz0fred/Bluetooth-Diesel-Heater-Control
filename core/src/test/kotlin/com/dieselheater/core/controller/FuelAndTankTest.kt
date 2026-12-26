package com.dieselheater.core.controller

import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.model.heaterTank
import com.dieselheater.core.usage.UsageTracker
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** Adding fuel, filling the tank, and the heater's own tank size and gauge. The same cases as tests/test_fuel_and_tank.py. */
class FuelAndTankTest {
    private fun burntOneLitre() = UsageTracker(null, "a").apply {
        setTank(20.0); setFuelLeft(20.0); setRates(1.0, 1.0)
        for (i in 0 until 365) update(HeaterState(phase = "running", gear = 10), i * 10.0)
        assertEquals(1.0, usedSinceRefill, 0.02)
    }

    @Test
    fun `fuel added on the way counts when the tank is filled`() {
        val a = burntOneLitre()
        val b = burntOneLitre()
        a.refill(1.2)
        b.addFuel(0.7)
        b.refill(0.5)                                          // the same 1.2 litres, in two goes
        assertEquals(a.factor, b.factor, 1e-9)
        assertTrue(a.factor > 1.05)
        val c = burntOneLitre()
        c.addFuel(0.7)
        c.refill(null)                                         // full, but nobody knows how much that took
        assertEquals(1.0, c.factor)
        assertEquals(20.0, c.fuelLeftL)
    }

    @Test
    fun `the heater's own tank size`() {
        assertEquals("tank_volume" to 20.0, heaterTank(mapOf("tank_volume" to 4)))
        assertEquals("neo_tank" to 15.0, heaterTank(mapOf("neo_tank" to 4)))
        assertNull(heaterTank(mapOf("tank_volume" to 0)))
        assertNull(heaterTank(null))
    }

    @Test
    fun `a Neo gets the tank size it has, and its gauge set when the tank is filled`() = ctest { r ->
        val (c, t) = r.make(NeoTransport(backgroundScope, byteArrayOf(0, 1, 8, 36, 10, 50, 1, 1, 1, 1, 1, 1, 0, 0, 1)))
        c.connect(ADDR)
        assertTrue(waitFor(8.0) { c.snapshot.value.fresh && "neo_tank" in c.snapshot.value.state!!.settings })
        assertEquals(5.0, c.snapshot.value.usage!!.tankL)      // a new heater starts with its own size
        fun sent(head: Int) = t.writes.filter { it[0] == head.toByte() && it[1] == 0x12.toByte() }

        assertTrue(c.setTank(12.0).ok)
        assertEquals(12.0, c.snapshot.value.usage!!.tankL)
        assertEquals(0, sent(0x26).size)                       // it can't hold 12 L: the size stays in the app
        assertTrue(c.setTank(15.0).ok)
        assertEquals(listOf(4), sent(0x26).map { it[15].toInt() })

        assertTrue(c.setFuelLeft(3.0).ok)
        val before = t.writes.size
        assertTrue(c.addFuel(2.0).ok)
        assertEquals(5.0, c.snapshot.value.usage!!.fuelLeftL, 0.01)
        for (bad in listOf(0.0, -1.0, null, Double.NaN)) assertFalse(c.addFuel(bad).ok)
        assertTrue(t.writes.drop(before).all { it[0] == 0xA5.toByte() || it[0] == 0x29.toByte() })     // only polls
        assertTrue(c.refill(null).ok)
        assertEquals(15.0, c.snapshot.value.usage!!.fuelLeftL, 0.01)
        assertTrue(c.log.value.any { it.dir == "tx" && "reset_fuel" in it.note })
    }
}
