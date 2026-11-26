package com.dieselheater.app.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BackgroundPolicyTest {
    private val links = listOf("idle", "connecting", "detecting", "connected", "reconnecting")

    @Test
    fun `switch_on_keeps_everything_as_today`() {
        for (mode in listOf("finish", "disconnect")) for (link in links) for (owed in listOf(null, "turbo", "burnoff", "shutdown")) {
            for (exit in listOf(false, true)) for (emergency in listOf(null, "sending", "confirmed")) {
                val s = snap(link = link, program = owed, emergency = emergency, exitPending = exit)
                assertEquals(BackgroundAction.KEEP, backgroundAction(true, mode, s), "$mode $link $owed $emergency $exit")
            }
        }
    }

    @Test
    fun `idle_with_nothing_pending_needs_no_action`() {
        for (mode in listOf("finish", "disconnect")) {
            assertEquals(BackgroundAction.KEEP, backgroundAction(false, mode, snap(link = "idle", phase = null)), mode)
        }
    }

    @Test
    fun `emergency_stop_sending_always_waits_in_both_modes`() {
        for (mode in listOf("finish", "disconnect")) for (link in links.drop(1)) for (exit in listOf(false, true)) {
            val s = snap(link = link, emergency = "sending", exitPending = exit)
            assertEquals(BackgroundAction.WAIT_EMERGENCY, backgroundAction(false, mode, s), "$mode $link $exit")
        }
        // even with a programme owed alongside it
        assertEquals(BackgroundAction.WAIT_EMERGENCY, backgroundAction(false, "disconnect", snap(program = "turbo", emergency = "sending")))
    }

    @Test
    fun `finish_mode_uses_the_exit_path_for_every_live_link`() {
        for (link in links.drop(1)) for (owed in listOf(null, "turbo", "burnoff", "shutdown")) {
            assertEquals(BackgroundAction.EXIT_FINISH, backgroundAction(false, "finish", snap(link = link, program = owed)), "$link $owed")
        }
        // a failed or confirmed emergency stop does not stop leaving
        assertEquals(BackgroundAction.EXIT_FINISH, backgroundAction(false, "finish", snap(emergency = "confirmed")))
        assertEquals(BackgroundAction.EXIT_FINISH, backgroundAction(false, "finish", snap(emergency = "failed")))
    }

    @Test
    fun `disconnect_mode_leaves_at_once_with_or_without_an_owed_ending`() {
        for (link in links.drop(1)) for (owed in listOf(null, "turbo", "burnoff", "shutdown")) {
            assertEquals(BackgroundAction.DISCONNECT_NOW, backgroundAction(false, "disconnect", snap(link = link, program = owed)), "$link $owed")
        }
        assertEquals(BackgroundAction.DISCONNECT_NOW, backgroundAction(false, "disconnect", snap(finishing = "running")))
    }

    @Test
    fun `an_exit_already_pending_is_left_to_carry_on`() {
        for (mode in listOf("finish", "disconnect")) {
            assertEquals(BackgroundAction.KEEP, backgroundAction(false, mode, snap(program = "turbo", exitPending = true)), mode)
            assertEquals(BackgroundAction.KEEP, backgroundAction(false, mode, snap(link = "idle", phase = null, exitPending = true)), mode)
        }
    }

    @Test
    fun `an_unknown_mode_finishes_first`() {
        assertEquals(BackgroundAction.EXIT_FINISH, backgroundAction(false, "whatever", snap(program = "turbo")))
    }

    @Test
    fun `the_demo_heater_follows_the_same_rules`() {
        val demo = snap().copy(demo = true)
        assertEquals(BackgroundAction.EXIT_FINISH, backgroundAction(false, "finish", demo))
        assertEquals(BackgroundAction.DISCONNECT_NOW, backgroundAction(false, "disconnect", demo))
        assertEquals(BackgroundAction.KEEP, backgroundAction(true, "disconnect", demo))
    }

    @Test
    fun `coming_back_reconnects_only_a_real_heater_that_was_left_in_the_background`() {
        assertEquals(true, shouldReturnConnect(left = true, s = snap(link = "idle", phase = null)))
        assertEquals(false, shouldReturnConnect(left = false, s = snap(link = "idle", phase = null)))
        assertEquals(false, shouldReturnConnect(left = true, s = snap(link = "connected")))
        assertEquals(false, shouldReturnConnect(left = true, s = snap(link = "idle", phase = null, exitPending = true)))
    }

    @Test
    fun `a_system_screen_launched_by_the_app_is_not_leaving_for_60_seconds`() {
        assertEquals(false, leaveIgnored(flowAt = null, now = 1_000))
        assertEquals(true, leaveIgnored(flowAt = 1_000, now = 1_000))
        assertEquals(true, leaveIgnored(flowAt = 1_000, now = 61_000))
        assertEquals(false, leaveIgnored(flowAt = 1_000, now = 61_001))
    }

    @Test
    fun `returning_reconnects_the_last_real_heater_even_with_reconnect_on_launch_off`() {
        val off = mapOf<String, kotlinx.serialization.json.JsonElement>(
            "auto_connect" to kotlinx.serialization.json.JsonPrimitive(false),
            "last_device" to kotlinx.serialization.json.JsonPrimitive("AA:BB:CC:DD:EE:FF"),
        )
        val idle = snap(link = "idle", phase = null)
        assertEquals(false, com.dieselheater.app.ui.shouldAutoConnect(off, idle, true, true))
        assertEquals(true, com.dieselheater.app.ui.shouldAutoConnect(off, idle, true, true, requireSetting = false))
        assertEquals(false, com.dieselheater.app.ui.shouldAutoConnect(off, idle, false, true, requireSetting = false))
        assertEquals(false, com.dieselheater.app.ui.shouldAutoConnect(off, idle, true, false, requireSetting = false))
        assertEquals(false, com.dieselheater.app.ui.shouldAutoConnect(off, snap(link = "connected"), true, true, requireSetting = false))
        val demo = off + ("last_device" to kotlinx.serialization.json.JsonPrimitive(com.dieselheater.core.controller.DEMO_ADDRESS))
        assertEquals(false, com.dieselheater.app.ui.shouldAutoConnect(demo, idle, true, true, requireSetting = false))
        val none = off + ("last_device" to kotlinx.serialization.json.JsonPrimitive(""))
        assertEquals(false, com.dieselheater.app.ui.shouldAutoConnect(none, idle, true, true, requireSetting = false))
    }
}
