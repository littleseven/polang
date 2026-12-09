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
}
