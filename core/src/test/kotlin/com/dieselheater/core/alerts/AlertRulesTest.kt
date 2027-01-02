package com.dieselheater.core.alerts

import com.dieselheater.core.controller.DeviceRef
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.model.HeaterState
import com.dieselheater.core.programs.ProgramStatus
import com.dieselheater.core.usage.UsageSnapshot
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** Pocket alerts: one per occurrence, from consecutive snapshots. */
class AlertRulesTest {
    private val heater = DeviceRef("00:00:00:00:00:01", "BYD-000000000001")

    private fun running(level: Int = 8, voltage: Double? = 12.6, code: Int = 0, text: String = "", co: Double? = null) =
        HeaterState(powerOn = true, phase = "running", mode = "level", setLevel = level, voltage = voltage,
            errorCode = code, errorText = text, coPpm = co)

    private fun prog(
        program: String? = null, then: String? = null, remaining: Double? = null,
        emergency: String? = null, finishing: String? = null,
    ) = ProgramStatus(program, if (program != null) "manual" else null, then, remaining,
        if (program != null) 900.0 else null, emergency, finishing, null)

    private fun fuel(pct: Double) = UsageSnapshot(0.0, 0.0, 5.0, 5.0 * pct / 100, pct, 0.4, null, 0.16, 0.52, 1.0, pct <= 15)

    private fun snap(
        link: String = "connected",
        fresh: Boolean = true,
        state: HeaterState? = running(),
        program: ProgramStatus? = prog(),
        usage: UsageSnapshot? = fuel(80.0),
        notice: String? = null,
        demo: Boolean = false,
        device: DeviceRef? = heater,
    ) = Snapshot(
        seq = 0, link = link, demo = demo, device = device, family = "AA55", familyLabel = "AirHeaterBLE (AA55)",
        state = state, caps = null, statusAge = 0.4, fresh = fresh, program = program, usage = usage,
        devices = emptyList(), scanning = false, error = null, notice = notice,
    )

    /** Feeds the snapshots in order, as the service does; returns every alert raised. */
    private fun AlertRules.feed(vararg snaps: Snapshot, from: Snapshot? = null): List<Alert> {
        var prev = from
        val out = mutableListOf<Alert>()
        for (s in snaps) {
            out += next(prev, s)
            prev = s
        }
        return out
    }

    /** [snaps] raise exactly one alert, of [kind]; the same snapshot again raises nothing. */
    private fun once(kind: AlertKind, vararg snaps: Snapshot, rules: AlertRules = AlertRules()): Alert {
        val alerts = rules.feed(*snaps)
        assertEquals(listOf(kind), alerts.map { it.kind }, "$alerts")
        assertEquals(emptyList<Alert>(), rules.next(snaps.last(), snaps.last()), "no repeat")
        assertTrue(alerts[0].title.isNotBlank())
        return alerts[0]
    }

    @Test
    fun `link_lost_during_programme_fires_once`() {
        val turbo = snap(program = prog("turbo", "restore", remaining = 600.0))
        val lost = snap(link = "reconnecting", fresh = false, program = prog("turbo", "restore", remaining = 599.0))
        val a = once(AlertKind.LINK_LOST_DURING_PROGRAMME, turbo, lost)
        assertEquals("Lost the heater during turbo — it may still be at full power. Current level unknown.", a.text)
        val rules = AlertRules()
        rules.feed(turbo, lost)
        assertTrue(rules.next(lost, lost.copy(program = prog("turbo", "restore", remaining = 590.0))).isEmpty())
        // nothing running: losing the link is not an alert
        assertTrue(AlertRules().feed(snap(), snap(link = "reconnecting", fresh = false)).isEmpty())
    }

