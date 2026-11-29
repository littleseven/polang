package com.mamba.picme.features.gallery.cleanup

import androidx.compose.ui.state.ToggleableState
import com.mamba.picme.domain.cleanup.CleanupCategory
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanMember
import com.mamba.picme.domain.organize.AppSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 方案页分节纯逻辑：同类目 × 同来源的组归为一节（重复照片一个重复簇一组，一个节里可能有很多组）、
 * 节级三态、分组行的分页展开、张数与字节汇总。
 */
class CleanupPlanBucketUiTest {

    /** 一个重复簇：第 0 个是 keeper；[dups] 个可勾选成员。每个成员 [BYTES] 字节。 */
    private fun cluster(id: Int, dups: Int): CleanupPlanGroup {
        val members = (0..dups).map { index ->
            CleanupPlanMember(uri = "$id-$index", sizeBytes = BYTES, captureDate = 0L, keeper = index == 0)
        }
        return CleanupPlanGroup(CleanupCategory.EXACT_DUP, null, members, emptySet())
    }

    private fun plan(vararg groups: CleanupPlanGroup): CleanupPlan =
        CleanupPlan(id = "p", createdAt = 0L, groups = groups.toList(), selectedUris = emptySet())

    @Test
    fun `同类目同来源的组归为一节并保持首次出现的顺序`() {
        val stale = CleanupPlanGroup(CleanupCategory.STALE_SCREENSHOT, null, cluster(1, 1).members, emptySet())
        val wechat = CleanupPlanGroup(CleanupCategory.APP_NOISE, AppSource.WECHAT, cluster(2, 1).members, emptySet())
        val qq = CleanupPlanGroup(CleanupCategory.APP_NOISE, AppSource.QQ, cluster(3, 1).members, emptySet())

        val buckets = CleanupPlanBucketUi.bucketsOf(plan(cluster(10, 1), cluster(11, 2), stale, wechat, qq))

        assertEquals(
            listOf(
                CleanupCategory.EXACT_DUP to null,
                CleanupCategory.STALE_SCREENSHOT to null,
                CleanupCategory.APP_NOISE to AppSource.WECHAT,
                CleanupCategory.APP_NOISE to AppSource.QQ,
            ),
            buckets.map { bucket -> bucket.category to bucket.sourceApp },
        )
        assertEquals(2, buckets.first().groups.size) // 两个重复簇同属「完全重复」一节
    }

    @Test
    fun `节级三态看节内全部可勾选成员，keeper 不计入`() {
        // 可勾选 = 1-1, 2-1, 2-2
        val bucket = CleanupPlanBucketUi.bucketsOf(plan(cluster(1, 1), cluster(2, 2))).single()

        assertEquals(ToggleableState.Off, CleanupPlanBucketUi.checkState(bucket, selected = emptySet()))
        assertEquals(ToggleableState.Indeterminate, CleanupPlanBucketUi.checkState(bucket, selected = setOf("1-1")))
        assertEquals(ToggleableState.On, CleanupPlanBucketUi.checkState(bucket, selected = setOf("1-1", "2-1", "2-2")))
        // 勾选集里混进了 keeper（不该发生）：keeper 不计入分母，节仍是「未选」
        assertEquals(ToggleableState.Off, CleanupPlanBucketUi.checkState(bucket, selected = setOf("1-0")))
    }

    @Test
    fun `可清理张数与字节按节汇总，都不含 keeper`() {
        val bucket = CleanupPlanBucketUi.bucketsOf(plan(cluster(1, 1), cluster(2, 2))).single()

        // 真机：节头写「82 组 · 174 张」但可勾选只有 92 张——张数必须是可清理张数
        assertEquals(3, CleanupPlanBucketUi.selectableCount(bucket)) // 1-1, 2-1, 2-2
        assertEquals(3L * BYTES, CleanupPlanBucketUi.reclaimableBytes(bucket))
        assertEquals(2L * BYTES, CleanupPlanBucketUi.selectedBytes(bucket, selected = setOf("1-1", "2-1")))
    }

    @Test
    fun `分组行首屏 6 行，展开每次多 20 行，到底不再增长`() {
        val many = plan(*(1..50).map { id -> cluster(id, 1) }.toTypedArray())
        val bucket = CleanupPlanBucketUi.bucketsOf(many).single()

        assertEquals(6, CleanupPlanBucketUi.visibleClusters(bucket, expandedBy = 0))
        assertTrue(CleanupPlanBucketUi.hasMoreClusters(bucket, expandedBy = 0))
        assertEquals(26, CleanupPlanBucketUi.visibleClusters(bucket, CleanupPlanBucketUi.nextExpandedBy(bucket, 0)))
        assertEquals(46, CleanupPlanBucketUi.visibleClusters(bucket, CleanupPlanBucketUi.nextExpandedBy(bucket, 20)))
        // 第三档：6 + 66 > 50 → 直接到底
        assertEquals(50, CleanupPlanBucketUi.visibleClusters(bucket, CleanupPlanBucketUi.nextExpandedBy(bucket, 40)))
        assertFalse(CleanupPlanBucketUi.hasMoreClusters(bucket, CleanupPlanBucketUi.nextExpandedBy(bucket, 40)))

        // 组数不超过首屏：一次全显、没有「展开全部」
        val small = CleanupPlanBucketUi.bucketsOf(plan(cluster(1, 1), cluster(2, 1))).single()
        assertEquals(2, CleanupPlanBucketUi.visibleClusters(small, expandedBy = 0))
        assertFalse(CleanupPlanBucketUi.hasMoreClusters(small, expandedBy = 0))
    }

    private companion object {
        const val BYTES = 10L
    }
}
