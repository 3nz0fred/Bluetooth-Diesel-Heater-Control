package com.dieselheater.app.ui

import com.dieselheater.app.ble.advertHex
import com.dieselheater.app.service.notificationModel
import com.dieselheater.app.service.snap
import com.dieselheater.core.model.Capabilities
import com.dieselheater.core.model.SettingSpec
import com.dieselheater.app.ui.components.phaseStep
import com.dieselheater.app.ui.components.programText
import com.dieselheater.app.ui.screens.hoursAtLevels
import com.dieselheater.app.ui.screens.isLowSupplyVoltage
import com.dieselheater.core.programs.ProgramStatus
import com.dieselheater.core.usage.UsageSnapshot
import com.dieselheater.core.model.Shown
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** Only what the connected heater can do is offered. */
class SupportedTest {
    @Test
    fun heating_levels_exclude_fan_and_unsupported_power_steps() {
        val c = Capabilities(listOf("level"), levelRange = 3 to 9, levelStep = 2)
        assertEquals(listOf(3, 5, 7, 9), heatingLevels(c, "running"))
        assertTrue(heatingLevels(c, "ventilation").isEmpty())
        assertTrue(heatingLevels(Capabilities(listOf("temperature")), "running").isEmpty())
        assertTrue(heatingLevels(null, "unknown").isEmpty())
    }

    @Test
    fun exchanger_availability_depends_on_decoder_not_current_value() {
        val caps = Capabilities(emptyList())
        val rows = checkNotNull(javaClass.getResourceAsStream("/reading-support.csv"))
            .bufferedReader().use { it.readLines().drop(1) }
        assertTrue(rows.isNotEmpty())
        for (row in rows) {
            val (family, supported) = row.split(',')
            assertEquals(supported.toBooleanStrict(), with(family, caps).hasExchanger, family)
        }
    }

    /** The samples the on-device tests use, read from the project (both apps hold the same table). */
    @Test
    fun each_heater_offers_what_the_shared_table_says() {
        val heaters = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .decodeFromString<Map<String, com.dieselheater.core.controller.Snapshot>>(java.io.File("src/androidTest/resources/heaters.json").readText())
        val lines = checkNotNull(javaClass.getResourceAsStream("/reading-support.csv")).bufferedReader().use { it.readLines() }
        val rows = lines.drop(1).map { lines[0].split(',').zip(it.split(',')).toMap() }.filter { it["sample"] != "" }
        assertEquals(heaters.keys, rows.map { it["sample"] }.toSet())
        for (row in rows) {
            val name = row["sample"]
            val s = heaters.getValue(name!!)
            val info = s.state!!.info
            assertEquals(row["family"], s.family, name)
            assertEquals(row["exchanger"].toBoolean(), s.hasExchanger, name)
            assertEquals(row["pump_hz"] == "yes", "Fuel pump" in info, name)
            assertEquals(row["fan_rpm"] == "yes", "Fan speed" in info, name)
            assertEquals(row["programmes"] == "yes", appRows(s).programmes, name)
            assertEquals(row["control"] == "read", s.controlsLocked != null, name)
            assertEquals(row["control"] == "stop", s.stopOnly != null, name)
            if (row["control"] == "full") {
                assertEquals(row["modes"]!!.split(' ').toSet(), s.caps!!.modes.toSet(), name)
                assertEquals(row["levels"], s.caps!!.levelRange.toList().joinToString("-"), name)
                assertEquals(row["level_by"] == "value", s.caps!!.absoluteLevel, name)
            }
        }
    }

