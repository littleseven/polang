package com.mamba.picme.features.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * FaceDetectionCache 缓存逻辑测试
 */
class FaceDetectionCacheTest {

    @Before
    fun setUp() {
        FaceDetectionCache.clear()
    }

    @Test
    fun `update and get use defensive copies, overwrite sequentially, and survive clear-reupdate`() {
        val input = FloatArray(212) { it / 212f }
        FaceDetectionCache.updateLandmarks106(input)
        input[0] = 999f

        val copy1 = FaceDetectionCache.getCachedLandmarks106()!!
        val copy2 = FaceDetectionCache.getCachedLandmarks106()!!
        assertEquals(0f, copy1[0], 0.0001f)
        copy1[0] = 888f
        assertEquals(0f, copy2[0], 0.0001f)
        assertEquals(0f, FaceDetectionCache.getCachedLandmarks106()!![0], 0.0001f)

        for (i in 0..3) {
            FaceDetectionCache.updateLandmarks106(FloatArray(212) { i / 10f })
            assertTrue(FaceDetectionCache.isValid())
            assertEquals(i / 10f, FaceDetectionCache.getCachedLandmarks106()!![0], 0.0001f)
        }

        FaceDetectionCache.clear()
        FaceDetectionCache.clear()
        assertFalse(FaceDetectionCache.isValid())
        assertNull(FaceDetectionCache.getCachedLandmarks106())

        FaceDetectionCache.updateLandmarks106(FloatArray(212) { 0.2f })
        assertTrue(FaceDetectionCache.isValid())
        assertEquals(0.2f, FaceDetectionCache.getCachedLandmarks106()!![0], 0.0001f)
    }

    @Test
    fun `getCachedLandmarks106 and isValid reflect empty, populated, cleared, and zero-length states`() {
        assertFalse(FaceDetectionCache.isValid())
        assertNull(FaceDetectionCache.getCachedLandmarks106())

        val data = FloatArray(212) { it / 212f }
        FaceDetectionCache.updateLandmarks106(data)
        assertTrue(FaceDetectionCache.isValid())
        assertArrayEquals(data, FaceDetectionCache.getCachedLandmarks106(), 0.0001f)

        FaceDetectionCache.updateLandmarks106(FloatArray(0))
        val empty = FaceDetectionCache.getCachedLandmarks106()
        assertNotNull(empty)
        assertEquals(0, empty!!.size)

        FaceDetectionCache.clear()
        assertFalse(FaceDetectionCache.isValid())
        assertNull(FaceDetectionCache.getCachedLandmarks106())
    }
}
