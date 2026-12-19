package com.mamba.picme.features.chat.components

import com.mamba.picme.domain.chat.CleanupPlanNotice
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanMember
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupPlanCardUiTest {

    @Test
    fun `stateOf aggregates categories handles listed-only items tracks progress and enforces canOpen`() {
        val multi = plan(
            groups = listOf(dupGroup("a", "b"), dupGroup("c", "d"), plainGroup(CleanupSuggestionKind.APP_NOISE, "e", "f")),
            selected = setOf("b", "d", "e", "f"),
        )
        val state = ready(multi)
        assertEquals(
            listOf(
                CleanupPlanCardRow(category = CleanupSuggestionKind.EXACT_DUP, count = 2, bytes = 60L),
                CleanupPlanCardRow(category = CleanupSuggestionKind.APP_NOISE, count = 2, bytes = 110L),
            ),
            state.rows,
        )
        assertEquals(CleanupPlanStatus.DRAFT, state.status)
        assertEquals(4, state.selectedCount)
        assertEquals(170L, state.reclaimBytes)
        assertEquals(0, state.listedOnlyCount)
        assertFalse(state.everApproved)
        assertTrue(state.canOpen)

        val stale = plainGroup(CleanupSuggestionKind.STALE_SCREENSHOT, "s1", "s2")
        val large = plainGroup(CleanupSuggestionKind.LARGE_PHOTO, "x", "y")
        val nonePicked = ready(plan(groups = listOf(stale, large), selected = emptySet()))
        assertEquals(emptyList<CleanupPlanCardRow>(), nonePicked.rows)
        assertEquals(2, nonePicked.listedOnlyCount)

        val oneLarge = ready(plan(groups = listOf(stale, large), selected = setOf("x")))
        assertEquals(listOf(CleanupPlanCardRow(CleanupSuggestionKind.LARGE_PHOTO, count = 1, bytes = 50L)), oneLarge.rows)
        assertEquals(1, oneLarge.listedOnlyCount)

        val stoppedApproved = ready(plan(status = CleanupPlanStatus.CANCELLED, approvedAt = APPROVED_AT))
        assertTrue(stoppedApproved.canOpen && stoppedApproved.everApproved)
        val cancelledDraft = ready(plan(status = CleanupPlanStatus.CANCELLED, approvedAt = null))
        assertFalse(cancelledDraft.canOpen || cancelledDraft.everApproved)
        CleanupPlanStatus.entries.filter { it != CleanupPlanStatus.CANCELLED }.forEach { status ->
            assertTrue("status=$status", ready(plan(status = status)).canOpen)
        }

        val executing = ready(
            CleanupPlan(
                id = "plan-1",
                createdAt = 1L,
                groups = listOf(dupGroup("a", "b"), plainGroup(CleanupSuggestionKind.APP_NOISE, "e", "f")),
                selectedUris = setOf("b", "e", "f"),
                executedUris = listOf("b", "e"),
                protectedCount = 3,
                status = CleanupPlanStatus.EXECUTING,
                approvedAt = APPROVED_AT,
            )
        )
        assertEquals(2, executing.processedCount)
        assertEquals(70L, executing.freedBytes)
        assertEquals(130L, executing.reclaimBytes)
        assertEquals(3, executing.protectedCount)
        assertTrue(executing.everApproved)
    }

    @Test
    fun `stateOf resolves notice loading missing and ANALYSIS_DONE updated states`() {
        assertEquals(CleanupPlanCardState.Notice(CleanupPlanNotice.FAILED), CleanupPlanCardUi.stateOf(CleanupPlanNotice.FAILED, loaded = false, plan = null))
        assertEquals(
            CleanupPlanCardState.Notice(CleanupPlanNotice.NOTHING_TO_CLEAN),
            CleanupPlanCardUi.stateOf(CleanupPlanNotice.NOTHING_TO_CLEAN, loaded = true, plan = null),
        )
        assertEquals(CleanupPlanCardState.Missing, CleanupPlanCardUi.stateOf(null, loaded = true, plan = null))
        assertEquals(CleanupPlanCardState.Loading, CleanupPlanCardUi.stateOf(null, loaded = false, plan = null))
        assertFalse(ready(plan()).updated)

        val updated = CleanupPlanCardUi.stateOf(CleanupPlanNotice.ANALYSIS_DONE, loaded = true, plan = plan()) as CleanupPlanCardState.Ready
        assertTrue(updated.updated)
        assertTrue(updated.canOpen)
        assertEquals(CleanupPlanCardState.Loading, CleanupPlanCardUi.stateOf(CleanupPlanNotice.ANALYSIS_DONE, loaded = false, plan = null))
        assertEquals(CleanupPlanCardState.Missing, CleanupPlanCardUi.stateOf(CleanupPlanNotice.ANALYSIS_DONE, loaded = true, plan = null))
    }

    private fun ready(plan: CleanupPlan) = CleanupPlanCardUi.stateOf(null, true, plan) as CleanupPlanCardState.Ready

    private fun dupGroup(keeper: String, other: String) = CleanupPlanGroup(
        category = CleanupSuggestionKind.EXACT_DUP,
        sourceApp = null,
        members = listOf(member(keeper, keeper = true), member(other)),
        preselectedUris = setOf(other),
    )

    private fun plainGroup(kind: CleanupSuggestionKind, first: String, second: String) = CleanupPlanGroup(
        category = kind,
        sourceApp = null,
        members = listOf(member(first), member(second)),
        preselectedUris = setOf(first, second),
    )

    private fun member(uri: String, keeper: Boolean = false) = CleanupPlanMember(
        uri = uri,
        sizeBytes = SIZE_BY_URI.getValue(uri),
        captureDate = 0L,
        keeper = keeper,
    )

    private fun plan(
        groups: List<CleanupPlanGroup> = listOf(dupGroup("a", "b")),
        selected: Set<String> = setOf("b"),
        status: CleanupPlanStatus = CleanupPlanStatus.DRAFT,
        approvedAt: Long? = null,
    ) = CleanupPlan(
        id = "plan-1",
        createdAt = 1L,
        groups = groups,
        selectedUris = selected,
        status = status,
        approvedAt = approvedAt,
    )

    private companion object {
        const val APPROVED_AT = 5L
        val SIZE_BY_URI = mapOf(
            "a" to 10L, "b" to 20L, "c" to 30L, "d" to 40L, "e" to 50L, "f" to 60L,
            "s1" to 70L, "s2" to 80L, "x" to 50L, "y" to 60L,
        )
    }
}
