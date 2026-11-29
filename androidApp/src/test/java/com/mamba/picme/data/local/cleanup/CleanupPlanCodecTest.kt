package com.mamba.picme.data.local.cleanup

import com.mamba.picme.data.local.entity.CleanupPlanEntity
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanBuilder
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanMember
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.domain.cleanup.draft
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.organize.OrganizeItem
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
            approvedAt = 88L,
            scopeCategory = CleanupSuggestionKind.APP_NOISE,
        )
        val entity = CleanupPlanCodec.toEntity(plan, updatedAt = 42L)
        assertEquals("p1", entity.id)
        assertEquals("COMPLETED", entity.status)
        // 批准凭据是一列（与 status / completedAt 同列），不在 payload 里
        assertEquals(88L, entity.approvedAt)
        assertFalse(entity.payloadJson.contains("approvedAt"))
        assertEquals(plan, CleanupPlanCodec.decode(entity))
    }

    @Test
    fun `scope category lives in the payload and rows without it decode as a full plan`() {
        val scoped = draft(id = "p").copy(scopeCategory = CleanupSuggestionKind.STALE_SCREENSHOT, groups = emptyList())
        val entity = CleanupPlanCodec.toEntity(scoped, updatedAt = 1L)
        assertEquals(CleanupSuggestionKind.STALE_SCREENSHOT, CleanupPlanCodec.decode(entity)?.scopeCategory)

        // 方案范围是后加的键：加键之前落库的行 = 整份方案；表结构不变（payloadJson 里）
        val legacy = entity.copy(payloadJson = JSONObject(entity.payloadJson).apply { remove("scopeCategory") }.toString())
        assertNull(CleanupPlanCodec.decode(legacy)?.scopeCategory)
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
    fun `decode drops selected uris that are not selectable`() {
        // 勾选集 ⊆ 可勾选集对每个方案对象都成立：行里混进的 keeper / mustKeep / 不在组内的 uri 解码时剔掉；
        // 已执行集是续跑依据，原样保留、不做同样的清洗
        val dirtyPayload = """
            {"protectedCount":0,"selectedUris":["content://x/K","content://x/M","content://x/a","content://x/gone"],
             "groups":[{"category":"EXACT_DUP","preselectedUris":["content://x/a"],
                        "members":[{"uri":"content://x/K","sizeBytes":30,"captureDate":5,"keeper":true},
                                   {"uri":"content://x/M","sizeBytes":10,"captureDate":5,"keeper":false,"mustKeep":true},
                                   {"uri":"content://x/a","sizeBytes":10,"captureDate":5,"keeper":false}]}]}
        """.trimIndent()
        val entity = CleanupPlanEntity(
            id = "dirty", createdAt = 1L, updatedAt = 1L, status = "DRAFT",
            payloadJson = dirtyPayload, executedJson = """["content://x/M"]""", completedAt = null,
        )
        val decoded = CleanupPlanCodec.decode(entity)
        assertEquals(setOf("content://x/a"), decoded?.selectedUris)
        assertEquals(listOf("content://x/M"), decoded?.executedUris)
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

    @Test
    fun `payload stores neither id nor createdAt and decode takes them from the entity columns`() {
        val entity = CleanupPlanCodec.toEntity(plan(id = "p1", createdAt = 11L), updatedAt = 42L)
        val root = JSONObject(entity.payloadJson)
        assertFalse(root.has("id"))
        assertFalse(root.has("createdAt"))
        val decoded = CleanupPlanCodec.decode(entity)
        assertEquals("p1", decoded?.id)
        assertEquals(11L, decoded?.createdAt)
    }

    @Test
    fun `payloads written by the previous codec still decode with id and createdAt from the columns`() {
        // 旧版 codec 把 id / createdAt 也写进了 payload：多出来的键忽略，值仍以实体列为准（单一事实来源）
        val legacyPayload = """
            {"id":"legacy-payload","createdAt":1,"protectedCount":2,"selectedUris":["content://x/1"],
             "groups":[{"category":"APP_NOISE","sourceApp":"WECHAT","preselectedUris":["content://x/1"],
                        "members":[{"uri":"content://x/1","sizeBytes":700,"captureDate":5,"keeper":false}]}]}
        """.trimIndent()
        val entity = CleanupPlanEntity(
            id = "legacy-row", createdAt = 7L, updatedAt = 1L, status = "DRAFT",
            payloadJson = legacyPayload, executedJson = "[]", completedAt = null,
        )
        val decoded = CleanupPlanCodec.decode(entity)
        assertEquals("legacy-row", decoded?.id)
        assertEquals(7L, decoded?.createdAt)
        assertEquals(2, decoded?.protectedCount)
    }

    @Test
    fun `decodeExecuted returns null on malformed json instead of an empty list`() {
        assertEquals(listOf("content://x/1"), CleanupPlanCodec.decodeExecuted("""["content://x/1"]"""))
        assertNull(CleanupPlanCodec.decodeExecuted("not json"))
    }

    private fun plan(id: String, createdAt: Long): CleanupPlan = CleanupPlan(
        id = id,
        createdAt = createdAt,
        groups = listOf(
            CleanupPlanGroup(
                category = CleanupSuggestionKind.APP_NOISE,
                sourceApp = AppSource.WECHAT,
                members = listOf(CleanupPlanMember("content://x/1", 700L, 5L, keeper = false)),
                preselectedUris = setOf("content://x/1"),
            ),
        ),
        selectedUris = setOf("content://x/1"),
    )

    private fun exactDup(uri: String, sizeBytes: Long): OrganizeItem = OrganizeItem(
        uri = uri, isVideo = false, captureDate = 1L, sizeBytes = sizeBytes, relativePath = null, ocrText = null,
        pixelArea = null, labels = null, hasFace = false, aestheticScore = null, faceQualityScore = null,
        exactDupGroupKey = "m",
    )
}
