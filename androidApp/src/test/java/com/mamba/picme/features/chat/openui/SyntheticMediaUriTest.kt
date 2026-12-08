package com.mamba.picme.features.chat.openui

import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.repository.MediaRepositoryImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [MediaRepositoryImpl.syntheticMediaUri]：负合成 id（-(mediaStoreId*10+salt)）→ MediaStore content uri 反推。
 * 句柄 payload 里的 id 在 Room 行被清/重建后仍可还原出真实媒体引用（不查 Room）。
 */
class SyntheticMediaUriTest {

    @Test
    fun `photo synthetic id maps to images uri`() {
        assertEquals(
            "content://media/external/images/media/366497",
            MediaRepositoryImpl.syntheticMediaUri(-3664971L),
        )
    }

    @Test
    fun `video synthetic id maps to video uri`() {
        assertEquals(
            "content://media/external/video/media/366497",
            MediaRepositoryImpl.syntheticMediaUri(-3664972L),
        )
    }

    @Test
    fun `positive id is not synthetic and returns null`() {
        assertNull(MediaRepositoryImpl.syntheticMediaUri(12345L))
        assertNull(MediaRepositoryImpl.syntheticMediaUri(0L))
    }

    @Test
    fun `zero mediaStoreId returns null`() {
        assertNull(MediaRepositoryImpl.syntheticMediaUri(-1L))
        assertNull(MediaRepositoryImpl.syntheticMediaUri(-2L))
    }

    @Test
    fun `unknown salt returns null`() {
        assertNull(MediaRepositoryImpl.syntheticMediaUri(-3664973L))
        assertNull(MediaRepositoryImpl.syntheticMediaUri(-3664979L))
        assertNull(MediaRepositoryImpl.syntheticMediaUri(-3664970L))
    }

    @Test
    fun `min value does not crash`() {
        assertNull(MediaRepositoryImpl.syntheticMediaUri(Long.MIN_VALUE))
    }

    @Test
    fun `round trip with encoder keeps mediaStore id and type`() {
        listOf(1L, 366497L, 900000L).forEach { mediaStoreId ->
            MediaType.entries.forEach { type ->
                val encoded = MediaRepositoryImpl.syntheticMediaId(mediaStoreId, type)
                val expected = if (type == MediaType.VIDEO) {
                    "content://media/external/video/media/$mediaStoreId"
                } else {
                    "content://media/external/images/media/$mediaStoreId"
                }
                assertEquals(expected, MediaRepositoryImpl.syntheticMediaUri(encoded))
            }
        }
    }
}
