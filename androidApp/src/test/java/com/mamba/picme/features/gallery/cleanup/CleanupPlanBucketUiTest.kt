package com.mamba.picme.features.gallery.cleanup

import androidx.compose.ui.state.ToggleableState
import com.mamba.picme.domain.cleanup.CleanupCategory
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanMember
import com.mamba.picme.domain.organize.AppOrigin
import com.mamba.picme.domain.organize.AppSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupPlanBucketUiTest {

    private fun cluster(id: Int, dups: Int): CleanupPlanGroup {
        val members = (0..dups).map { index ->
            CleanupPlanMember(uri = "$id-$index", sizeBytes = BYTES, captureDate = 0L, keeper = index == 0)
        }
        return CleanupPlanGroup(CleanupCategory.EXACT_DUP, null, members, emptySet())
    }

    private fun plan(vararg groups: CleanupPlanGroup): CleanupPlan =
        CleanupPlan(id = "p", createdAt = 0L, groups = groups.toList(), selectedUris = emptySet())

    @Test
    fun `buckets group by category and source compute selection stats without keeper and paginate clusters`() {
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
            buckets.map { it.category to it.sourceApp },
        )
        assertEquals(2, buckets.first().groups.size)

        val bucket = CleanupPlanBucketUi.bucketsOf(plan(cluster(1, 1), cluster(2, 2))).single()
        assertEquals(ToggleableState.Off, CleanupPlanBucketUi.checkState(bucket, selected = emptySet()))
        assertEquals(ToggleableState.Indeterminate, CleanupPlanBucketUi.checkState(bucket, selected = setOf("1-1")))
        assertEquals(ToggleableState.On, CleanupPlanBucketUi.checkState(bucket, selected = setOf("1-1", "2-1", "2-2")))
        assertEquals(ToggleableState.Off, CleanupPlanBucketUi.checkState(bucket, selected = setOf("1-0")))

        assertEquals(3, CleanupPlanBucketUi.selectableCount(bucket))
        assertEquals(3L * BYTES, CleanupPlanBucketUi.reclaimableBytes(bucket))
        assertEquals(2L * BYTES, CleanupPlanBucketUi.selectedBytes(bucket, selected = setOf("1-1", "2-1")))

        val manyBucket = CleanupPlanBucketUi.bucketsOf(plan(*(1..50).map { cluster(it, 1) }.toTypedArray())).single()
        assertEquals(6, CleanupPlanBucketUi.visibleClusters(manyBucket, expandedBy = 0))
        assertTrue(CleanupPlanBucketUi.hasMoreClusters(manyBucket, expandedBy = 0))
        assertEquals(26, CleanupPlanBucketUi.visibleClusters(manyBucket, CleanupPlanBucketUi.nextExpandedBy(manyBucket, 0)))
        assertEquals(46, CleanupPlanBucketUi.visibleClusters(manyBucket, CleanupPlanBucketUi.nextExpandedBy(manyBucket, 20)))
        assertEquals(50, CleanupPlanBucketUi.visibleClusters(manyBucket, CleanupPlanBucketUi.nextExpandedBy(manyBucket, 40)))
        assertFalse(CleanupPlanBucketUi.hasMoreClusters(manyBucket, CleanupPlanBucketUi.nextExpandedBy(manyBucket, 40)))

        val small = CleanupPlanBucketUi.bucketsOf(plan(cluster(1, 1), cluster(2, 1))).single()
        assertEquals(2, CleanupPlanBucketUi.visibleClusters(small, expandedBy = 0))
        assertFalse(CleanupPlanBucketUi.hasMoreClusters(small, expandedBy = 0))
    }

    @Test
    fun `same app splits buckets by origin`() {
        val received = CleanupPlanGroup(
            CleanupCategory.APP_NOISE, AppSource.WECHAT, cluster(1, 1).members, emptySet(), AppOrigin.RECEIVED,
        )
        val saved = CleanupPlanGroup(
            CleanupCategory.APP_NOISE, AppSource.WECHAT, cluster(2, 1).members, emptySet(), AppOrigin.SAVED,
        )
        val buckets = CleanupPlanBucketUi.bucketsOf(plan(received, saved))
        assertEquals(listOf(AppOrigin.RECEIVED, AppOrigin.SAVED), buckets.map { it.origin })
    }

    private companion object {
        const val BYTES = 10L
    }
}
