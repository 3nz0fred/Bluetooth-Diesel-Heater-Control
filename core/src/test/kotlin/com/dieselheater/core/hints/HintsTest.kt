package com.dieselheater.core.hints

import com.dieselheater.core.alerts.Alert
import com.dieselheater.core.alerts.AlertKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HintsTest {
    @Test
    fun `only_a_restoring_ending_after_return_triggers_the_hint`() {
        assertTrue(endingHintTriggered(Alert(AlertKind.ENDING_SENT_AFTER_RETURN, "t", "x", restoring = true)))
        assertFalse(endingHintTriggered(Alert(AlertKind.ENDING_SENT_AFTER_RETURN, "t", "x", restoring = false)))
        for (k in AlertKind.values().filter { it != AlertKind.ENDING_SENT_AFTER_RETURN }) {
            assertFalse(endingHintTriggered(Alert(k, "t", "x", restoring = true)), k.name)
        }
    }

    @Test
    fun `dismissed_hints_are_a_comma_list`() {
        assertFalse(hintDismissed("", HINT_PROGRAMME_ENDING))
        val d = withHintDismissed("", HINT_PROGRAMME_ENDING)
        assertTrue(hintDismissed(d, HINT_PROGRAMME_ENDING))
        assertEquals(d, withHintDismissed(d, HINT_PROGRAMME_ENDING))
        assertTrue(hintDismissed(withHintDismissed("other", HINT_PROGRAMME_ENDING), "other"))
        assertFalse(hintDismissed("programme_ending_x", HINT_PROGRAMME_ENDING))
    }

    @Test
    fun `shown_only_when_pending_and_not_dismissed`() {
        assertTrue(shouldShowHint(true, "", HINT_PROGRAMME_ENDING))
        assertFalse(shouldShowHint(false, "", HINT_PROGRAMME_ENDING))
        assertFalse(shouldShowHint(true, HINT_PROGRAMME_ENDING, HINT_PROGRAMME_ENDING))
    }
}
