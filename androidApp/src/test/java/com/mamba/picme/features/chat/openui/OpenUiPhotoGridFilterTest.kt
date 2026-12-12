package com.mamba.picme.features.chat.openui

import org.junit.Assert.assertEquals
import org.junit.Test

class OpenUiPhotoGridFilterTest {

    private fun photo(uri: String) = OpenUiPhoto(uri = uri, faceFocusY = null)

    @Test
    fun `filterLiveGridIds removes deleted and post-resolve dead cells while keeping loading placeholders`() {
        val ids3 = listOf(1L, 2L, 3L)
        val allResolved = mapOf(
            1L to photo("content://media/1"),
            2L to photo("content://media/2"),
            3L to photo("content://media/3"),
        )
        assertEquals(listOf(1L, 3L), filterLiveGridIds(ids3, allResolved, setOf("content://media/2"), resolveDone = true))
        assertEquals(listOf(1L, 2L, 3L), filterLiveGridIds(ids3, allResolved, setOf("content://media/999"), resolveDone = true))
        assertEquals(emptyList<Long>(), filterLiveGridIds(listOf(1L, 2L), allResolved, setOf("content://media/1", "content://media/2"), resolveDone = true))

        val partialResolved = mapOf(1L to photo("content://media/1"))
        assertEquals(listOf(1L, 2L, 3L), filterLiveGridIds(ids3, partialResolved, emptySet(), resolveDone = false))
        assertEquals(listOf(1L), filterLiveGridIds(ids3, partialResolved, emptySet(), resolveDone = true))
    }
}
