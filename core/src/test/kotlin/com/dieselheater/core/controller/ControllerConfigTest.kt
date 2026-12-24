package com.dieselheater.core.controller

import com.dieselheater.core.config.AppConfig
import com.dieselheater.core.protocols.AaProtocol
import com.dieselheater.core.sim.SimHeater
import com.dieselheater.core.sim.SimTransport
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.ZoneOffset
import kotlin.random.Random

/** R17: the controller owns api.py's set_config and export_log (the pywebview Api has no Android twin). */
class ControllerConfigTest {
    private fun HeaterController.snap() = snapshot.value

    @Test
    fun `test_changing_pin_while_connected_reconnects`() = ctest { r ->
        // port of tests/test_api.py
        var heaterPin = 1234
        val c = r.controller(
            { SimTransport(30.0, SimHeater(pin = heaterPin, random = Random(9)), backgroundScope) },
            base = mapOf("poll_interval_s" to 0.05),
            saveConfig = {},
        )
        c.startDemo()
        assertTrue(waitFor { c.snap().fresh })
        heaterPin = 4321                                       // the heater's PIN was changed on its own panel
        val out = c.setConfig(buildJsonObject { put("pin", "4321") })
        assertTrue("reconnect" in (out.notice ?: "").lowercase())
        assertFalse("notice" in out.config)
        assertFalse("notice" in c.config.toMap())
        assertTrue(waitFor { !c.snap().fresh })                // reconnecting with the new details...
        assertTrue(waitFor { c.snap().fresh })                 // ...and back up with the new PIN
    }

    @Test
    fun `set_config_coerces_saves_and_applies_options`() = ctest { r ->
        // from tests/test_api.py (end-to-end and validation tests)
        val saved = mutableListOf<AppConfig>()
        val t = r.fake()
        val c = r.controller({ t }, saveConfig = { saved += AppConfig.load(it.toJson()) })
        val out = c.setConfig(buildJsonObject {
            put("pin", "4321"); put("theme", "dark"); put("bogus", 1); put("poll_interval_s", "0.01")
            put("fan_only_opt_in", "yes"); put("low_fuel_pct", 2)
        })
        assertEquals(4321, out.config.getValue("pin").jsonPrimitive.int)
        assertEquals("dark", out.config.getValue("theme").jsonPrimitive.content)
        assertFalse("bogus" in out.config)
        assertEquals(JsonPrimitive(0.25), out.config["poll_interval_s"])   // clamped to a sane minimum
        assertEquals(JsonPrimitive(false), out.config["fan_only_opt_in"])  // only real booleans
        assertEquals(5, out.config.getValue("low_fuel_pct").jsonPrimitive.int)
        assertEquals(4321, saved.last().pin)
        assertNull(out.notice)                                 // no heater yet: nothing to reconnect

        assertNull(c.setConfig(buildJsonObject { put("pin", 1234) }).notice)   // the fake heater's PIN
        c.connect(ADDR)
        assertTrue(waitFor { c.snap().fresh })
        assertNull(c.setConfig(buildJsonObject { put("low_fuel_pct", 40); put("pin", "1234") }).notice)  // PIN unchanged
        assertEquals(40.0, c.usage!!.lowPct)                  // applyOptions pushed it to the live tracker
    }

