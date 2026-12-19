package com.mamba.picme.features.chat.components

import com.mamba.picme.domain.routine.CleanupReminderActionState
import org.junit.Assert.assertEquals
import org.junit.Test

class CleanupReminderCardUiTest {
    @Test
    fun `only pending reminders show actions`() {
        assertEquals(true, cleanupReminderShowsActions(CleanupReminderActionState.PENDING))
        assertEquals(false, cleanupReminderShowsActions(CleanupReminderActionState.OPENED))
        assertEquals(false, cleanupReminderShowsActions(CleanupReminderActionState.IGNORED))
        assertEquals(false, cleanupReminderShowsActions(CleanupReminderActionState.DISABLED))
    }
}
