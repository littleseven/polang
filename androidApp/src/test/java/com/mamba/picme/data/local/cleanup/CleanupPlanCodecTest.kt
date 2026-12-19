package com.mamba.picme.data.local.cleanup

import com.mamba.picme.data.local.entity.CleanupPlanEntity
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanMember
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.domain.organize.AppOrigin
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupPlanCodecTest {

    @Test
    fun `toEntity and decode round-trip all fields, keep column-owned metadata out of payload, and handle legacy payloads`() {
        val plan = CleanupPlan(
            id = "p1",
            createdAt = 11L,
            groups = listOf(
                CleanupPlanGroup(
                    category = CleanupSuggestionKind.EXACT_DUP,
                    sourceApp = AppSource.WECHAT,
                    members = listOf(
                        CleanupPlanMember("content://x/K", 30L, 5L, keeper = true),
                        CleanupPlanMember("content://x/M", 10L, 5L, keeper = false, mustKeep = true),
                        CleanupPlanMember("content://x/a", 10L, 5L, keeper = false),
                    ),
                    preselectedUris = setOf("content://x/a"),
                    origin = AppOrigin.RECEIVED,
                ),
            ),
            selectedUris = setOf("content://x/a"),
            executedUris = listOf("content://x/a"),
            protectedCount = 3,
            status = CleanupPlanStatus.COMPLETED,
            completedAt = 99L,
            approvedAt = 88L,
            scopeCategory = CleanupSuggestionKind.EXACT_DUP,
        )
        val entity = CleanupPlanCodec.toEntity(plan, updatedAt = 42L)
        assertEquals("p1", entity.id)
        assertEquals("COMPLETED", entity.status)
        assertEquals(88L, entity.approvedAt)
        val root = JSONObject(entity.payloadJson)
        assertFalse(root.has("id"))
        assertFalse(root.has("createdAt"))
        assertFalse(entity.payloadJson.contains("approvedAt"))
        assertTrue(entity.payloadJson.contains("\"mustKeep\":true"))
        assertEquals(plan, CleanupPlanCodec.decode(entity))

        // Legacy payload without scopeCategory or mustKeep, and with old id/createdAt keys
        val legacyPayload = """
            {"id":"legacy-payload","createdAt":1,"protectedCount":2,"selectedUris":["content://x/1"],
             "groups":[{"category":"APP_NOISE","sourceApp":"WECHAT","preselectedUris":["content://x/1"],
                        "members":[{"uri":"content://x/1","sizeBytes":700,"captureDate":5,"keeper":false}]}]}
        """.trimIndent()
        val legacyEntity = CleanupPlanEntity(
            id = "legacy-row", createdAt = 7L, updatedAt = 1L, status = "DRAFT",
            payloadJson = legacyPayload, executedJson = "[]", completedAt = null,
        )
        val decoded = CleanupPlanCodec.decode(legacyEntity)
        assertEquals("legacy-row", decoded?.id)
        assertEquals(7L, decoded?.createdAt)
        assertEquals(2, decoded?.protectedCount)
        assertNull(decoded?.scopeCategory)
        assertEquals(false, decoded?.groups?.single()?.members?.single()?.mustKeep)
        assertNull(decoded?.groups?.single()?.origin)
    }

    @Test
    fun `decode strips non-selectable uris from selectedUris while preserving executedUris`() {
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
    fun `malformed payload and executed json return null instead of throwing`() {
        val badEntity = CleanupPlanEntity(
            id = "bad", createdAt = 1L, updatedAt = 1L, status = "DRAFT",
            payloadJson = "{not json", executedJson = "[]", completedAt = null,
        )
        assertNull(CleanupPlanCodec.decode(badEntity))
        assertEquals(listOf("content://x/1"), CleanupPlanCodec.decodeExecuted("""["content://x/1"]"""))
        assertNull(CleanupPlanCodec.decodeExecuted("not json"))
    }
}