    @Test
    fun `ending_sent_after_return_fires_once`() {
        val rules = AlertRules()
        val before = rules.feed(
            snap(program = prog("turbo", "restore", remaining = 10.0)),
            snap(link = "reconnecting", fresh = false, program = prog("turbo", "restore", remaining = 5.0)),
            snap(link = "reconnecting", fresh = false, program = prog("turbo", "restore", remaining = 0.0)),
            snap(link = "connected", fresh = false, program = prog("turbo", "restore", remaining = 0.0)),
        )
        assertEquals(listOf(AlertKind.LINK_LOST_DURING_PROGRAMME), before.map { it.kind })
        val sent = snap(program = prog(finishing = "restore"))               // the first status ended it: restore sent
        val a = once(AlertKind.ENDING_SENT_AFTER_RETURN, sent, rules = rules)
        assertTrue("turbo, setting the heater back" in a.text, a.text)   // not "set": it may not have confirmed yet
        assertTrue(rules.next(sent, snap()).isEmpty())                      // and no 'finished' on top
    }

    @Test
    fun `fault_fires_once_per_occurrence`() {
        val ok = snap()
        val fault = snap(state = running(code = 9, text = "Overheating"))
        val rules = AlertRules()
        val a = once(AlertKind.FAULT, ok, fault, rules = rules)
        assertEquals("Overheating (code 9)", a.text)
        assertTrue(rules.feed(ok, from = fault).isEmpty())                  // cleared
        assertEquals(listOf(AlertKind.FAULT), rules.feed(fault, from = ok).map { it.kind })   // a new occurrence
    }

    @Test
    fun `low_fuel_fires_once`() {
        val a = once(AlertKind.LOW_FUEL, snap(usage = fuel(20.0)), snap(usage = fuel(14.0)))
        assertTrue("14%" in a.text, a.text)
        val rules = AlertRules()
        rules.feed(snap(usage = fuel(20.0)), snap(usage = fuel(14.0)))
        assertTrue(rules.next(null, snap(usage = fuel(13.0))).isEmpty())
    }

    @Test
    fun `low_voltage_fires_once`() {
        val a = once(AlertKind.LOW_VOLTAGE, snap(state = running(voltage = 12.4)), snap(state = running(voltage = 11.7)))
        assertTrue("11.7 V" in a.text, a.text)
        // the heater's own low-voltage fault counts, and is not reported twice as a fault
        once(AlertKind.LOW_VOLTAGE, snap(), snap(state = running(voltage = null, code = 2, text = "Low battery")))
    }

    @Test
    fun `low_voltage_on_24_v_systems_and_re_arming`() {
        val rules = AlertRules()
        assertTrue(rules.feed(snap(state = running(voltage = 24.8)), snap(state = running(voltage = 23.9))).isEmpty())
        assertEquals(listOf(AlertKind.LOW_VOLTAGE), rules.next(null, snap(state = running(voltage = 23.5))).map { it.kind })
        assertTrue(rules.next(null, snap(state = running(voltage = 23.7))).isEmpty())   // hovering at the limit: no repeat
        assertTrue(rules.next(null, snap(state = running(voltage = 23.5))).isEmpty())
        assertTrue(rules.next(null, snap(state = running(voltage = 24.4))).isEmpty())  // recovered: re-armed
        assertEquals(listOf(AlertKind.LOW_VOLTAGE), rules.next(null, snap(state = running(voltage = 23.4))).map { it.kind })
        // a 24 V battery run right down still counts as a 24 V system
        assertEquals(listOf(AlertKind.LOW_VOLTAGE),
            AlertRules().feed(snap(state = running(voltage = 24.6)), snap(state = running(voltage = 15.0))).map { it.kind })
        // 12 V: 11.8 V is the limit
        assertTrue(AlertRules().feed(snap(state = running(voltage = 12.2)), snap(state = running(voltage = 11.8))).isEmpty())
    }

    @Test
    fun `co_high_fires_once`() {
        val a = once(AlertKind.CO_HIGH, snap(state = running(co = 10.0)), snap(state = running(co = 55.0)))
        assertTrue("55 ppm" in a.text, a.text)
        assertTrue(AlertRules().feed(snap(state = running(co = 49.0))).isEmpty())
        once(AlertKind.CO_HIGH, snap(state = running(co = 50.0)))
    }

