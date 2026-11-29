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

/** 方案页分组纯逻辑：缩略图折叠节奏、三态勾选、锁定成员判定、进度文本解析。 */
class CleanupPlanGroupUiTest {

    /** n 个成员的组；第 0 个是 keeper，第 1 个是用户保留项。 */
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
    fun `缩略图首屏 24 张，展开每次多 60 张，到底不再增长`() {
        val g = group(200)
        assertEquals(24, CleanupPlanGroupUi.visibleCount(g, expandedBy = 0))
        assertTrue(CleanupPlanGroupUi.hasMore(g, expandedBy = 0))
        assertEquals(84, CleanupPlanGroupUi.visibleCount(g, CleanupPlanGroupUi.nextExpandedBy(g, 0)))
        assertEquals(144, CleanupPlanGroupUi.visibleCount(g, CleanupPlanGroupUi.nextExpandedBy(g, 60)))
        // 第三档：24 + 204 > 200 → 直接到底
        assertEquals(200, CleanupPlanGroupUi.visibleCount(g, CleanupPlanGroupUi.nextExpandedBy(g, 120)))
        assertFalse(CleanupPlanGroupUi.hasMore(g, CleanupPlanGroupUi.nextExpandedBy(g, 120)))

        // 成员不足 24 张：一次全显、没有「展开全部」
        val small = group(5)
        assertEquals(5, CleanupPlanGroupUi.visibleCount(small, expandedBy = 0))
        assertFalse(CleanupPlanGroupUi.hasMore(small, expandedBy = 0))
    }

    @Test
    fun `三态勾选只看可勾选成员，keeper 与用户保留不计入分母`() {
        val g = group(4) // 可勾选 = u2, u3
        assertEquals(ToggleableState.Off, CleanupPlanGroupUi.checkState(g, selected = emptySet()))
        assertEquals(ToggleableState.Indeterminate, CleanupPlanGroupUi.checkState(g, selected = setOf("u2")))
        assertEquals(ToggleableState.On, CleanupPlanGroupUi.checkState(g, selected = setOf("u2", "u3")))
        // 即便勾选集里混进了 keeper（不该发生），也不把组判成「全选」之外的状态
        assertEquals(ToggleableState.On, CleanupPlanGroupUi.checkState(g, selected = setOf("u0", "u1", "u2", "u3")))

        // 整组都锁定：无可勾选成员 → Off
        val allLocked = CleanupPlanGroup(
            category = CleanupCategory.EXACT_DUP,
            sourceApp = null,
            members = listOf(CleanupPlanMember("k", 1L, 0L, keeper = true)),
            preselectedUris = emptySet(),
        )
        assertEquals(ToggleableState.Off, CleanupPlanGroupUi.checkState(allLocked, selected = setOf("k")))
    }

    @Test
    fun `锁定成员 = keeper 或 mustKeep`() {
        assertTrue(CleanupPlanGroupUi.isLocked(CleanupPlanMember("a", 1L, 0L, keeper = true)))
        assertTrue(CleanupPlanGroupUi.isLocked(CleanupPlanMember("a", 1L, 0L, keeper = false, mustKeep = true)))
        assertFalse(CleanupPlanGroupUi.isLocked(CleanupPlanMember("a", 1L, 0L, keeper = false)))
    }

    @Test
    fun `已勾选字节与可释放字节`() {
        val g = group(4) // u0=1(keeper) u1=2(mustKeep) u2=3 u3=4
        assertEquals(7L, CleanupPlanGroupUi.reclaimableBytes(g))
        assertEquals(3L, CleanupPlanGroupUi.selectedBytes(g, selected = setOf("u2")))
        assertEquals(0L, CleanupPlanGroupUi.selectedBytes(g, selected = emptySet()))
    }

    @Test
    fun `进度文本「已处理-总数」解析`() {
        assertEquals(1 to 2, parseProgressCounts("1/2"))
        assertEquals(0 to 128, parseProgressCounts("0/128"))
        assertNull(parseProgressCounts(null))
        assertNull(parseProgressCounts("x/2"))
        assertNull(parseProgressCounts("1"))
        assertEquals(0.5f, progressFraction("1/2")!!, 1e-6f)
        assertNull(progressFraction("1/0"))
        assertNull(progressFraction(null))
        assertEquals(1f, progressFraction("5/4")!!, 1e-6f) // 截断到 1
    }
}
