package com.dieselheater.core.controller

import com.dieselheater.core.config.AppConfig
import com.dieselheater.core.usage.MemoryUsageStore
import kotlinx.coroutines.test.TestScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** Your own name for each heater, and two heaters with the same Bluetooth name that must never be mixed up (tests/test_my_heaters.py). */
class MyHeatersTest {
    private val other = "AA:BB:CC:DD:EE:02"
    private val same = "BYD-1"
    private fun names(vararg n: Pair<String, String>) = JsonObject(n.associate { it.first to JsonPrimitive(it.second) })
    private fun keep(v: JsonElement) = AppConfig.coerce("heater_names", v, names("old" to "Old"))

    private suspend fun TestScope.go(c: HeaterController, address: String) {
        assertTrue(c.connect(address, same).ok)
        assertTrue(waitFor { c.snap().let { it.link == "connected" && it.fresh && it.device?.address == address } })
    }

    @Test
    fun names_are_cleaned_and_bad_ones_refused() {
        assertEquals(names(ADDR to "Van"), keep(names(ADDR to "  Van  ", other to "")))
        assertEquals(names(ADDR to "ab"), keep(names(ADDR to "a\n“b”\u007f")))
        assertEquals(names(ADDR to "x".repeat(29)), keep(names(ADDR to "x".repeat(29) + " yz")))
        assertEquals(names(ADDR to "🔥".repeat(30)), keep(names(ADDR to "🔥".repeat(31))))      // counted as Windows does, and never cut in half
        assertEquals(names(), keep(JsonObject(mapOf(ADDR to JsonPrimitive(5), "" to JsonPrimitive("x"), other to JsonNull))))
        assertEquals(50, (keep(JsonObject((0..59).associate { "$it" to JsonPrimitive("n") })) as JsonObject).size)
        for (bad in listOf(JsonNull, JsonPrimitive("Van"), JsonPrimitive(3))) assertEquals(names("old" to "Old"), keep(bad))
    }

    @Test
    fun names_survive_a_restart() {
        val cfg = AppConfig.load(null).apply { set("heater_names", names(ADDR to "Van", other to "Workshop")) }
        assertEquals(mapOf(ADDR to "Van", other to "Workshop"), AppConfig.load(cfg.toJson()).heaterNames)
        assertEquals(emptyMap<String, String>(), AppConfig.load("""{"heater_names": ["Van"]}""").heaterNames)
    }

    @Test
    fun two_heaters_with_one_bluetooth_name_keep_their_own_records() = ctest { r ->
        val t = mapOf(ADDR to r.fake(), other to r.fake())
        val file = MemoryUsageStore()                          // one file holds every heater, as in the app
        val c = r.controller({ t.getValue(it) }, mapOf("heater_names" to names(ADDR to "Van", other to "Workshop")),
            usageStoreFor = { file })
        go(c, ADDR)
        c.setTank(7.5)
        go(c, other)
        assertEquals(5.0, c.snap().usage!!.tankL)              // what every new heater starts with
        c.setTank(20.0)
        go(c, ADDR)
        assertEquals(7.5, c.snap().usage!!.tankL)
        go(c, other)
        assertEquals(20.0, c.snap().usage!!.tankL)
        assertEquals(setOf(ADDR, other), file.read()!!.keys)
    }

    @Test
    fun renaming_one_heater_leaves_the_other_and_the_connection_alone() = ctest { r ->
        val t = mapOf(ADDR to r.fake(), other to r.fake())
        val c = r.controller({ t.getValue(it) }, mapOf("heater_names" to names(ADDR to "Van", other to "Workshop")))
        go(c, ADDR)
        assertEquals("Van", c.snap().ownName)
        val got = c.setConfig(JsonObject(mapOf("heater_names" to names(ADDR to "Boat", other to "Workshop"))))
        assertEquals(names(ADDR to "Boat", other to "Workshop"), got.config["heater_names"])
        assertNull(got.notice)
        assertEquals("Boat", c.snap().ownName)
        assertEquals(1, t.getValue(ADDR).connects)
        assertEquals(DeviceRef(ADDR, same), c.snap().device)   // what the heater calls itself stays as it was
        c.setConfig(JsonObject(mapOf("heater_names" to names(other to "Workshop"))))
        assertNull(c.snap().ownName)
    }

    @Test
    fun your_names_are_in_messages_but_not_in_what_you_share() = ctest { r ->
        val a = r.fake()
        val b = r.fake()
        val c = r.controller({ if (it == ADDR) a else b }, mapOf("heater_names" to names(ADDR to "Fred's van", other to "Workshop")),
            programStore = MemoryProgramStore())
        go(c, ADDR)
        assertTrue(c.turbo(5.0).ok)
        a.sample = AA55_L10
        assertTrue(waitFor { c.snap().state?.setLevel == 10 })
        a.failConnect = java.io.IOException("away")
        a.onDisconnect!!()
        assertTrue(waitFor { c.snap().link == "reconnecting" })
        val res = c.connect(other, same)
        assertFalse(res.ok)
        assertTrue("“Fred's van”" in res.error!! && "Workshop" !in res.error!!, res.error)
        assertTrue(b.writes.isEmpty())
        assertTrue("Fred's van" in c.snap().error!!)
        val report = c.supportReport("1", "x", "Android")
        val log = c.exportLogText()
        assertTrue("Cannot switch heaters. [heater] " in log && "Cannot switch heaters. [heater] " in report)
        for (text in listOf(log, report, c.log.value.joinToString { it.note })) assertFalse("Fred" in text || "Workshop" in text)
    }
}

private fun HeaterController.snap(): Snapshot = snapshot.value
