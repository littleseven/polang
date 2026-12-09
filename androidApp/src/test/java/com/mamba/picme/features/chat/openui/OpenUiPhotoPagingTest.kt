package com.mamba.picme.features.chat.openui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [photoPageOf]：PhotoGrid 卡内分页纯逻辑（每页大小 = 原卡内张数）。 */
class OpenUiPhotoPagingTest {

    private fun ids(n: Int) = (1L..n.toLong()).toList()

    @Test
    fun `first page takes pageSize ids`() {
        val page = photoPageOf(ids(110), pageSize = 12, page = 0)
        assertEquals(PhotoPage(index = 0, count = 10, ids = ids(12)), page)
    }

    @Test
    fun `last page carries remainder`() {
        val page = photoPageOf(ids(110), pageSize = 12, page = 9)
        assertEquals(2, page?.ids?.size)
        assertEquals(9, page?.index)
        assertEquals(10, page?.count)
    }

    @Test
    fun `page index is clamped into range`() {
        assertEquals(9, photoPageOf(ids(110), 12, page = 99)?.index)
        assertEquals(0, photoPageOf(ids(110), 12, page = -3)?.index)
    }

    @Test
    fun `single page when not exceeding pageSize`() {
        val page = photoPageOf(ids(9), pageSize = 12, page = 0)
        assertEquals(1, page?.count)
        assertEquals(9, page?.ids?.size)
    }

    @Test
    fun `empty input or invalid pageSize returns null`() {
        assertNull(photoPageOf(emptyList(), 12, 0))
        assertNull(photoPageOf(ids(10), 0, 0))
        assertNull(photoPageOf(ids(10), -1, 0))
    }

    @Test
    fun `page beyond empty last still clamps to last`() {
        val page = photoPageOf(ids(10), pageSize = 12, page = 5)
        assertEquals(0, page?.index)
        assertEquals(1, page?.count)
    }

    // ── pagedPhotoIdsOf：卡内 ids 打头 + 全集补余 ──

    @Test
    fun `card ids stay first and full set fills the rest`() {
        val result = pagedPhotoIdsOf(cardIds = listOf(5L, 6L, 7L), fullIds = (1L..20L).toList())
        assertEquals(listOf(5L, 6L, 7L), result.take(3))
        assertEquals(20, result.size)
        assertEquals(listOf(1L, 2L, 3L, 4L), result.drop(3).take(4))
    }

    @Test
    fun `non prefix card selection keeps its own first page`() {
        val result = pagedPhotoIdsOf(cardIds = listOf(11L, 12L, 13L), fullIds = (1L..20L).toList())
        assertEquals(listOf(11L, 12L, 13L), result.take(3))
    }

    @Test
    fun `no paging when full set is not larger`() {
        val result = pagedPhotoIdsOf(cardIds = listOf(1L, 2L, 3L), fullIds = listOf(1L, 2L, 3L))
        assertEquals(listOf(1L, 2L, 3L), result)
    }

    @Test
    fun `card ids not belonging to full set falls back to card ids`() {
        val result = pagedPhotoIdsOf(cardIds = listOf(99L, 100L), fullIds = (1L..20L).toList())
        assertEquals(listOf(99L, 100L), result)
    }

    @Test
    fun `empty card ids yields empty`() {
        assertEquals(emptyList<Long>(), pagedPhotoIdsOf(emptyList(), (1L..20L).toList()))
    }
}
