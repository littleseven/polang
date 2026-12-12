package com.mamba.picme.features.camera

import androidx.camera.core.CameraSelector
import com.mamba.picme.beauty.api.BeautySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [QA] 相机算法纯函数单元测试
 */
class CameraAlgorithmTest {

    @Test
    fun `resolveNextBeautySettings handles explicit toggle and auto-enable or auto-disable`() {
        val toggleOn = resolveNextBeautySettings(
            BeautySettings(enabled = false, smoothing = 50f),
            BeautySettings(enabled = true, smoothing = 50f)
        )
        assertTrue(toggleOn.enabled)
        assertEquals(50f, toggleOn.smoothing, 0.001f)

        val autoEnable = resolveNextBeautySettings(
            BeautySettings(enabled = false, smoothing = 0f),
            BeautySettings(enabled = false, smoothing = 50f)
        )
        assertTrue(autoEnable.enabled)
        assertEquals(50f, autoEnable.smoothing, 0.001f)

        val autoDisable = resolveNextBeautySettings(
            BeautySettings(enabled = true, smoothing = 50f),
            BeautySettings(enabled = true, smoothing = 0f, lipColor = 0f, blush = 0f)
        )
        assertFalse(autoDisable.enabled)

        val toggleOff = resolveNextBeautySettings(
            BeautySettings(enabled = true, smoothing = 50f),
            BeautySettings(enabled = false, smoothing = 50f)
        )
        assertFalse(toggleOff.enabled)
        assertEquals(50f, toggleOff.smoothing, 0.001f)
    }

    @Test
    fun `nextLensFacing, toCameraAspectRatio, and whiteBalanceTemperatureKelvin map presets and fallbacks`() {
        assertEquals(CameraSelector.LENS_FACING_FRONT, nextLensFacing(CameraSelector.LENS_FACING_BACK))
        assertEquals(CameraSelector.LENS_FACING_BACK, nextLensFacing(CameraSelector.LENS_FACING_FRONT))
        assertEquals(CameraSelector.LENS_FACING_BACK, nextLensFacing(nextLensFacing(CameraSelector.LENS_FACING_BACK)))

        val ratioCases = listOf(
            AspectRatio.RATIO_4_3 to AspectRatio.RATIO_4_3,
            AspectRatio.RATIO_16_9 to AspectRatio.RATIO_16_9,
            AspectRatio.RATIO_FULL to AspectRatio.RATIO_16_9,
            999 to AspectRatio.RATIO_4_3,
        )
        for ((input, expected) in ratioCases) {
            assertEquals("ratio=$input", expected, toCameraAspectRatio(input))
        }

        val wbCases = listOf(
            0 to 5000f,
            1 to 5600f,
            2 to 6200f,
            3 to 3600f,
            4 to 4400f,
            99 to 5000f,
        )
        for ((input, expected) in wbCases) {
            assertEquals("wb=$input", expected, whiteBalanceTemperatureKelvin(input), 0.001f)
        }
    }
}
