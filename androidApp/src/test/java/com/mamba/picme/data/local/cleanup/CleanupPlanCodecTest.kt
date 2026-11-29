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

    @Test
    fun `must keep member survives a round trip`() {
        val plan = CleanupPlan(
            id = "p1",
            createdAt = 1L,
            groups = listOf(
                CleanupPlanGroup(
                    category = CleanupSuggestionKind.EXACT_DUP,
                    sourceApp = null,
                    members = listOf(
                        CleanupPlanMember("content://x/K", 30L, 5L, keeper = true),
                        CleanupPlanMember("content://x/M", 10L, 5L, keeper = false, mustKeep = true),
                        CleanupPlanMember("content://x/a", 10L, 5L, keeper = false),
                    ),
                    preselectedUris = setOf("content://x/a"),
                ),
            ),
            selectedUris = setOf("content://x/a"),
        )
        assertTrue(plan.groups.single().members[1].mustKeep)
        assertTrue(CleanupPlanCodec.encodePayload(plan).contains("\"mustKeep\":true"))
        assertEquals(plan, CleanupPlanCodec.decode(CleanupPlanCodec.toEntity(plan, updatedAt = 1L)))
    }

    @Test
    fun `member rows written by earlier builds decode with must keep false`() {
        // 旧版本行没有 mustKeep 键：必须按 false 解出，而不是让整条方案解码失败
        val legacyPayload = """
            {"id":"legacy","createdAt":1,"protectedCount":0,"selectedUris":["content://x/1"],
             "groups":[{"category":"APP_NOISE","sourceApp":"WECHAT","preselectedUris":["content://x/1"],
                        "members":[{"uri":"content://x/1","sizeBytes":700,"captureDate":5,"keeper":false}]}]}
        """.trimIndent()
        val entity = CleanupPlanEntity(
            id = "legacy", createdAt = 1L, updatedAt = 1L, status = "DRAFT",
            payloadJson = legacyPayload, executedJson = "[]", completedAt = null,
        )
        val decoded = CleanupPlanCodec.decode(entity)
        assertEquals(false, decoded?.groups?.single()?.members?.single()?.mustKeep)
    }

    private fun exactDup(uri: String, sizeBytes: Long): OrganizeItem = OrganizeItem(
        uri = uri, isVideo = false, captureDate = 1L, sizeBytes = sizeBytes, relativePath = null, ocrText = null,
        pixelArea = null, labels = null, hasFace = false, aestheticScore = null, faceQualityScore = null,
        exactDupGroupKey = "m",
    )
}
