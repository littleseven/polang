package com.mamba.picme.features.chat.components

import com.mamba.picme.agent.core.model.context.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ChatMediaPagerPlaceholderTest {

    @Test
    fun `placeholderMediaAsset synthesizes ids for content media uris and falls back for invalid`() {
        val image = placeholderMediaAsset("content://media/external/images/media/366497")
        assertNotEquals(CHAT_PLACEHOLDER_ASSET_ID, image.id)
        assertEquals(-3664971L, image.id)
        assertEquals(MediaType.PHOTO, image.type)
        assertEquals("content://media/external/images/media/366497", image.uri)
        assertEquals("366497", image.fileName)

        val video = placeholderMediaAsset("content://media/external/video/media/366497")
        assertEquals(-3664972L, video.id)
        assertEquals(MediaType.VIDEO, video.type)

        assertEquals(CHAT_PLACEHOLDER_ASSET_ID, placeholderMediaAsset("content://media/external/images/media/abc").id)
    }
}
