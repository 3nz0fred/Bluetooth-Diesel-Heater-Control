package com.dieselheater.app.service

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class NotificationModelTest {
    @Test
    fun same_name_switch_requires_new_notification_buttons() {
        val a = snap(device = com.dieselheater.core.controller.DeviceRef("A", "Heater"))
        val b = snap(device = com.dieselheater.core.controller.DeviceRef("B", "Heater"))
        assertNotEquals(notificationModel(a), stabilised(notificationModel(b), notificationModel(a)))
        for (state in listOf(a, a.copy(exitPending = true), snap(phase = "off", device = a.device))) {
            val first = notificationModel(state).bindButtons(null)
            val same = notificationModel(state).bindButtons(first)
            val second = notificationModel(state.copy(device = b.device)).bindButtons(same)
            for (action in first.actions) {
                assertTrue(same.accepts(first.buttonId, action))
                assertFalse(second.accepts(first.buttonId, action))
                assertFalse(second.accepts(null, action))
                assertFalse(notificationModel(state).bindButtons(second).accepts(first.buttonId, action))
            }
        }
        assertTrue(notificationModel(a.copy(controlsLocked = "read only")).actions.isEmpty())
        assertEquals(listOf(NotifAction.STOP, NotifAction.EMERGENCY_STOP),
            notificationModel(a.copy(stopOnly = "restricted")).actions)
    }

    @Test
    fun `your_name_for_the_heater_is_the_title`() {
        val a = snap(device = com.dieselheater.core.controller.DeviceRef("A", "BYD-1"))
        assertEquals("BYD-1", notificationModel(a).title)
        assertEquals("Van", notificationModel(a.copy(ownName = "Van")).title)
    }

    @Test
    fun `no_start_action_ever`() {
        assertTrue(NotifAction.entries.none { "START" in it.name })
        val all = listOf(
            snap(link = "idle", phase = null, device = null),
            snap(link = "connecting", phase = null),
            snap(link = "detecting", phase = null),
            snap(),
            snap(phase = "off"),                                           // heater off: still no way to start it
            snap(phase = "standby"),
            snap(phase = "cooldown", powerOn = false),
            snap(program = "turbo", remainingS = 300.0, totalS = 900.0),
            snap(emergency = "sending"),
            snap(link = "reconnecting"),
            snap(link = "reconnecting", phase = "off"),
            snap(link = "reconnecting", program = "turbo", remainingS = 0.0, totalS = 900.0, exitPending = true),
            snap(exitPending = true, finishing = "restore"),
        )
        for (s in all) {
            val m = notificationModel(s)
            assertTrue(m.actions.size <= 3, "$s")
            assertTrue(m.actions.isNotEmpty(), "every notification has a way out: $s")
        }
        assertEquals(listOf(NotifAction.DISCONNECT), notificationModel(snap(phase = "off")).actions)
    }

    @Test
    fun `running_heater_offers_stop_and_emergency_stop`() {
        assertEquals(listOf(NotifAction.STOP, NotifAction.EMERGENCY_STOP), notificationModel(snap()).actions)
    }

    @Test
    fun `out_of_range_offers_only_the_emergency_stop`() {
        // M3: a plain Stop can't be sent while the link is down, and Disconnect would drop an owed ending silently
        assertEquals(listOf(NotifAction.EMERGENCY_STOP), notificationModel(snap(link = "reconnecting")).actions)
        assertEquals(
            listOf(NotifAction.EMERGENCY_STOP),
            notificationModel(snap(link = "reconnecting", program = "turbo", remainingS = 300.0, totalS = 900.0)).actions,
        )
        // nothing owed and the heater known to be off: the way out is Disconnect, as when connected
        assertEquals(listOf(NotifAction.DISCONNECT), notificationModel(snap(link = "reconnecting", phase = "off")).actions)
    }

    @Test
    fun `queued_emergency_stop_is_said_while_out_of_range`() {
        val m = notificationModel(snap(link = "reconnecting", emergency = "sending"))
        assertEquals("Emergency stop queued — sent when back in range", m.text)
        assertEquals(listOf(NotifAction.EMERGENCY_STOP), m.actions)
    }

    @Test
    fun `resumed_programme_before_the_heater_is_identified_is_named_and_stoppable`() {
        // I1: no state yet (the heater has not answered), but the programme is owed
        val s = snap(link = "reconnecting", phase = null, program = "turbo", remainingS = 600.0, totalS = 900.0)
        val m = notificationModel(s)
        assertEquals("Out of range — reconnecting · turbo still running, ends on time", m.text)
        assertEquals(listOf(NotifAction.EMERGENCY_STOP), m.actions)
        assertTrue(heaterBusy(s))
        val ending = notificationModel(snap(link = "reconnecting", phase = null, program = "turbo", remainingS = 0.0, totalS = 900.0, exitPending = true))
        assertEquals("Finishing turbo when the heater is back in range", ending.text)
    }

    @Test
    fun `unrecognised_heater_is_not_busy`() {
        // M1: connected, nothing identified, nothing owed: no wake lock, no Stop that can only fail
        val s = snap(phase = null, error = com.dieselheater.core.controller.NO_PROTOCOL)
        assertFalse(heaterBusy(s))
        val m = notificationModel(s)
        assertEquals("Heater not recognised", m.text)
        assertEquals(listOf(NotifAction.DISCONNECT), m.actions)
    }

    @Test
    fun `countdown_is_the_chronometer_and_the_text_is_static`() {
        // M9: the text must not change from second to second
        val a = notificationModel(snap(program = "turbo", remainingS = 272.0, totalS = 900.0), nowMs = 1_000_000L)
        val b = notificationModel(snap(program = "turbo", remainingS = 271.0, totalS = 900.0), nowMs = 1_001_000L)
        assertEquals(a.text, b.text)
        assertEquals(a.progress, b.progress)
        assertEquals(1_000_000L + 272_000L, a.endsAtMs)
        assertTrue(Math.abs(a.endsAtMs!! - b.endsAtMs!!) <= END_TOLERANCE_MS)
        assertEquals(a, stabilised(b, a), "a tick later is the same notification: it is not re-posted")
        // a different end (turbo restarted) is a change
        val c = notificationModel(snap(program = "turbo", remainingS = 900.0, totalS = 900.0), nowMs = 1_002_000L)
        assertNotEquals(a, stabilised(c, a))
        assertNull(notificationModel(snap()).endsAtMs)
        assertNull(notificationModel(snap(program = "turbo", remainingS = 0.0, totalS = 900.0)).endsAtMs)
    }

    @Test
    fun `a_minute_of_ticks_changes_the_model_only_a_few_times`() {
        var shown: NotificationModel? = null
        var changes = 0
        for (tick in 0 until 600) {
            val m = stabilised(
                notificationModel(snap(program = "turbo", remainingS = 900.0 - tick, totalS = 900.0), nowMs = 5_000_000L + tick * 1000L),
                shown,
            )
            if (m != shown) changes++
            shown = m
        }
        assertTrue(changes <= 101, "$changes updates in 10 minutes (the 1 % progress steps)")
    }

    @Test
    fun `heating_text_and_title`() {
        val m = notificationModel(snap())
        assertEquals("BYD-1", m.title)
        assertEquals("Heating · 21.4° → 22°", m.text)
        assertNull(m.progress)
        assertEquals("Heating · 21.4° · level 8", notificationModel(snap(mode = "level", setLevel = 8)).text)
        assertEquals("Heating · 21.4° → 22.5°", notificationModel(snap(setTemp = 22.5)).text)
        assertEquals("Off · 18.0°", notificationModel(snap(phase = "off", cabin = 18.0)).text)
    }

    @Test
    fun `programme_shows_countdown_and_progress`() {
        val m = notificationModel(snap(program = "turbo", remainingS = 272.0, totalS = 900.0))
        assertEquals("Heating · 21.4° → 22° · turbo", m.text)
        assertEquals(621 to 900, m.progress)                              // 628 s done, in 9 s steps
    }

    @Test
    fun `out_of_range_text`() {
        val m = notificationModel(snap(link = "reconnecting"))
        assertEquals("Out of range — reconnecting", m.text)
        assertNull(m.progress)
    }

    @Test
    fun `exit_pending_shows_abandon`() {
        val out = notificationModel(snap(link = "reconnecting", program = "turbo", remainingS = 0.0, totalS = 900.0, exitPending = true))
        assertEquals("Finishing turbo when the heater is back in range", out.text)
        assertTrue(NotifAction.ABANDON in out.actions)
        assertFalse(NotifAction.STOP in out.actions)

        // exitPending can be true while connected (waiting for the heater to confirm): never "out of range"
        val connected = notificationModel(snap(exitPending = true, finishing = "restore"))
        assertFalse(connected.text.contains("range", ignoreCase = true), connected.text)
        assertTrue(connected.text.startsWith("Finishing"), connected.text)
        assertTrue(NotifAction.ABANDON in connected.actions)
    }

    @Test
    fun `emergency_and_fault_text`() {
        assertEquals("Emergency stop — sending…", notificationModel(snap(emergency = "sending")).text)
        assertEquals("Fault: Overheat", notificationModel(snap(phase = "fault", errorCode = 6, errorText = "Overheat")).text)
        assertEquals("Fault: code 9", notificationModel(snap(phase = "fault", errorCode = 9)).text)
    }

    @Test
    fun `connecting_text`() {
        assertEquals("Connecting…", notificationModel(snap(link = "connecting", phase = null)).text)
        assertTrue(NotifAction.EMERGENCY_STOP in notificationModel(snap(link = "connecting", phase = null)).actions)
        assertEquals(listOf(NotifAction.DISCONNECT, NotifAction.EMERGENCY_STOP), notificationModel(snap(link = "connecting", phase = null)).actions)
        assertEquals("Waiting for the first reading…", notificationModel(snap(phase = null)).text)
    }

    @Test
    fun `v101_no_countdown_until_the_programme_timer_has_started`() {
        // N2: Turbo held from off: self-test and ignition, the engine has no end time yet (remaining == total)
        val a = notificationModel(snap(phase = "ignition", program = "turbo", remainingS = 900.0, totalS = 900.0), nowMs = 1_000_000L)
        val b = notificationModel(snap(phase = "ignition", program = "turbo", remainingS = 900.0, totalS = 900.0), nowMs = 1_006_000L)
        assertNull(a.endsAtMs)
        assertTrue(a.text.contains("Starting…"), a.text)
        assertEquals(a, stabilised(b, a), "an unchanged model is not re-posted")
        // the timer starts: now there is an end time
        val c = notificationModel(snap(program = "turbo", remainingS = 899.0, totalS = 900.0), nowMs = 1_007_000L)
        assertEquals(1_007_000L + 899_000L, c.endsAtMs)
        assertFalse(c.text.contains("Starting"), c.text)
    }

    @Test
    fun `v101_owed_programme_wording_says_what_is_true_for_each_case`() {
        // N4
        val due = notificationModel(snap(link = "reconnecting", phase = null, program = "turbo", remainingS = 0.0, totalS = 900.0)).text
        val notDue = notificationModel(snap(link = "reconnecting", phase = null, program = "turbo", remainingS = 480.0, totalS = 900.0)).text
        assertEquals("Out of range — reconnecting · turbo ends the moment the heater answers", due)
        assertEquals("Out of range — reconnecting · turbo still running, ends on time", notDue)
        for (t in listOf(due, notDue)) assertFalse(t.contains("ends when back"), t)
        val queued = owedWording(snap(link = "reconnecting", phase = null, emergency = "sending").program!!)
        assertTrue(queued.contains("E-STOP is queued") && queued.contains("goes out first"), queued)
        val avail = owedWording(snap(link = "reconnecting", phase = null, program = "turbo", remainingS = 480.0, totalS = 900.0).program!!)
        assertTrue(avail.contains("Press E-STOP"), avail)
        assertFalse(avail.contains("moment it answers"), avail)
        assertFalse(avail.contains("queued now"), avail)
        val dueText = owedWording(snap(link = "reconnecting", phase = null, program = "turbo", remainingS = 0.0, totalS = 900.0).program!!)
        assertTrue(dueText.contains("as soon as the heater answers"), dueText)
    }
}
