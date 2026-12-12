package com.mamba.picme.features.gallery

import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.local.MediaDao
import com.mamba.picme.data.model.MediaEntity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class GalleryRegionMediaTest {
    @Test
    fun regionLoadDeduplicatesChunksAndSortsByCaptureDate() = runTest {
        val dao = mockk<MediaDao>()
        val chunks = mutableListOf<List<Long>>()
        coEvery { dao.getMediaByIds(any()) } answers {
            val ids = firstArg<List<Long>>()
            chunks += ids
            ids.filter { it % 2L == 0L }.map { id ->
                MediaEntity(
                    id = id,
                    uri = "content://test/$id",
                    type = MediaType.PHOTO,
                    captureDate = id,
                    fileName = "$id.jpg",
                )
            }
        }

        val result = loadGalleryRegionMedia(dao, (1L..1001L).toList() + 1L)

        assertEquals(listOf(999, 2), chunks.map { it.size })
        assertEquals(500, result.size)
        assertEquals(1000L, result.first().id)
        assertEquals(result.sortedByDescending { it.captureDate }, result)
    }

    @Test
    fun emptyRegionDoesNotQueryOrFallBackToWholeGallery() = runTest {
        val dao = mockk<MediaDao>(relaxed = true)

        val result = loadGalleryRegionMedia(dao, emptyList())

        assertEquals(emptyList<Any>(), result)
        coVerify(exactly = 0) { dao.getMediaByIds(any()) }
    }
}
