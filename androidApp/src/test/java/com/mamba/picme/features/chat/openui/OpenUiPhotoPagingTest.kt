package com.mamba.picme.features.chat.openui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenUiPhotoPagingTest {

    private fun ids(n: Int) = (1L..n.toLong()).toList()

    @Test
    fun `photoPageOf slices clamps and validates pageSize`() {
        assertEquals(PhotoPage(index = 0, count = 10, ids = ids(12)), photoPageOf(ids(110), pageSize = 12, page = 0))

        val last = photoPageOf(ids(110), pageSize = 12, page = 9)
        assertEquals(2, last?.ids?.size)
        assertEquals(9, last?.index)
        assertEquals(10, last?.count)

        assertEquals(9, photoPageOf(ids(110), 12, page = 99)?.index)
        assertEquals(0, photoPageOf(ids(110), 12, page = -3)?.index)

        val single = photoPageOf(ids(9), pageSize = 12, page = 0)
        assertEquals(1, single?.count)
        assertEquals(9, single?.ids?.size)

        val clampedSingle = photoPageOf(ids(10), pageSize = 12, page = 5)
        assertEquals(0, clampedSingle?.index)
        assertEquals(1, clampedSingle?.count)

        assertNull(photoPageOf(emptyList(), 12, 0))
        assertNull(photoPageOf(ids(10), 0, 0))
        assertNull(photoPageOf(ids(10), -1, 0))
    }

    @Test
    fun `pagedPhotoIdsOf keeps card ids first fills remainder and handles edge cases`() {
        val full = (1L..20L).toList()

        val result = pagedPhotoIdsOf(cardIds = listOf(5L, 6L, 7L), fullIds = full)
        assertEquals(listOf(5L, 6L, 7L), result.take(3))
        assertEquals(20, result.size)
        assertEquals(listOf(1L, 2L, 3L, 4L), result.drop(3).take(4))

        assertEquals(listOf(11L, 12L, 13L), pagedPhotoIdsOf(cardIds = listOf(11L, 12L, 13L), fullIds = full).take(3))
        assertEquals(listOf(1L, 2L, 3L), pagedPhotoIdsOf(cardIds = listOf(1L, 2L, 3L), fullIds = listOf(1L, 2L, 3L)))
        assertEquals(listOf(99L, 100L), pagedPhotoIdsOf(cardIds = listOf(99L, 100L), fullIds = full))
        assertEquals(emptyList<Long>(), pagedPhotoIdsOf(emptyList(), full))
    }
}
