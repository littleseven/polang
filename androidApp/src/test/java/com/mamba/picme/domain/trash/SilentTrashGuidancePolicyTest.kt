package com.mamba.picme.domain.trash

import org.junit.Assert.assertEquals
import org.junit.Test

class SilentTrashGuidancePolicyTest {

    @Test
    fun `shouldAsk enforces API level, one-shot asked guard, and silent-path readiness matrix`() {
        data class Case(
            val name: String,
            val apiLevel: Int,
            val alreadyAsked: Boolean,
            val silentTrashEnabled: Boolean,
            val canManageMedia: Boolean,
            val expected: Boolean,
        )

        val cases = listOf(
            Case("api 34 unavailable", 34, false, false, false, true),
            Case("below api 31", 30, false, false, false, false),
            Case("already asked", 34, true, false, false, false),
            Case("already effective", 34, false, true, true, false),
            Case("toggle on no perm", 34, false, true, false, true),
            Case("perm held toggle off", 34, false, false, true, true),
        )
        for (c in cases) {
            assertEquals(
                c.name,
                c.expected,
                SilentTrashGuidancePolicy.shouldAsk(c.apiLevel, c.alreadyAsked, c.silentTrashEnabled, c.canManageMedia),
            )
        }
    }
}