    private val sync = SettingSpec("sync_clock", "Heater clock", "action")
    @Test
    fun turbo_choice_belongs_to_one_live_heater() {
        val s = with("AA55", Capabilities(listOf("level"))).copy(
            device = com.dieselheater.core.controller.DeviceRef("A", "Heater"))
        assertTrue(s.canPickTurbo("A"))
        assertFalse(s.canPickTurbo("B"))
        for (unavailable in listOf(s.copy(link = "reconnecting"), s.copy(fresh = false),
            s.copy(stopOnly = "restricted"), s.copy(controlsLocked = "locked"), s.copy(programmeEligibility = false))) {
            assertFalse(unavailable.canPickTurbo("A"))
            assertFalse(appRows(unavailable).programmes)
        }
    }
    private fun with(family: String, caps: Capabilities) = snap(link = "connected", phase = "running").copy(family = family, caps = caps)

    @Test
    fun `with no heater connected every app setting can be prepared`() {
        assertEquals(AppRows(fanOnly = true, pin = true, neoPassword = true, address = true, clockSync = true, programmes = true), appRows(EmptySnapshot))
    }

    @Test
    fun `a connected heater shows only its own`() {
        val level = listOf("level")
        assertFalse(appRows(with("CBFF", Capabilities(listOf("temperature", "ventilation")))).programmes)
        assertFalse(appRows(with("CBFF", Capabilities(level)).copy(programmeEligibility = false)).programmes)
        assertFalse(appRows(with("NEO", Capabilities(level)).copy(stopOnly = "restricted")).programmes)
        assertEquals(AppRows(fanOnly = true, pin = true, neoPassword = false, address = false, clockSync = false, programmes = true),
            appRows(with("AA66", Capabilities(level, credential = "pin", fanOptIn = true))))
        assertEquals(AppRows(fanOnly = false, pin = true, neoPassword = false, address = true, clockSync = true, programmes = true),
            appRows(with("CBFF", Capabilities(level, credential = "pin", settings = listOf(sync)))))
        assertEquals(AppRows(fanOnly = false, pin = false, neoPassword = true, address = false, clockSync = false, programmes = true),
            appRows(with("NEO", Capabilities(level, credential = "password"))))
        assertEquals(AppRows(fanOnly = false, pin = false, neoPassword = false, address = false, clockSync = false, programmes = false),
            appRows(with("CRONUS", Capabilities(emptyList()))))
    }

    private fun placed(settings: Map<String, Int>, vararg keys: String): SettingSections =
        settingSections(keys.map { SettingSpec(it, it, "bool", group = if (it == "pump_type") "installer" else "") }, settings)
    private fun List<PlacedSetting>.names() = map { (if (it.sub) "  " else "") + it.spec.key }

    /** The same cases as tests/test_settings_sections.py. */
    @Test
    fun `settings that depend on another follow it`() {
        val got = placed(mapOf("auto_start_stop" to 1, "co_shutoff" to 1), "temp_unit", "startup_temp_diff", "co_limit", "language", "sync_clock",
            "auto_start_stop", "co_shutoff", "shutdown_temp_diff", "pump_type", "timer_enabled", "altitude_correction", "high_altitude", "tank_volume")
        assertEquals(listOf("auto_start_stop", "  startup_temp_diff", "  shutdown_temp_diff", "high_altitude", "  altitude_correction",
            "co_shutoff", "  co_limit"), got.main.names())
        assertEquals(listOf("temp_unit", "language"), got.display.names())
        assertEquals(listOf("timer_enabled"), got.timer.names())
        assertEquals(listOf("pump_type"), got.installer.names())
    }

    @Test
    fun `they go while the other is off, but only if it is there to turn on`() {
        val off = mapOf("auto_start_stop" to 0, "co_shutoff" to 0, "high_altitude" to 0)
        assertEquals(listOf("auto_start_stop", "high_altitude", "  altitude_correction", "co_shutoff"),
            placed(off, "auto_start_stop", "startup_temp_diff", "shutdown_temp_diff", "co_shutoff", "co_limit", "high_altitude", "altitude_correction").main.names())
        assertEquals(listOf("startup_temp_diff", "shutdown_temp_diff"), placed(off, "startup_temp_diff", "shutdown_temp_diff").main.names())
        assertEquals(listOf("auto_start_stop", "something_new"), placed(emptyMap(), "something_new", "auto_start_stop").main.names())
    }

