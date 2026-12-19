package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.organize.OrganizeItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupPlanTest {

    private val now = 1_800_000_000_000L

    @Test
    fun `build selects suggested non-keeper members, supports scoped category, and enforces member caps`() {
        val items = listOf(
            item("a", size = 10, exact = "m1"),
            item("b", size = 30, exact = "m1"),
            item("w1", size = 7, path = "Pictures/WeChat/w1.jpg"),
            item("big", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
        )
        val full = CleanupPlanBuilder.build(items, now, CleanupProtections.NONE, "p1", now)
        assertEquals(CleanupPlanStatus.DRAFT, full.status)
        assertNull(full.scopeCategory)
        assertEquals(setOf("a", "w1"), full.selectedUris)
        assertEquals(17L, full.totalReclaimBytes)
        assertFalse(full.groups.last().suggested)
        assertFalse("big" in full.selectedUris)

        val scoped = CleanupPlanBuilder.build(items, now, CleanupProtections.NONE, "p2", now, category = CleanupCategory.APP_NOISE)
        assertEquals(CleanupCategory.APP_NOISE, scoped.scopeCategory)
        assertEquals(listOf(CleanupCategory.APP_NOISE), scoped.groups.map { it.category })
        assertEquals(setOf("w1"), scoped.selectedUris)

        // Scoped cap spends budget on requested category only
        val capItems = (1..4).map { idx -> item("w$idx", size = 7, path = "Pictures/WeChat/w$idx.jpg") } +
            listOf(item("a", size = 10, exact = "m1"), item("b", size = 30, exact = "m1"))
        val scopedCap = CleanupPlanBuilder.build(capItems, now, CleanupProtections.NONE, "p3", now, maxMembers = 4, category = CleanupCategory.APP_NOISE)
        assertEquals(4, scopedCap.groups.single().members.size)
        val fullCap = CleanupPlanBuilder.build(capItems, now, CleanupProtections.NONE, "p4", now, maxMembers = 4)
        assertEquals(2, fullCap.groups.first { it.category == CleanupCategory.APP_NOISE }.members.size)
    }

    @Test
    fun `toggle and group-select enforce keeper, mustKeep, and foreign-group guards`() {
        val plan = planWithDup()
        assertEquals(plan, CleanupPlanOps.toggleMember(plan, "b"))
        assertEquals(plan, CleanupPlanOps.toggleMember(plan, "x"))

        val off = CleanupPlanOps.toggleMember(plan, "a")
        assertTrue(off.selectedUris.isEmpty())
        assertEquals(plan, CleanupPlanOps.toggleMember(off, "a"))

        val group = plan.groups.single()
        val cleared = CleanupPlanOps.setGroupSelected(plan, group, selected = false)
        assertTrue(cleared.selectedUris.isEmpty())
        assertEquals(setOf("a"), CleanupPlanOps.setGroupSelected(cleared, group, selected = true).selectedUris)

        val foreign = CleanupPlanGroup(
            category = CleanupCategory.APP_NOISE, sourceApp = AppSource.WECHAT,
            members = listOf(CleanupPlanMember("stranger", 1L, 1L, keeper = false)),
            preselectedUris = setOf("stranger"),
        )
        assertEquals(plan, CleanupPlanOps.setGroupSelected(plan, foreign, selected = true))

        // mustKeep on duplicate and large photo cannot be toggled or group-selected
        val dupMustKeep = CleanupPlanBuilder.build(
            listOf(item("K", size = 30, exact = "m1"), item("M", size = 10, exact = "m1")),
            now, CleanupProtections(keepSuppressedUris = setOf("M")), "p1", now,
        )
        val dupGroup = dupMustKeep.groups.single()
        assertTrue(dupGroup.members.first { it.uri == "M" }.mustKeep)
        assertFalse("M" in dupGroup.selectableUris)
        assertEquals(dupMustKeep, CleanupPlanOps.toggleMember(dupMustKeep, "M"))
        assertTrue(CleanupPlanOps.setGroupSelected(dupMustKeep, dupGroup, selected = true).selectedUris.isEmpty())

        val largeMustKeep = CleanupPlanBuilder.build(
            listOf(
                item("big-kept", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
                item("big-plain", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
            ),
            now, CleanupProtections(keepSuppressedUris = setOf("big-kept")), "p1", now,
        )
        assertEquals(largeMustKeep, CleanupPlanOps.toggleMember(largeMustKeep, "big-kept"))
        assertEquals(setOf("big-plain"), CleanupPlanOps.toggleMember(largeMustKeep, "big-plain").selectedUris)
    }

    @Test
    fun `isResumable, remainingUris, freedBytes, and protectedCount reflect plan state`() {
        val draft = planWithDup()
        assertFalse(CleanupPlanOps.isResumable(draft))
        assertFalse(CleanupPlanOps.isResumable(draft.copy(status = CleanupPlanStatus.CANCELLED)))
        assertFalse(CleanupPlanOps.isResumable(draft.copy(approvedAt = now)))
        for (status in listOf(CleanupPlanStatus.APPROVED, CleanupPlanStatus.EXECUTING, CleanupPlanStatus.CANCELLED)) {
            assertTrue(CleanupPlanOps.isResumable(draft.copy(status = status, approvedAt = now)))
        }

        val executed = draft.copy(executedUris = listOf("a"))
        assertTrue(CleanupPlanOps.remainingUris(executed).isEmpty())
        assertEquals(10L, executed.freedBytes)

        val protected = CleanupPlanBuilder.build(
            listOf(
                item("fav", size = 7, path = "Pictures/WeChat/f.jpg", isFavorite = true),
                item("scarce", size = 7, path = "Pictures/WeChat/s.jpg", personPhotoCount = 2),
                item("kept", size = 7, path = "Pictures/WeChat/k.jpg"),
                item("plain", size = 7, path = "Pictures/WeChat/p.jpg"),
            ),
            now, CleanupProtections(keepSuppressedUris = setOf("kept")), "p", now,
        )
        assertEquals(setOf("plain"), protected.selectedUris)
        assertEquals(3, protected.protectedCount)
    }

    @Test
    fun `carryOverSelection preserves user edits, adds new defaults, and blocks non-selectable members`() {
        val old = draft("old", uris = listOf("a", "b", "c"), selected = setOf("a", "b"))
            .let { CleanupPlanOps.toggleMember(CleanupPlanOps.toggleMember(it, "a"), "c") }
        val fresh = draft("fresh", uris = listOf("a", "b", "c", "d"), selected = setOf("a", "b", "d"))
        assertEquals(fresh.copy(selectedUris = setOf("b", "c", "d")), CleanupPlanOps.carryOverSelection(old, fresh))

        val withoutC = draft("fresh2", uris = listOf("a", "b", "d"), selected = setOf("a", "b", "d"))
        assertEquals(setOf("b", "d"), CleanupPlanOps.carryOverSelection(old, withoutC).selectedUris)

        val oldWithC = draft("old", uris = listOf("a", "b", "c"), selected = setOf("a", "b"))
            .let { CleanupPlanOps.toggleMember(it, "c") }
        val freshWithKeeperC = CleanupPlan(
            id = "fresh", createdAt = 1L,
            groups = listOf(
                CleanupPlanGroup(
                    category = CleanupCategory.STALE_SCREENSHOT, sourceApp = null,
                    members = listOf(CleanupPlanMember("a", 10L, 0L, keeper = false), CleanupPlanMember("c", 30L, 0L, keeper = true)),
                    preselectedUris = setOf("a"),
                ),
            ),
            selectedUris = setOf("a"),
        )
        assertEquals(setOf("a"), CleanupPlanOps.carryOverSelection(oldWithC, freshWithKeeperC).selectedUris)
    }

    @Test
    fun `applyLateProtections locks late keepSuppressed, userKept, and scoped person protections`() {
        val dup = CleanupPlanBuilder.build(
            listOf(item("a", size = 30, exact = "m1"), item("b", size = 10, exact = "m1"), item("c", size = 20, exact = "m1")),
            now, CleanupProtections.NONE, "p1", now,
        )
        assertSame(dup, CleanupPlanOps.applyLateProtections(dup, CleanupProtections.NONE))
        assertSame(dup, CleanupPlanOps.applyLateProtections(dup, CleanupProtections(keepSuppressedUris = setOf("stranger"))))

        val afterLate = CleanupPlanOps.applyLateProtections(
            dup, CleanupProtections(keepSuppressedUris = setOf("b"), userKeptUris = setOf("c")),
        )
        assertTrue(afterLate.selectedUris.isEmpty())
        assertEquals(2, afterLate.protectedCount)
        assertTrue(afterLate.groups.single().members.first { it.uri == "b" }.mustKeep)
        assertTrue(afterLate.groups.single().members.first { it.uri == "c" }.mustKeep)

        // Person protection applies to APP_NOISE but not EXACT_DUP
        val person = CleanupProtections(protectedPersonUris = setOf("w1"))
        val noise = CleanupPlanBuilder.build(
            listOf(item("w1", size = 7, path = "Pictures/WeChat/w1.jpg"), item("w2", size = 7, path = "Pictures/WeChat/w2.jpg")),
            now, CleanupProtections.NONE, "noise", now,
        )
        assertEquals(setOf("w2"), CleanupPlanOps.applyLateProtections(noise, person).selectedUris)
        val dupW1 = CleanupPlanBuilder.build(
            listOf(item("k", size = 30, exact = "m1"), item("w1", size = 10, exact = "m1")),
            now, CleanupProtections.NONE, "dup", now,
        )
        assertSame(dupW1, CleanupPlanOps.applyLateProtections(dupW1, person))
    }

    @Test
    fun `member caps keep duplicate groups whole, cap listed-only photos, and align baseline protectedCount`() {
        val dupItems = (1..3).flatMap { idx -> listOf(item("k$idx", size = 30, exact = "m$idx"), item("d$idx", size = 10, exact = "m$idx")) }
        val dupPlan = CleanupPlanBuilder.build(dupItems, now, CleanupProtections.NONE, "p", now, maxMembers = 3)
        assertEquals(1, dupPlan.groups.size)
        assertEquals(setOf("k1", "d1"), dupPlan.groups.single().members.map { it.uri }.toSet())
        assertEquals(setOf("d1"), dupPlan.selectedUris)

        val manyLarge = (1..250).map { idx -> item("big$idx", size = 30L * 1024 * 1024, pixelArea = 60_000_000L) }
        val listed = CleanupPlanBuilder.build(manyLarge, now, CleanupProtections.NONE, "p", now)
        assertEquals(CleanupPlanBuilder.MAX_LISTED_ONLY_MEMBERS, listed.groups.single().members.size)

        val wxItems = (1..3).map { idx -> item("wx$idx", size = 7, path = "Pictures/WeChat/$idx.jpg") }
        val cappedProtected = CleanupPlanBuilder.build(wxItems, now, CleanupProtections(keepSuppressedUris = setOf("wx2")), "p", now, maxMembers = 2)
        assertEquals(setOf("wx1", "wx3"), cappedProtected.selectedUris)
        assertEquals(0, cappedProtected.protectedCount)
    }

    private fun planWithDup(): CleanupPlan = CleanupPlanBuilder.build(
        items = listOf(item("a", size = 10, exact = "m1"), item("b", size = 30, exact = "m1")),
        now = now, protections = CleanupProtections.NONE, id = "p1", createdAt = now,
    )

    private fun item(
        name: String,
        size: Long = 10L,
        exact: String? = null,
        path: String = "DCIM/Camera",
        pixelArea: Long? = null,
        isFavorite: Boolean = false,
        personPhotoCount: Int? = null,
    ): OrganizeItem = OrganizeItem(
        uri = name, isVideo = false, captureDate = now - 400L * DAY_MILLIS, sizeBytes = size,
        relativePath = path, ocrText = null, pixelArea = pixelArea, labels = null,
        hasFace = false, aestheticScore = null, faceQualityScore = null,
        isFavorite = isFavorite, personPhotoCount = personPhotoCount,
        exactDupGroupSize = if (exact != null) EXACT_GROUP_SIZE else 0,
        exactDupGroupKey = exact,
    )

    companion object {
        private const val DAY_MILLIS = 24L * 60 * 60 * 1000
        private const val EXACT_GROUP_SIZE = 2
    }
}