    @Test
    fun `programme_finished_fires_once`() {
        val a = once(AlertKind.PROGRAMME_FINISHED,
            snap(program = prog("turbo", "restore", remaining = 3.0)),
            snap(program = prog(finishing = "restore")))
        assertTrue(a.text.startsWith("Turbo finished"), a.text)
        // a programme the user cancelled long before its end is not 'finished'
        assertTrue(AlertRules().feed(snap(program = prog("turbo", "restore", remaining = 600.0)),
            snap(program = prog(finishing = "restore"))).isEmpty())
    }

    @Test
    fun `programme_failed_fires_once`() {
        val rules = AlertRules()
        val ended = rules.feed(
            snap(program = prog("turbo", "restore", remaining = 2.0)),
            snap(state = running(level = 10), program = prog(finishing = "restore")),
        )
        assertEquals(listOf(AlertKind.PROGRAMME_FINISHED), ended.map { it.kind })
        val a = once(AlertKind.PROGRAMME_FAILED,
            snap(state = running(level = 10), program = prog(finishing = "failed")), rules = rules)
        assertEquals("Couldn't set turbo back — heater still at level 10.", a.text)
    }

    @Test
    fun `emergency_confirmed_fires_once`() {
        once(AlertKind.EMERGENCY_CONFIRMED, snap(program = prog(emergency = "sending")),
            snap(state = running().apply { phase = "cooldown" }, program = prog(emergency = "confirmed")))
    }

    @Test
    fun `emergency_failed_fires_once`() {
        once(AlertKind.EMERGENCY_FAILED, snap(program = prog(emergency = "sending")),
            snap(program = prog(emergency = "failed")))
    }

    @Test
    fun `resumed_after_kill_fires_once`() {
        val n = "The phone stopped the app — resumed turbo"
        val a = once(AlertKind.RESUMED_AFTER_KILL,
            snap(link = "reconnecting", fresh = false, state = null, program = null, notice = n))
        assertEquals(n, a.text)
    }

    @Test
    fun `no_alerts_for_demo_disconnect_by_user`() {
        val rules = AlertRules()
        val alerts = rules.feed(
            snap(demo = true, program = prog("turbo", "restore", remaining = 600.0)),
            snap(demo = true, program = prog("turbo", "restore", remaining = 3.0)),
            snap(link = "idle", fresh = false, demo = false, device = null, state = null, program = null, usage = null),
        )
        assertEquals(emptyList<Alert>(), alerts)
    }

    @Test
    fun `v101_a_resume_does_not_also_say_lost_the_heater_for_its_own_first_reconnect`() {
        // N3
        val n = "The phone stopped the app — resumed turbo"
        val rules = AlertRules()
        val resumed = snap(link = "reconnecting", fresh = false, state = null,
            program = prog("turbo", "restore", remaining = 600.0), notice = n)
        val first = rules.feed(resumed)
        assertEquals(listOf(AlertKind.RESUMED_AFTER_KILL), first.map { it.kind }, "$first")
        val connected = snap(program = prog("turbo", "restore", remaining = 590.0), notice = n)
        assertTrue(rules.next(resumed, connected).isEmpty())
        // lost after the resumed programme has connected once: that is worth an alert
        val lost = snap(link = "reconnecting", fresh = false, program = prog("turbo", "restore", remaining = 580.0), notice = n)
        assertEquals(listOf(AlertKind.LINK_LOST_DURING_PROGRAMME), rules.next(connected, lost).map { it.kind })
    }

    @Test
    fun `resume_suppression_clears_on_connect_without_programme`() {
        var now = 0L
        val rules = AlertRules { now }
        val n = "The phone stopped the app — resumed turbo"
        val resumed = snap(link = "reconnecting", fresh = false, state = null, program = prog("turbo", "restore", remaining = 600.0), notice = n)
        rules.feed(resumed)
        val noProg = snap(program = prog(), notice = n)                  // connected, the programme already gone
        rules.next(resumed, noProg)
        now = 5_000
        val again = snap(program = prog("turbo", "restore", remaining = 500.0), notice = n)
        rules.next(noProg, again)
        val lost = snap(link = "reconnecting", fresh = false, program = prog("turbo", "restore", remaining = 490.0), notice = n)
        assertEquals(listOf(AlertKind.LINK_LOST_DURING_PROGRAMME), rules.next(again, lost).map { it.kind })
    }

