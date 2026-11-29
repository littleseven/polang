package com.mamba.picme.data.local.cleanup

import com.mamba.picme.data.local.entity.CleanupPlanEntity
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanBuilder
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanMember
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.organize.OrganizeItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupPlanCodecTest {

    @Test
    fun `entity round trips every plan field`() {
        val plan = CleanupPlan(
            id = "p1",
            createdAt = 11L,
            groups = listOf(
                CleanupPlanGroup(
                    category = CleanupSuggestionKind.APP_NOISE,
                    sourceApp = AppSource.WECHAT,
                    members = listOf(CleanupPlanMember("content://x/1", 700L, 5L, keeper = false)),
                    preselectedUris = setOf("content://x/1"),
                ),
            ),
            selectedUris = setOf("content://x/1"),
            executedUris = listOf("content://x/1"),
            protectedCount = 3,
            status = CleanupPlanStatus.COMPLETED,
            completedAt = 99L,
        )
        val entity = CleanupPlanCodec.toEntity(plan, updatedAt = 42L)
        assertEquals("p1", entity.id)
        assertEquals("COMPLETED", entity.status)
        assertEquals(plan, CleanupPlanCodec.decode(entity))
    }

    @Test
    fun `malformed payload decodes to null instead of throwing`() {
        val entity = CleanupPlanEntity(
            id = "bad", createdAt = 1L, updatedAt = 1L, status = "DRAFT",
            payloadJson = "{not json", executedJson = "[]", completedAt = null,
        )
        assertNull(CleanupPlanCodec.decode(entity))
    }

    @Test
    fun `built plan survives a round trip with the same default selection`() {
        val plan = CleanupPlanBuilder.build(
            items = listOf(exactDup(uri = "a", sizeBytes = 10L), exactDup(uri = "b", sizeBytes = 30L)),
            now = 1L,
            protections = CleanupProtections.NONE,
            id = "p",
            createdAt = 1L,
        )
        assertEquals(plan, CleanupPlanCodec.decode(CleanupPlanCodec.toEntity(plan, updatedAt = 1L)))
        assertTrue(plan.selectedUris == setOf("a"))
    }

    private fun exactDup(uri: String, sizeBytes: Long): OrganizeItem = OrganizeItem(
        uri = uri, isVideo = false, captureDate = 1L, sizeBytes = sizeBytes, relativePath = null, ocrText = null,
        pixelArea = null, labels = null, hasFace = false, aestheticScore = null, faceQualityScore = null,
        exactDupGroupKey = "m",
    )
}
