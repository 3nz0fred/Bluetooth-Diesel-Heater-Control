package com.dieselheater.core.controller

import com.dieselheater.core.model.unhex
import com.dieselheater.core.model.uuid16
import kotlinx.coroutines.CoroutineScope
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** An FDIK heater in standby: one start/stop button, levels in steps, no settings but the pump button. */
private class FdikStandby(scope: CoroutineScope) : FakeTransport(scope) {
    override fun chars(): Map<String, Set<String>> = mapOf(uuid16(0xFFF1) to setOf("notify"), uuid16(0xFFF2) to setOf("write"))
    override suspend fun write(uuid: String, data: ByteArray) {
        writes += data.copyOf()
        reply("aa55bd00320cfa".unhex())
        reply("aa55dd000303e2".unhex())
    }
}

/** No command may be sent for something the heater lacks (tests/test_unsupported.py does the same for every type). */
class UnsupportedTest {
    private val settings = listOf("tank_volume", "pump_type", "language", "temp_offset", "backlight", "co_shutoff", "rf433", "neo_glow", "prime_seconds", "max_heat")

    private fun nothingIsSent(heater: (CoroutineScope) -> FakeTransport) = ctest { r ->
        val (c, t) = r.make(heater(r.ts.backgroundScope), mapOf("auto_sync_clock" to false))
        c.connect(ADDR)
        assertTrue(waitFor(20.0) { c.snapshot.value.fresh && c.snapshot.value.state?.powerOn != null })
        val caps = c.snapshot.value.caps!!
        val calls = linkedMapOf<String, suspend () -> CmdResult>("prime" to { c.primePump(true) }, "timers" to { c.setTimers(emptyList()) },
            "scene" to { c.scene("start", 1) }, "factory reset" to { c.factoryReset() })
        for (k in settings - caps.settings.map { it.key }.toSet()) calls["setting $k"] = { c.setSetting(k, 1) }
        for (m in listOf("level", "temperature", "ventilation", "start_stop", "cleaning", "boost") - caps.modes.toSet()) calls["mode $m"] = { c.setMode(m) }
        assertFalse(caps.supportsPriming || caps.timers != null || caps.scenes != null || caps.factoryReset)
        assertTrue(calls.size > 12, "${calls.keys}")
        // polling goes on meanwhile: only what polling never sends counts
        waitFor(5.0) { false }
        val polls = t.writes.map { it.toList() }.toSet()
        for ((what, call) in calls) {
            val before = t.writes.size
            val res = call()
            val sent = t.writes.drop(before).filter { it.toList() !in polls }
            assertTrue(sent.isEmpty() && !res.ok, "$what sent ${sent.size}, answered $res")
        }
    }

    @Test
    fun `an older heater gets nothing it lacks`() = nothingIsSent { FakeTransport(it) }

    @Test
    fun `a one button heater gets nothing it lacks`() = nothingIsSent { FdikStandby(it) }
}
