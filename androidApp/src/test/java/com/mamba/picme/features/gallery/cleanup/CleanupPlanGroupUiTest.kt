package com.mamba.picme.features.gallery.cleanup

import androidx.compose.ui.state.ToggleableState
import com.mamba.picme.domain.cleanup.CleanupCategory
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupPlanGroupUiTest {

    private fun group(n: Int): CleanupPlanGroup {
        val members = (0 until n).map { index ->
            CleanupPlanMember(
                uri = "u$index",
                sizeBytes = (index + 1).toLong(),
                captureDate = 0L,
                keeper = index == 0,
                mustKeep = index == 1,
            )
        }
        return CleanupPlanGroup(
            category = CleanupCategory.STALE_SCREENSHOT,
            sourceApp = null,
            members = members,
            preselectedUris = emptySet(),
        )
    }

    @Test
    fun `paging checkState locked members and byte totals exclude keeper and mustKeep`() {
        val g200 = group(200)
        assertEquals(24, CleanupPlanGroupUi.visibleCount(g200, expandedBy = 0))
        assertTrue(CleanupPlanGroupUi.hasMore(g200, expandedBy = 0))
        assertEquals(84, CleanupPlanGroupUi.visibleCount(g200, CleanupPlanGroupUi.nextExpandedBy(g200, 0)))
        assertEquals(144, CleanupPlanGroupUi.visibleCount(g200, CleanupPlanGroupUi.nextExpandedBy(g200, 60)))
        assertEquals(200, CleanupPlanGroupUi.visibleCount(g200, CleanupPlanGroupUi.nextExpandedBy(g200, 120)))
        assertFalse(CleanupPlanGroupUi.hasMore(g200, CleanupPlanGroupUi.nextExpandedBy(g200, 120)))

        val small = group(5)
        assertEquals(5, CleanupPlanGroupUi.visibleCount(small, expandedBy = 0))
        assertFalse(CleanupPlanGroupUi.hasMore(small, expandedBy = 0))

        val g4 = group(4)
        assertEquals(ToggleableState.Off, CleanupPlanGroupUi.checkState(g4, selected = emptySet()))
        assertEquals(ToggleableState.Indeterminate, CleanupPlanGroupUi.checkState(g4, selected = setOf("u2")))
        assertEquals(ToggleableState.On, CleanupPlanGroupUi.checkState(g4, selected = setOf("u2", "u3")))
        assertEquals(ToggleableState.On, CleanupPlanGroupUi.checkState(g4, selected = setOf("u0", "u1", "u2", "u3")))

        val allLocked = CleanupPlanGroup(
            category = CleanupCategory.EXACT_DUP,
            sourceApp = null,
            members = listOf(CleanupPlanMember("k", 1L, 0L, keeper = true)),
            preselectedUris = emptySet(),
        )
        assertEquals(ToggleableState.Off, CleanupPlanGroupUi.checkState(allLocked, selected = setOf("k")))

        assertTrue(CleanupPlanGroupUi.isLocked(CleanupPlanMember("a", 1L, 0L, keeper = true)))
        assertTrue(CleanupPlanGroupUi.isLocked(CleanupPlanMember("a", 1L, 0L, keeper = false, mustKeep = true)))
        assertFalse(CleanupPlanGroupUi.isLocked(CleanupPlanMember("a", 1L, 0L, keeper = false)))

        assertEquals(7L, CleanupPlanGroupUi.reclaimableBytes(g4))
        assertEquals(3L, CleanupPlanGroupUi.selectedBytes(g4, selected = setOf("u2")))
        assertEquals(0L, CleanupPlanGroupUi.selectedBytes(g4, selected = emptySet()))
    }

    @Test
    fun `progress text parsing handles valid invalid and clamped values`() {
        assertEquals(1 to 2, parseProgressCounts("1/2"))
        assertEquals(0 to 128, parseProgressCounts("0/128"))
        listOf(null, "x/2", "1").forEach { assertNull(parseProgressCounts(it)) }

        assertEquals(0.5f, progressFraction("1/2")!!, 1e-6f)
        assertEquals(1f, progressFraction("5/4")!!, 1e-6f)
        assertNull(progressFraction("1/0"))
        assertNull(progressFraction(null))
    }
}