    @Test
    fun `the tank sizes are the heater's own`() {
        val neo = SettingSpec("neo_tank", "Fuel tank volume", "choice", (0..5).map { it to "$it" })
        assertEquals(listOf(5.0, 7.0, 9.0, 10.0, 15.0, 20.0), heaterTankSizes(listOf(sync, neo)))
        assertEquals(emptyList<Double>(), heaterTankSizes(listOf(sync)))
    }

    @Test
    fun `a fault or a password leaves only Stop`() {
        val s = with("HEATGENIE", Capabilities(listOf("level")))
        assertTrue(s.free && s.controllable)
        val locked = s.copy(stopOnly = "Clear the fault first.")
        assertTrue(locked.controllable)
        assertFalse(locked.free)
        assertFalse(s.copy(controlsLocked = "Readings only").free)
    }

    @Test
    fun `readings only when there is nothing to control`() {
        assertTrue(with("CRONUS", Capabilities(emptyList())).readingsOnly)
        assertFalse(with("AA55", Capabilities(listOf("level"))).readingsOnly)
        assertFalse(EmptySnapshot.readingsOnly)
    }

    @Test
    fun `the fan level is offered where the heater has one`() {
        assertTrue(hasLevel("level", "ABBA"))
        assertTrue(hasLevel("ventilation", "HCALORY12"))
        assertFalse(hasLevel("ventilation", "HCALORY"))
        assertFalse(hasLevel("temperature", "AA55"))
    }

    @Test
    fun `values are shown as people read them`() {
        assertEquals("4.5", settingText(SettingSpec("neo_pump_max", "x", "int", scale = 10), 45))
        assertEquals("5", settingText(SettingSpec("neo_pump_max", "x", "int", scale = 10), 50))
        assertEquals("7", settingText(SettingSpec("temp_offset", "x", "int"), 7))
        assertEquals("--", settingText(SettingSpec("temp_offset", "x", "int"), null))
        assertEquals("5.4", settingText(SettingSpec("temp_offset", "x", "int", unit = "C"), 3, Shown("F")))
        // a choice without a value says why; there is no "Unknown" to pick
        val tank = SettingSpec("neo_tank", "Tank", "choice", listOf(0 to "5 L", 1 to "20 L"))
        assertEquals(listOf("20 L", "Not reported yet", "Other (7)"), listOf(1, null, 7).map { choiceText(tank, it) })
        assertEquals("4.4 gal", choiceText(tank, 1, Shown(volumeUnit = "gal_uk")))
    }

    @Test
    fun `the programme card says what happens next`() {
        fun p(program: String? = null, left: Double? = null, total: Double? = null, then: String? = null, emergency: String? = null, finishing: String? = null) =
            ProgramStatus(program = program, reason = null, then = then, remainingS = left, totalS = total, emergency = emergency, finishing = finishing, cooldown = null)
        fun text(p: ProgramStatus, phase: String = "running", mode: String = "level", cooling: Boolean = false, connected: Boolean = true) =
            programText(p, cooling, phase, mode, connected)
        assertEquals("Full power, 10:00 left, then back to your previous level.", text(p("turbo", 600.0, 900.0)))
        assertEquals("Full power, 15:00 left, then back to your thermostat setting. The timer starts once the heater is fully lit.",
            text(p("turbo", 900.0, 900.0), phase = "ignition", mode = "temperature"))
        assertEquals("Full power until you change the setting.", text(p("turbo")))
        assertTrue("Switch it off at the heater" in text(p(emergency = "failed")))
        // a stop the heater hasn't confirmed never claims the fuel is off
        val near = text(p(emergency = "sending"))
        val away = text(p(emergency = "sending"), connected = false)
        assertTrue("until the heater confirms" in near && "uel is" !in near)
        assertTrue("may still be heating" in away && "as soon as it reconnects" in away && "uel is" !in away)
        assertTrue("may still be at full power" in text(p(finishing = "failed")))
        // time up, heater out of range: it isn't over, and the card says what is still to come
        val overdue = text(p("turbo", 0.0, 900.0, then = "restore"), connected = false)
        assertTrue("out of range" in overdue && "may still be at full power" in overdue && "puts your setting back as soon as it reconnects" in overdue, overdue)
        for (kind in listOf("burn_off", "shutdown")) assertTrue("stops the heater as soon as it reconnects" in text(p(kind, 0.0, 600.0, then = "stop"), connected = false))
        assertTrue("0:40 left" in text(p("turbo", 40.0, 900.0), connected = false))
        assertTrue("out of range" in text(p(finishing = "restore"), connected = false))
        assertTrue("The fan runs" in text(p(), phase = "cooldown", cooling = true))
        assertEquals(0, phaseStep("off"))
    }