    @Test
    fun `resume_that_never_connects_alerts_after_the_window`() {
        var now = 0L
        val rules = AlertRules { now }
        val n = "The phone stopped the app — resumed turbo"
        val resumed = snap(link = "reconnecting", fresh = false, state = null, program = prog("turbo", "restore", remaining = 600.0), notice = n)
        assertEquals(listOf(AlertKind.RESUMED_AFTER_KILL), rules.feed(resumed).map { it.kind })
        now = 30_000
        assertTrue(rules.next(resumed, resumed.copy(program = prog("turbo", "restore", remaining = 570.0))).isEmpty())
        now = 61_000
        val later = resumed.copy(program = prog("turbo", "restore", remaining = 539.0))
        assertEquals(listOf(AlertKind.LINK_LOST_DURING_PROGRAMME), rules.next(resumed, later).map { it.kind })
    }

    @Test
    fun `zero_volts_never_raises_low_voltage`() {
        val rules = AlertRules()
        assertEquals(emptyList<Alert>(), rules.feed(snap(state = running(voltage = 12.6)), snap(state = running(voltage = 0.0)),
            snap(state = running(voltage = 4.9)), snap(state = running(voltage = 12.6))))
        assertEquals(listOf(AlertKind.LOW_VOLTAGE), rules.next(null, snap(state = running(voltage = 11.7))).map { it.kind })
    }

    @Test
    fun `a_reading_that_drops_out_for_a_moment_does_not_repeat_the_alert`() {
        var now = 0L
        val rules = AlertRules { now }
        fun volts(v: Double?) = rules.next(null, snap(state = running(voltage = v))).map { it.kind }
        assertEquals(listOf(AlertKind.LOW_VOLTAGE), volts(11.5))
        for (gap in listOf(0.0, null, 0.0)) {
            now += 1_000; assertTrue(volts(gap).isEmpty())
            now += 1_000; assertTrue(volts(11.5).isEmpty(), "after $gap")
        }
        // heaters that measure nothing while off: the next low burn is a new occurrence
        assertTrue(volts(0.0).isEmpty())
        now += 60_000
        assertEquals(listOf(AlertKind.LOW_VOLTAGE), volts(11.5))
    }

    @Test
    fun `an_impossible_high_voltage_never_makes_a_12_v_supply_look_low`() {
        for (bad in listOf(6553.5, 255.0, 36.1)) {
            val rules = AlertRules()
            assertTrue(rules.feed(snap(state = running(voltage = 12.8)), snap(state = running(voltage = bad)), snap(state = running(voltage = 12.8))).isEmpty(), "$bad V")
        }
    }

    @Test
    fun `whole_volt_heaters_alert_only_when_the_supply_is_certainly_low`() {
        for (family in listOf("ABBA", "FDIK")) {
            fun low(v: Double, rules: AlertRules = AlertRules()) = rules.next(null, snap(state = running(voltage = v)).copy(family = family)).isNotEmpty()
            assertFalse(low(11.0), "11 can be 11.9 V")
            assertTrue(low(10.0))
            val v24 = AlertRules()
            assertFalse(low(25.0, v24) || low(23.0, v24), "23 can be 23.9 V")
            assertTrue(low(22.0, v24))
            assertFalse(low(24.0, v24))                     // recovered
            assertTrue(low(22.0, v24))
        }
        assertEquals(listOf(AlertKind.LOW_VOLTAGE), AlertRules().next(null, snap(state = running(voltage = 11.0))).map { it.kind })   // sent in tenths
    }

    @Test
    fun `heater_low_voltage_fault_still_alerts_at_zero_volts`() {
        val a = once(AlertKind.LOW_VOLTAGE, snap(), snap(state = running(voltage = 0.0, code = 2, text = "Low battery")))
        assertTrue("Low battery" in a.text, a.text)
    }

    @Test
    fun `jw_fault_code_zero_with_text_still_raises_fault_alert`() {
        val a = once(AlertKind.FAULT, snap(), snap(state = running(code = 0, text = "Combustion sensor open")))
        assertEquals("Combustion sensor open", a.text)
    }
}
