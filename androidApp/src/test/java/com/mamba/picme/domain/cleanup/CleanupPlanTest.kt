package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.organize.OrganizeItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupPlanTest {

    private val now = 1_800_000_000_000L

    @Test
    fun `build selects every suggested preselected member and never a keeper`() {
        val plan = CleanupPlanBuilder.build(
            items = listOf(
                item("a", size = 10, exact = "m1"),
                item("b", size = 30, exact = "m1"),
                item("big", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
            ),
            now = now,
            protections = CleanupProtections.NONE,
            id = "p1",
            createdAt = now,
        )
        assertEquals(CleanupPlanStatus.DRAFT, plan.status)
        assertEquals(setOf("a"), plan.selectedUris)
        assertEquals(10L, plan.totalReclaimBytes)
        val large = plan.groups.last()
        assertFalse(large.suggested)
        assertFalse("big" in plan.selectedUris)
    }

    @Test
    fun `toggle member cannot select a keeper and cannot leave the plan`() {
        val plan = planWithDup()
        assertEquals(plan, CleanupPlanOps.toggleMember(plan, "b"))
        assertEquals(plan, CleanupPlanOps.toggleMember(plan, "x"))
    }

    @Test
    fun `toggle deselected then reselected member round trips`() {
        val plan = planWithDup()
        val off = CleanupPlanOps.toggleMember(plan, "a")
        assertTrue(off.selectedUris.isEmpty())
        assertEquals(plan, CleanupPlanOps.toggleMember(off, "a"))
    }

    @Test
    fun `set group selected toggles only selectable members of that group`() {
        val plan = planWithDup()
        val group = plan.groups.single()
        val cleared = CleanupPlanOps.setGroupSelected(plan, group, selected = false)
        assertTrue(cleared.selectedUris.isEmpty())
        // 重新全选只收回可勾选成员：keeper b 不会因此进勾选集
        assertEquals(setOf("a"), CleanupPlanOps.setGroupSelected(cleared, group, selected = true).selectedUris)
    }

    @Test
    fun `remaining uris exclude executed ones`() {
        val plan = planWithDup().copy(executedUris = listOf("a"))
        assertTrue(CleanupPlanOps.remainingUris(plan).isEmpty())
    }

    @Test
    fun `freed bytes sum executed members only`() {
        val plan = planWithDup().copy(executedUris = listOf("a"))
        assertEquals(10L, plan.freedBytes)
    }

    @Test
    fun `protected count is the number of photos protections dropped from the default selection`() {
        val items = listOf(
            item("wx", size = 7, path = "Pictures/WeChat/w.jpg"),
            item("kept", size = 7, path = "Pictures/WeChat/k.jpg"),
        )
        val plan = CleanupPlanBuilder.build(items, now, CleanupProtections(keepSuppressedUris = setOf("kept")), "p", now)
        assertEquals(1, plan.protectedCount)
        assertEquals(setOf("wx"), plan.selectedUris)
    }

    private fun planWithDup(): CleanupPlan = CleanupPlanBuilder.build(
        items = listOf(item("a", size = 10, exact = "m1"), item("b", size = 30, exact = "m1")),
        now = now,
        protections = CleanupProtections.NONE,
        id = "p1",
        createdAt = now,
    )

    private fun item(
        name: String,
        size: Long = 10L,
        exact: String? = null,
        path: String = "DCIM/Camera",
        pixelArea: Long? = null,
    ): OrganizeItem = OrganizeItem(
        uri = name,
        isVideo = false,
        captureDate = now - 30L * DAY_MILLIS,
        sizeBytes = size,
        relativePath = path,
        ocrText = null,
        pixelArea = pixelArea,
        labels = null,
        hasFace = false,
        aestheticScore = null,
        faceQualityScore = null,
        exactDupGroupSize = if (exact != null) EXACT_GROUP_SIZE else 0,
        exactDupGroupKey = exact,
    )

    companion object {
        private const val DAY_MILLIS = 24L * 60 * 60 * 1000
        private const val EXACT_GROUP_SIZE = 2
    }
}