    @Test
    fun `low supply knows a 24 V system`() {
        assertEquals(listOf(true, false, true, false), listOf(isLowSupplyVoltage(11.7), isLowSupplyVoltage(12.4), isLowSupplyVoltage(17.0), isLowSupplyVoltage(23.6)))
        assertTrue(isLowSupplyVoltage(15.0, is24 = true) && !isLowSupplyVoltage(0.0, is24 = true) && !isLowSupplyVoltage(null))
    }

    @Test
    fun `hours left at each level`() {
        val u = UsageSnapshot(0.0, 0.0, 20.0, 10.0, 50.0, null, null, 0.2, 0.5, 1.0, false)
        assertEquals(6, hoursAtLevels(u, 6).size)          // fewer levels: the highest is still full power
        assertEquals(hoursAtLevels(u).last(), hoursAtLevels(u, 6).last(), 1e-9)
        val sparse = hoursAtLevels(u, listOf(3, 5, 7, 9))
        assertEquals(listOf(50L, 33L, 25L, 20L), sparse.map { Math.round(it) })
        val h = hoursAtLevels(u)
        assertEquals(10, h.size); assertEquals(50.0, h[0], 1e-9); assertEquals(20.0, h[9], 1e-9)
        assertEquals("Not set", settingText(SettingSpec("timer_duration", "x", "int"), 0))
        assertEquals("No limit", settingText(SettingSpec("timer_duration", "x", "int"), 65535))
    }

    @Test
    fun `the notification uses the chosen unit`() {
        val s = snap(link = "connected", phase = "running", mode = "temperature", cabin = 20.0, setTemp = 22.0)
        assertTrue("20.0° → 22°" in notificationModel(s).text)
        assertTrue("68.0° → 72°" in notificationModel(s.copy(shown = Shown(tempUnit = "F"))).text)
    }

    @Test
    fun `maker data is written the way it goes over the air`() {
        assertEquals("4C000215" + "BD06AA", advertHex(mapOf(0x06BD to byteArrayOf(0xAA.toByte()), 0x004C to byteArrayOf(2, 0x15))))
        assertEquals("", advertHex(emptyMap()))
    }

    @Test
    fun `a fault has one number`() {
        assertEquals("Fault E-04", com.dieselheater.app.ui.components.faultTitle(4, "Fuel pump fault"))
        assertEquals("Fault", com.dieselheater.app.ui.components.faultTitle(4, "E03 - Ignition plug fault"))
        assertEquals("Fault", com.dieselheater.app.ui.components.faultTitle(0, "Heater malfunction"))
    }

    @Test
    fun `a PIN is checked before the heater is asked`() {
        assertEquals("The PIN must be four digits.", pinProblem("12", "12"))
        assertEquals("The two PINs are not the same.", pinProblem("1234", "1235"))
        assertNull(pinProblem("0042", "0042"))
    }
}
