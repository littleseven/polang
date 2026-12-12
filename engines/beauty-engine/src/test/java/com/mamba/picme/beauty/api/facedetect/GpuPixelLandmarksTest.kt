package com.mamba.picme.beauty.api.facedetect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GpuPixelLandmarksTest {

    @Test
    fun fromFloatArray_extractsCompletePointsUpToLimit() {
        listOf(
            Triple(106, 212, 106),
            Triple(150, 300, 106),
            Triple(50, 100, 50),
            Triple(1, 2, 1),
            Triple(106, 213, 106)
        ).forEach { (points, length, expectedPoints) ->
            val floats = FloatArray(length) { index -> index / length.toFloat() }
            val result = GpuPixelLandmarks.fromFloatArray(floats)

            assertTrue("hasFace for $points input points", result.hasFace)
            assertEquals("Extracted point count", expectedPoints, result.rawPoints.size / 2)
        }
    }

    @Test
    fun fromFloatArray_preservesCoordinateValuesIncludingZero() {
        val floats = FloatArray(106 * 2) { index ->
            val point = index / 2
            if (index % 2 == 0) point * 0.001f else point * 0.002f
        }

        listOf(floats, FloatArray(106 * 2)).forEach { input ->
            val result = GpuPixelLandmarks.fromFloatArray(input)

            assertTrue(result.hasFace)
            for (index in input.indices) {
                assertEquals("Coordinate $index", input[index], result.rawPoints[index], 0.0001f)
            }
        }
    }

    @Test
    fun fromFloatArray_nullAndEmptyInput_returnsEmptyResult() {
        listOf(null, FloatArray(0)).forEach { input ->
            val result = GpuPixelLandmarks.fromFloatArray(input)

            assertFalse(result.hasFace)
            assertEquals(0, result.points.size)
        }
    }
}
