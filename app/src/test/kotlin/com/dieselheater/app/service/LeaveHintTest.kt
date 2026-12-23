package com.dieselheater.app.service

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LeaveHintTest {
    @Test
    fun `leaving_in_finish_mode_during_turbo_or_burn_off_triggers_the_hint`() {
        for (p in listOf("turbo", "burn_off")) assertTrue(leaveEndsProgramme(false, "finish", snap(program = p)), p)
        assertTrue(leaveEndsProgramme(false, "anything", snap(program = "turbo")))   // unknown mode = finish
    }

    @Test
    fun `a_timed_turbo_or_burn_off_is_left_running_so_nothing_was_put_back`() {
        for (p in listOf("turbo", "burn_off")) assertFalse(leaveEndsProgramme(false, "finish", snap(program = p, remainingS = 300.0)), p)
    }

    @Test
    fun `other_leaves_do_not`() {
        assertFalse(leaveEndsProgramme(true, "finish", snap(program = "turbo")))
        assertFalse(leaveEndsProgramme(false, "disconnect", snap(program = "turbo")))
        assertFalse(leaveEndsProgramme(false, "finish", snap(program = "shutdown")))
        assertFalse(leaveEndsProgramme(false, "finish", snap()))
        assertFalse(leaveEndsProgramme(false, "finish", snap(link = "idle", program = "turbo")))
        assertFalse(leaveEndsProgramme(false, "finish", snap(program = "turbo", emergency = "sending")))
    }
}
