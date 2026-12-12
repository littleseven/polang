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

    @Test
    fun `groupMediaByCombo dedupes faces, drops single-person photos, normalizes ascending keys, and handles empty`() {
        assertTrue(GroupPhotoCombos.groupMediaByCombo(emptyList()).isEmpty())

        val singleOnly = listOf(
            GroupPhotoFaceRow(mediaId = 1, personId = 1),
            GroupPhotoFaceRow(mediaId = 2, personId = 1),
            GroupPhotoFaceRow(mediaId = 2, personId = 1),
        )
        assertTrue(GroupPhotoCombos.groupMediaByCombo(singleOnly).isEmpty())

        val mixed = listOf(
            GroupPhotoFaceRow(mediaId = 1, personId = 3),
            GroupPhotoFaceRow(mediaId = 1, personId = 1),
            GroupPhotoFaceRow(mediaId = 1, personId = 2),
            GroupPhotoFaceRow(mediaId = 1, personId = 2),
            GroupPhotoFaceRow(mediaId = 2, personId = 2),
            GroupPhotoFaceRow(mediaId = 2, personId = 1),
        )
        val grouped = GroupPhotoCombos.groupMediaByCombo(mixed)
        assertEquals(2, grouped.size)
        assertEquals(listOf(1L), grouped[listOf(1L, 2L, 3L)])
        assertEquals(listOf(2L), grouped[listOf(1L, 2L)])
    }

    @Test
    fun `buildCombos enforces exact-set semantics, combo sorting, member display order, and cover selection`() {
        val grouped = GroupPhotoCombos.groupMediaByCombo(
            listOf(
                GroupPhotoFaceRow(1, 1), GroupPhotoFaceRow(1, 2),
                GroupPhotoFaceRow(2, 1), GroupPhotoFaceRow(2, 2),
                GroupPhotoFaceRow(3, 1), GroupPhotoFaceRow(3, 2), GroupPhotoFaceRow(3, 3),
                GroupPhotoFaceRow(4, 3), GroupPhotoFaceRow(4, 4),
            )
        )
        val combos = GroupPhotoCombos.buildCombos(
            grouped,
            persons = (1L..4L).associateWith { member(it) },
            media = listOf(
                media(1, captureDate = 1000, aestheticScore = 5.0f),
                media(2, captureDate = 2000, aestheticScore = 7.0f),
                media(3, captureDate = 3000, aestheticScore = null),
                media(4, captureDate = 4000, aestheticScore = null),
            ),
        )
        // Sorted by photoCount desc, then latestCaptureDate desc
        assertEquals(listOf(listOf(1L, 2L), listOf(3L, 4L), listOf(1L, 2L, 3L)), combos.map { it.memberIds })
        assertEquals(2, combos[0].photoCount)
        assertEquals("content://media/2", combos[0].coverUri)

        // Cover tie on score or all-null picks latest captureDate
        val tieCover = GroupPhotoCombos.buildCombos(
            mapOf(listOf(1L, 2L) to listOf(1L, 2L)),
            persons = (1L..2L).associateWith { member(it) },
            media = listOf(media(1, 1000, 6.0f), media(2, 2000, 6.0f)),
        )
        assertEquals("content://media/2", tieCover[0].coverUri)

        // Member ordering: self -> named -> faceCount desc -> id asc
        val persons = mapOf(
            1L to member(1, name = null, faceCount = 50),
            2L to member(2, name = "B", faceCount = 5),
            3L to member(3, name = "A", faceCount = 5),
            4L to member(4, name = null, isSelf = true, faceCount = 1),
            5L to member(5, name = null, faceCount = 50),
        )
        val ordered = GroupPhotoCombos.buildCombos(
            mapOf(listOf(1L, 2L, 3L, 4L, 5L) to listOf(1L)),
            persons,
            listOf(media(1)),
        )
        assertEquals(listOf(4L, 2L, 3L, 1L, 5L), ordered[0].members.map { it.personId })
    }

    @Test
    fun `buildCombos excludes deleted media, creates placeholder for missing person, and handles empty`() {
        assertTrue(GroupPhotoCombos.buildCombos(emptyMap(), emptyMap(), emptyList()).isEmpty())

        val combos = GroupPhotoCombos.buildCombos(
            mapOf(
                listOf(1L, 42L) to listOf(1L, 99L),
                listOf(3L, 4L) to listOf(98L),
            ),
            persons = mapOf(1L to member(1)),
            media = listOf(media(1)),
        )
        assertEquals(1, combos.size)
        assertEquals(listOf(1L, 42L), combos[0].memberIds)
        assertEquals(1, combos[0].photoCount)
        val placeholder = combos[0].members.first { it.personId == 42L }
        assertNull(placeholder.name)
        assertFalse(placeholder.isSelf)
        assertEquals(0, placeholder.faceCount)
    }
}