    @Test
    fun `export_log_text_matches_windows_format`() = ctest { r ->
        // Golden text from the Windows Api.export_log (tools/gen_export_golden.py, stamps in UTC).
        fun golden(name: String) = javaClass.getResourceAsStream("/controller/export_log_$name.txt")!!
            .use { String(it.readBytes(), Charsets.UTF_8) }

        val entries = listOf(
            LogEntry(1, 1800000000.123, "info", "", "Connecting to BYD-1 (AA:BB:CC:DD:EE:FF)…"),
            LogEntry(2, 1800000000.5, "tx", "aa 55 0c 22 01 00 00 2f", "status request"),
            LogEntry(3, 1800000001.0456, "rx", "aa 55 00 01 03 03 e8 03 01 08 00 7e 00 c8 00 19 00 00", "status"),
            LogEntry(4, 1800000002.999, "error", "", "Poll failed: write failed"),
            LogEntry(5, 1800003599.0, "rx", "5a 25", ""),
        )
        val p = AaProtocol()
        assertTrue(p.parse(AA55_SAMPLE))
        p.state.settings = linkedMapOf("tank_volume" to 4, "temp_offset" to -2)
        p.state.info = linkedMapOf("Board" to "it's \"x\"")
        val connected = idleSnapshot().copy(
            device = DeviceRef(ADDR, "BYD-1"), familyLabel = "AirHeaterBLE (AA55)", state = p.state)

        // Python's AA codec keeps whole-degree temperatures as ints; HeaterState holds doubles.
        val expected = golden("connected")
            .replace("'cabin_temp': 25,", "'cabin_temp': 25.0,")
            .replace("'case_temp': 200,", "'case_temp': 200.0,")
        assertEquals(expected, formatExportLog(connected, entries, "Bluetooth Diesel Heater Control", "2.0.0", "36cab38", ZoneOffset.UTC))
        assertEquals(golden("idle"), formatExportLog(idleSnapshot(), entries, "Bluetooth Diesel Heater Control", "2.0.0", "36cab38", ZoneOffset.UTC))

        // and the live controller's export: header, then one line per log entry
        val (c, _) = connected(r)
        val text = c.exportLogText(zone = ZoneOffset.UTC)
        val lines = text.removeSuffix("\n").split("\n")
        assertEquals("Bluetooth Diesel Heater Control 1.0.0 (revision source) diagnostics log", lines[0])
        assertEquals("Device: {'address': '**:**:**:DD:EE:FF', 'name': '**:**:**:DD:EE:FF'}", lines[1])
        assertEquals("Protocol: AirHeaterBLE (AA55)", lines[2])
        assertTrue(lines[3].startsWith("State: {'power_on': True, 'phase': 'running',"), lines[3])
        assertEquals("", lines[4])
        assertEquals(c.log.value.size, lines.size - 5)
        assertTrue("status request" in text)

        // Credentials in TX frames (AA PIN, NEO password, CBFF plain handshake) are redacted
        val secretEntries = listOf(
            LogEntry(1, 1800000000.0, "tx", "aa 55 12 34 01 00 00 47", "aa"),
            LogEntry(2, 1800000001.0, "tx", "29 0d 5c 00 6b 00 1e 00 de ad be ef 01 00 00", "neo"),
            LogEntry(3, 1800000002.0, "tx", "fe aa 00 00 0b 00 06 00 22 0c e7", "cbff"),
            LogEntry(4, 1800000003.0, "tx", "00 02 00 01 00 01 00 0a 0c 00 00 05 01 04 03 02 01 1c", "hcalory pin"),
            LogEntry(5, 1800000004.0, "rx", "00 03 00 01 00 01 00 0b 0c 00 00 06 01 04 03 02 01 01 1e", "hcalory pin reply"),
            LogEntry(6, 1800000005.0, "error", "", "Connect to $ADDR failed"),
        )
        val redacted = formatExportLog(connected, secretEntries, zone = ZoneOffset.UTC)
        assertFalse("12 34" in redacted)
        assertFalse("de ad be ef" in redacted)
        assertFalse("22 0c e7" in redacted)
        assertFalse(ADDR in redacted)
        assertTrue("00 02 00 01 00 01 00 0a 0c 00 00 05 01 ** ** ** ** **" in redacted, redacted)
        assertTrue("00 03 00 01 00 01 00 0b 0c 00 00 06 01 ** ** ** ** 01 **" in redacted, redacted)
        assertTrue("aa 55 ** ** 01 00 00 **" in redacted, "the checksum gives the PIN away: $redacted")
        assertTrue("29 0d 5c 00 6b 00 1e 00 ** ** ** ** 01 ** **" in redacted, redacted)
    }

    private fun idleSnapshot() = Snapshot(
        seq = 0, link = "idle", demo = false, device = null, family = null, familyLabel = null, state = null,
        caps = null, statusAge = null, fresh = false, program = null, usage = null, devices = emptyList(),
        scanning = false, error = null,
    )

    @Test
    fun `logging_off_records_nothing_and_clears_the_log`() = ctest { r ->
        val c = r.controller(
            { SimTransport(30.0, SimHeater(random = Random(9)), backgroundScope) },
            base = mapOf("poll_interval_s" to 0.05),
            saveConfig = {},
        )
        c.startDemo()
        assertTrue(waitFor { c.snap().fresh })
        assertTrue(c.log.value.isNotEmpty())
        c.setConfig(buildJsonObject { put("diagnostics_log", false) })
        assertTrue(c.log.value.isEmpty(), "cleared on switching off")
        c.disconnect()
        c.startDemo()
        assertTrue(waitFor { c.snap().fresh })               // still working, just not recording
        assertTrue(c.log.value.isEmpty(), "${c.log.value}")
        c.setConfig(buildJsonObject { put("diagnostics_log", true) })
        c.disconnect()
        assertTrue(waitFor { c.log.value.isNotEmpty() })
    }
}
