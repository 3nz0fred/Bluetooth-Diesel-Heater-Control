package com.dieselheater.app.ui

import com.dieselheater.app.service.snap
import com.dieselheater.app.ui.screens.owedProgramme
import com.dieselheater.core.controller.DeviceRef
import com.dieselheater.core.programs.ProgramStatus
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Task 18 fix wave: the resumed-and-unidentified snapshot (I1) and "Reconnect on launch" (I4). */
class FixWaveUiTest {
    /** What the controller publishes after a process kill, before the heater has answered: no state, programme owed. */
    private fun resumedTurbo(exitPending: Boolean = false) =
        snap(link = "reconnecting", phase = null, program = "turbo", remainingS = 600.0, totalS = 900.0, exitPending = exitPending)

    @Test
    fun stop_trying_warns_about_a_resumed_programme() {
        val s = resumedTurbo()
        assertNull(s.state)
        val q = disconnectWarning(s)
        assertNotNull(q, "an owed turbo end must be warned about, state or no state")
        assertTrue(q!!.startsWith("Turbo's end hasn't reached the heater yet"), q)
        assertTrue(disconnectWarning(snap(link = "reconnecting", phase = null, emergency = "sending"))!!.contains("stop"))
        assertTrue(disconnectWarning(snap(link = "reconnecting", phase = null, program = "shutdown", remainingS = 100.0, totalS = 300.0))!!.contains("stop"))
        // nothing owed: nothing to ask
        assertNull(disconnectWarning(snap(link = "reconnecting", phase = null)))
        assertNull(disconnectWarning(snap(link = "idle", phase = null, device = null)))
    }

    @Test
    fun owed_programme_is_shown_on_the_connect_screen_only_while_out_of_reach() {
        assertEquals("turbo", owedProgramme(resumedTurbo())!!.program)
        assertNotNull(owedProgramme(snap(link = "reconnecting", phase = null, emergency = "sending")))
        assertNotNull(owedProgramme(snap(link = "reconnecting", phase = null, finishing = "restore")))
        assertNotNull(owedProgramme(snap(link = "reconnecting", phase = null, exitPending = true)))
        assertNull(owedProgramme(snap(link = "reconnecting", phase = null)))
        assertNull(owedProgramme(snap(link = "connecting", phase = null, program = "turbo", remainingS = 5.0, totalS = 9.0)))
        assertNull(owedProgramme(snap(link = "idle", phase = null, device = null)))
        // a failed ending is a card on the dashboard, not an owed one
        assertNull(owedProgramme(snap(link = "reconnecting", phase = null, finishing = "failed")))
    }

    private val last = "AA:BB:CC:DD:EE:FF"
    private fun cfg(auto: Boolean = true, lastDevice: String = last): Map<String, JsonElement> =
        mapOf("auto_connect" to JsonPrimitive(auto), "last_device" to JsonPrimitive(lastDevice), "last_device_name" to JsonPrimitive("BYD-1"))

    private val idle = snap(link = "idle", phase = null, device = null)

    @Test
    fun auto_connect_on_launch_follows_the_setting() {
        assertTrue(shouldAutoConnect(cfg(), idle, permissionsGranted = true, bluetoothOn = true))
        assertFalse(shouldAutoConnect(cfg(auto = false), idle, true, true), "the setting is off")
        assertFalse(shouldAutoConnect(cfg(lastDevice = ""), idle, true, true), "no last heater")
        assertFalse(shouldAutoConnect(cfg(lastDevice = "DEMO"), idle, true, true), "never the demo")
        assertFalse(shouldAutoConnect(cfg(), resumedTurbo(), true, true), "a resumed programme already waits for its heater")
        assertFalse(shouldAutoConnect(cfg(), idle, permissionsGranted = false, bluetoothOn = true), "never asks for permissions on its own")
        assertFalse(shouldAutoConnect(cfg(), idle, true, bluetoothOn = false))
        assertFalse(shouldAutoConnect(cfg(), snap(link = "connecting", phase = null), true, true), "already doing something")
        assertFalse(shouldAutoConnect(cfg(), snap(link = "connected"), true, true))
        assertFalse(shouldAutoConnect(cfg(), snap(link = "idle", phase = null, device = null, exitPending = true), true, true))
        assertTrue(shouldAutoConnect(emptyMap<String, JsonElement>() + ("last_device" to JsonPrimitive(last)), idle, true, true), "on by default")
    }
}
