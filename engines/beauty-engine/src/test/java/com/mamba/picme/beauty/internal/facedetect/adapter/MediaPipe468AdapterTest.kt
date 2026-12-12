package com.mamba.picme.beauty.internal.facedetect.adapter

import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaPipe468AdapterTest {

    private val adapter = MediaPipe468Adapter()

    @Test
    fun adapt_appliesLensMirroringToXOnly() {
        listOf(
            MirrorCase(x = 0.3f, y = 0.4f, lensFacing = 0, expectedX = 0.7f),
            MirrorCase(x = 0.3f, y = 0.4f, lensFacing = 1, expectedX = 0.3f),
            MirrorCase(x = 0.5f, y = 0.5f, lensFacing = 0, expectedX = 0.5f),
            MirrorCase(x = 0.5f, y = 0.5f, lensFacing = 1, expectedX = 0.5f),
            MirrorCase(x = 0.2f, y = 0.5f, lensFacing = 0, expectedX = 0.8f)
        ).forEach { case ->
            val result = adapter.adapt(createFakeLandmarks(case.x, case.y), lensFacing = case.lensFacing)

            assertTrue(result.isSuccess)
            val unified = result.getOrThrow()
            assertEquals("Mirrored X for $case", case.expectedX, unified[0], 0.001f)
            assertEquals("Unchanged Y for $case", case.y, unified[1], 0.001f)
        }
    }

    @Test
    fun adapt_withInsufficientLandmarksReturnsFailure() {
        val result = adapter.adapt(List(10) { createMockLandmark(0f, 0f) }, lensFacing = 0)

        assertTrue(result.isFailure)
    }

    private fun createFakeLandmarks(centerX: Float, centerY: Float): List<NormalizedLandmark> {
        return List(468) { createMockLandmark(centerX, centerY) }
    }

    private fun createMockLandmark(x: Float, y: Float): NormalizedLandmark {
        return mockk<NormalizedLandmark>(relaxed = true) {
            every { x() } returns x
            every { y() } returns y
        }
    }

    private data class MirrorCase(
        val x: Float,
        val y: Float,
        val lensFacing: Int,
        val expectedX: Float
    )
}
