package com.mamba.picme.features.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryViewRequestTest {
    @Test
    fun regionRequestKeepsIdsAndLabel() {
        val request = GalleryViewRequest(
            filter = GalleryViewFilter.REGION,
            mediaIds = listOf(2L, 1L),
            label = "2 photos",
        )

        assertEquals(GalleryViewFilter.REGION, request.filter)
        assertEquals(listOf(2L, 1L), request.mediaIds)
        assertEquals("2 photos", request.label)
    }

    @Test
    fun emptyRegionIdsMeanEmptyResultNotWholeGallery() {
        val request = GalleryViewRequest(filter = GalleryViewFilter.REGION, mediaIds = emptyList())

        assertTrue(request.mediaIds?.isEmpty() == true)
    }
}
