package com.mamba.picme.features.gallery.components

import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.model.MediaEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MediaEntityToMediaAssetTest {
    private fun entity(id: Long = 1L, faceFocusY: Float? = null) = MediaEntity(
        id = id,
        uri = "content://media/$id",
        type = MediaType.PHOTO,
        captureDate = 1_000L,
        fileName = "img_$id.jpg",
        faceFocusY = faceFocusY
    )

    @Test
    fun toMediaAsset_mapsCoreFieldsAndPreservesFaceFocusY() {
        val withFocus = entity(id = 7L, faceFocusY = 0.25f).toMediaAsset()
        assertEquals(7L, withFocus.id)
        assertEquals("content://media/7", withFocus.uri)
        assertEquals(MediaType.PHOTO, withFocus.type)
        assertNotNull(withFocus.faceFocusY)
        assertEquals(0.25f, requireNotNull(withFocus.faceFocusY), 0.0001f)

        assertNull(entity(id = 42L, faceFocusY = null).toMediaAsset().faceFocusY)
    }
}
