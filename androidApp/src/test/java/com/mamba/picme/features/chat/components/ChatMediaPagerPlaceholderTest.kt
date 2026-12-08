package com.mamba.picme.features.chat.components

import com.mamba.picme.agent.core.model.context.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * [placeholderMediaAsset]：content://media/ 系统媒体（OpenUI 句柄回退 uri）
 * 不得被当成 chat 私有占位图——否则分享/删除等依赖 Room 行的回调静默空操作。
 */
class ChatMediaPagerPlaceholderTest {

    @Test
    fun `content media image uri synthesizes real negative id and photo type`() {
        val asset = placeholderMediaAsset("content://media/external/images/media/366497")
        assertNotEquals(CHAT_PLACEHOLDER_ASSET_ID, asset.id)
        assertEquals(-3664971L, asset.id)
        assertEquals(MediaType.PHOTO, asset.type)
        assertEquals("content://media/external/images/media/366497", asset.uri)
        assertEquals("366497", asset.fileName)
    }

    @Test
    fun `content media video uri maps to video type`() {
        val asset = placeholderMediaAsset("content://media/external/video/media/366497")
        assertEquals(-3664972L, asset.id)
        assertEquals(MediaType.VIDEO, asset.type)
    }

    @Test
    fun `content media uri without numeric id keeps placeholder id`() {
        val asset = placeholderMediaAsset("content://media/external/images/media/abc")
        assertEquals(CHAT_PLACEHOLDER_ASSET_ID, asset.id)
    }
}

