package com.mamba.picme.beauty.internal.facedetect

import com.mamba.picme.beauty.api.facedetect.FaceDetectionSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Face106ToWarpParamsTest {

    private fun createCenteredLandmarks(): FloatArray {
        val landmarks = FloatArray(106 * 2)
        for (index in 0..32) {
            val angle = 2 * Math.PI * index / 33
            landmarks[index * 2] = 0.5f + 0.2f * kotlin.math.cos(angle).toFloat()
            landmarks[index * 2 + 1] = 0.5f + 0.2f * kotlin.math.sin(angle).toFloat()
        }
        for (index in 33..105) {
            landmarks[index * 2] = 0.5f
            landmarks[index * 2 + 1] = 0.5f
        }
        return landmarks
    }

    private fun createKnownLandmarks(): FloatArray {
        val landmarks = createCenteredLandmarks()
        val leftEyeOuter = listOf(
            0.4f to 0.4f, 0.42f to 0.38f, 0.44f to 0.4f,
            0.44f to 0.42f, 0.42f to 0.44f, 0.4f to 0.42f
        )
        leftEyeOuter.forEachIndexed { index, point ->
            landmarks[(52 + index) * 2] = point.first
            landmarks[(52 + index) * 2 + 1] = point.second
        }
        landmarks[72 * 2] = 0.55f
        landmarks[72 * 2 + 1] = 0.41f
        landmarks[73 * 2] = 0.55f
        landmarks[73 * 2 + 1] = 0.43f

        val rightEyeOuter = listOf(
            0.6f to 0.4f, 0.58f to 0.38f, 0.56f to 0.4f,
            0.56f to 0.42f, 0.58f to 0.44f, 0.6f to 0.42f
        )
        rightEyeOuter.forEachIndexed { index, point ->
            landmarks[(58 + index) * 2] = point.first
            landmarks[(58 + index) * 2 + 1] = point.second
        }
        landmarks[75 * 2] = 0.45f
        landmarks[75 * 2 + 1] = 0.41f
        landmarks[76 * 2] = 0.45f
        landmarks[76 * 2 + 1] = 0.43f

        for (index in 84..95) {
            landmarks[index * 2] = 0.5f
            landmarks[index * 2 + 1] = 0.6f
        }
        for (index in 96..103) {
            landmarks[index * 2] = 0.5f
            landmarks[index * 2 + 1] = 0.62f
        }
        landmarks[87 * 2] = 0.5f
        landmarks[87 * 2 + 1] = 0.58f
        landmarks[93 * 2] = 0.5f
        landmarks[93 * 2 + 1] = 0.64f
        return landmarks
    }

    @Test
    fun convert_centeredFace_preservesMetadataAndSource() {
        val landmarks = createCenteredLandmarks()
        val result = Face106ToWarpParams.convert(landmarks, FaceDetectionSource.MEDIAPIPE)

        assertTrue(result.hasFace)
        assertEquals(FaceDetectionSource.MEDIAPIPE, result.detectionSource)
        assertEquals(0.5f, result.faceCenterX, 0.001f)
        assertEquals(0.5f, result.faceCenterY, 0.001f)
        assertTrue(result.bigBeautyLandmarks.hasFace)
        assertEquals(106, result.bigBeautyLandmarks.rawPoints.size / 2)
        assertEquals(
            FaceDetectionSource.MNN,
            Face106ToWarpParams.convert(landmarks, FaceDetectionSource.MNN).detectionSource
        )
    }

    @Test
    fun convert_calculatesFaceEyeAndMouthCenters() {
        val result = Face106ToWarpParams.convert(createKnownLandmarks())

        assertEquals(0.5f, result.faceCenterX, 0.001f)
        assertEquals(0.5f, result.faceCenterY, 0.001f)
        assertEquals(0.4525f, result.leftEyeX, 0.001f)
        assertEquals(0.4125f, result.leftEyeY, 0.001f)
        assertEquals(0.5475f, result.rightEyeX, 0.001f)
        assertEquals(0.4125f, result.rightEyeY, 0.001f)
        assertEquals(0.5f, result.mouthCenterX, 0.001f)
        assertEquals(0.608f, result.mouthCenterY, 0.001f)
    }

    @Test
    fun convert_extractsExpectedContours() {
        val result = Face106ToWarpParams.convert(createKnownLandmarks())

        assertEquals(33, result.contourPoints.size)
        assertEquals(9, result.leftEyeContourPoints.size)
        assertEquals(9, result.rightEyeContourPoints.size)
        assertEquals(20, result.lipOuterContourPoints.size)
    }

    @Test
    fun convert_calculatesAndClampsFaceRadius() {
        assertEquals(
            0.2f,
            Face106ToWarpParams.convert(createKnownLandmarks()).faceRadius,
            0.001f
        )
        assertEquals(
            0.12f,
            Face106ToWarpParams.convert(FloatArray(106 * 2) { 0.5f }).faceRadius,
            0.001f
        )
    }

    @Test
    fun convert_rejectsInvalidLandmarkArrays() {
        listOf(FloatArray(0), FloatArray(100)).forEach { input ->
            val result = runCatching { Face106ToWarpParams.convert(input) }

            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        }
    }
}
