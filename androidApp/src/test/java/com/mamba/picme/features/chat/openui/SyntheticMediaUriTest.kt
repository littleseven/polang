package com.mamba.picme.features.chat.openui

import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.repository.MediaRepositoryImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyntheticMediaUriTest {

    @Test
    fun `syntheticMediaUri decodes photo and video ids rejects invalid inputs and round-trips encoder`() {
        assertEquals("content://media/external/images/media/366497", MediaRepositoryImpl.syntheticMediaUri(-3664971L))
        assertEquals("content://media/external/video/media/366497", MediaRepositoryImpl.syntheticMediaUri(-3664972L))

        listOf(12345L, 0L, -1L, -2L, -3664973L, -3664979L, -3664970L, Long.MIN_VALUE).forEach { invalid ->
            assertNull("id=$invalid", MediaRepositoryImpl.syntheticMediaUri(invalid))
        }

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
