package com.mamba.picme.domain.person

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupPhotoCombosTest {

    private fun member(id: Long, name: String? = "P$id", isSelf: Boolean = false, faceCount: Int = 10) =
        GroupPhotoMember(personId = id, name = name, isSelf = isSelf, faceCount = faceCount)

    private fun media(id: Long, captureDate: Long = id * 1000, aestheticScore: Float? = null) =
        GroupPhotoMediaInfo(id = id, uri = "content://media/$id", captureDate = captureDate, aestheticScore = aestheticScore)

    // ── groupMediaByCombo ────────────────────────────────────

    @Test
    fun `groupMediaByCombo dedupes same person appearing twice in one photo`() {
        val rows = listOf(
            GroupPhotoFaceRow(mediaId = 1, personId = 1),
            GroupPhotoFaceRow(mediaId = 1, personId = 1),
            GroupPhotoFaceRow(mediaId = 1, personId = 2),
        )
        val grouped = GroupPhotoCombos.groupMediaByCombo(rows)
        assertEquals(mapOf(listOf(1L, 2L) to listOf(1L)), grouped)
    }

    @Test
    fun `groupMediaByCombo drops single-person photos`() {
        val rows = listOf(
            GroupPhotoFaceRow(mediaId = 1, personId = 1),
            GroupPhotoFaceRow(mediaId = 2, personId = 1),
            GroupPhotoFaceRow(mediaId = 2, personId = 1),
        )
        assertTrue(GroupPhotoCombos.groupMediaByCombo(rows).isEmpty())
    }

    @Test
    fun `groupMediaByCombo key is ascending member ids regardless of row order`() {
        val rows = listOf(
            GroupPhotoFaceRow(mediaId = 1, personId = 3),
            GroupPhotoFaceRow(mediaId = 1, personId = 1),
            GroupPhotoFaceRow(mediaId = 1, personId = 2),
            GroupPhotoFaceRow(mediaId = 2, personId = 2),
            GroupPhotoFaceRow(mediaId = 2, personId = 1),
        )
        val grouped = GroupPhotoCombos.groupMediaByCombo(rows)
        assertEquals(2, grouped.size)
        assertEquals(listOf(1L), grouped[listOf(1L, 2L, 3L)])
        assertEquals(listOf(2L), grouped[listOf(1L, 2L)])
    }

    @Test
    fun `groupMediaByCombo empty input yields empty map`() {
        assertTrue(GroupPhotoCombos.groupMediaByCombo(emptyList()).isEmpty())
    }

    // ── buildCombos：恰好集合语义 ─────────────────────────────

    @Test
    fun `buildCombos exact set semantics - photo with third person not in pair combo`() {
        val grouped = GroupPhotoCombos.groupMediaByCombo(
            listOf(
                GroupPhotoFaceRow(1, 1), GroupPhotoFaceRow(1, 2),
                GroupPhotoFaceRow(2, 1), GroupPhotoFaceRow(2, 2),
                GroupPhotoFaceRow(3, 1), GroupPhotoFaceRow(3, 2), GroupPhotoFaceRow(3, 3),
            )
        )
        val combos = GroupPhotoCombos.buildCombos(
            grouped,
            persons = (1L..3L).associateWith { member(it) },
            media = listOf(media(1), media(2), media(3)),
        )
        assertEquals(2, combos.size)
        val pair = combos.first { it.memberIds == listOf(1L, 2L) }
        assertEquals(2, pair.photoCount)
        val triple = combos.first { it.memberIds == listOf(1L, 2L, 3L) }
        assertEquals(1, triple.photoCount)
    }

    // ── buildCombos：排序 ────────────────────────────────────

    @Test
    fun `buildCombos sorts by photoCount desc then latestCaptureDate desc`() {
        val grouped = mapOf(
            listOf(1L, 2L) to listOf(1L),              // 1 张，最新 1000
            listOf(3L, 4L) to listOf(2L, 3L),          // 2 张，最新 3000
            listOf(5L, 6L) to listOf(4L),              // 1 张，最新 4000
        )
        val combos = GroupPhotoCombos.buildCombos(
            grouped,
            persons = (1L..6L).associateWith { member(it) },
            media = listOf(media(1, 1000), media(2, 2000), media(3, 3000), media(4, 4000)),
        )
        assertEquals(
            listOf(listOf(3L, 4L), listOf(5L, 6L), listOf(1L, 2L)),
            combos.map { it.memberIds },
        )
    }

    // ── buildCombos：成员展示序 ──────────────────────────────

    @Test
    fun `buildCombos members ordered self then named then faceCount desc then id asc`() {
        val persons = mapOf(
            1L to member(1, name = null, faceCount = 50),
            2L to member(2, name = "B", faceCount = 5),
            3L to member(3, name = "A", faceCount = 5),
            4L to member(4, name = null, isSelf = true, faceCount = 1),
            5L to member(5, name = null, faceCount = 50),
        )
        val combos = GroupPhotoCombos.buildCombos(
            mapOf(listOf(1L, 2L, 3L, 4L, 5L) to listOf(1L)),
            persons,
            listOf(media(1)),
        )
        assertEquals(1, combos.size)
        // self(4) → 已命名 faceCount 相同按 id 升序(2,3) → 未命名 faceCount 相同按 id 升序(1,5)
        assertEquals(listOf(4L, 2L, 3L, 1L, 5L), combos[0].members.map { it.personId })
    }

    // ── buildCombos：封面 ────────────────────────────────────

    @Test
    fun `buildCombos cover picks highest aesthetic score with null last`() {
        val combos = GroupPhotoCombos.buildCombos(
            mapOf(listOf(1L, 2L) to listOf(1L, 2L, 3L)),
            persons = (1L..2L).associateWith { member(it) },
            media = listOf(
                media(1, captureDate = 3000, aestheticScore = null),
                media(2, captureDate = 2000, aestheticScore = 5.0f),
                media(3, captureDate = 1000, aestheticScore = 7.0f),
            ),
        )
        assertEquals("content://media/3", combos[0].coverUri)
        assertEquals(3000L, combos[0].latestCaptureDate)
    }

    @Test
    fun `buildCombos cover tie on score picks latest captureDate`() {
        val combos = GroupPhotoCombos.buildCombos(
            mapOf(listOf(1L, 2L) to listOf(1L, 2L)),
            persons = (1L..2L).associateWith { member(it) },
            media = listOf(
                media(1, captureDate = 1000, aestheticScore = 6.0f),
                media(2, captureDate = 2000, aestheticScore = 6.0f),
            ),
        )
        assertEquals("content://media/2", combos[0].coverUri)
    }

    @Test
    fun `buildCombos all scores null cover picks latest photo`() {
        val combos = GroupPhotoCombos.buildCombos(
            mapOf(listOf(1L, 2L) to listOf(1L, 2L)),
            persons = (1L..2L).associateWith { member(it) },
            media = listOf(media(1, 1000), media(2, 2000)),
        )
        assertEquals("content://media/2", combos[0].coverUri)
    }

    // ── Review Focus 3：已删媒体 ─────────────────────────────

    @Test
    fun `buildCombos excludes deleted media from photoCount and drops empty combos`() {
        val grouped = mapOf(
            listOf(1L, 2L) to listOf(1L, 99L),   // 99 已删 → 1 张
            listOf(3L, 4L) to listOf(98L),        // 全部已删 → 组合剔除
        )
        val combos = GroupPhotoCombos.buildCombos(
            grouped,
            persons = (1L..4L).associateWith { member(it) },
            media = listOf(media(1)),
        )
        assertEquals(1, combos.size)
        assertEquals(listOf(1L, 2L), combos[0].memberIds)
        assertEquals(1, combos[0].photoCount)
    }

    // ── Review Focus 4：persons 行缺失 ───────────────────────

    @Test
    fun `buildCombos missing person row falls back to unnamed placeholder member`() {
        val combos = GroupPhotoCombos.buildCombos(
            mapOf(listOf(1L, 42L) to listOf(1L)),
            persons = mapOf(1L to member(1)),
            media = listOf(media(1)),
        )
        assertEquals(1, combos.size)
        val placeholder = combos[0].members.first { it.personId == 42L }
        assertNull(placeholder.name)
        assertFalse(placeholder.isSelf)
        assertEquals(0, placeholder.faceCount)
        assertEquals(listOf(1L, 42L), combos[0].memberIds)
    }

    @Test
    fun `buildCombos empty input yields empty list`() {
        assertTrue(GroupPhotoCombos.buildCombos(emptyMap(), emptyMap(), emptyList()).isEmpty())
    }
}
