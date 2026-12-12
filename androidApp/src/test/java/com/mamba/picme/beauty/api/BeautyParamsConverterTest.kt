package com.mamba.picme.beauty.api

import com.mamba.picme.beauty.render.StyleEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [QA] BeautySettings → BeautyParams 转换单元测试
 */
class BeautyParamsConverterTest {

    @Test
    fun `toBeautyParams respects enabled gate and hasAnyEffect guard`() {
        val defaultParams = BeautySettings().toBeautyParams()
        assertFalse(defaultParams.enabled)
        assertEquals(0f, defaultParams.smoothing, 0.001f)
        assertNull(defaultParams.colorMatrix)
        assertEquals(StyleEffect.NONE, defaultParams.styleEffect)

        val disabledWithValues = BeautySettings(enabled = false, smoothing = 50f).toBeautyParams()
        assertFalse(disabledWithValues.enabled)
        assertEquals(0f, disabledWithValues.smoothing, 0.001f)
        assertEquals(0f, disabledWithValues.whitening, 0.001f)
        assertEquals(0f, disabledWithValues.bigEyes, 0.001f)

        val enabledNoEffect = BeautySettings(enabled = true, lipColor = 0f, blush = 0f).toBeautyParams()
        assertFalse(enabledNoEffect.enabled)
    }

    @Test
    fun `toBeautyParams maps full face and makeup parameters when enabled`() {
        val params = BeautySettings(
            enabled = true,
            smoothing = 50f,
            whitening = 30f,
            bigEyes = 40f,
            slimFace = 20f,
            lipColor = 60f,
            lipColorIndex = 5,
            blush = 25f,
            blushColorFamily = 1
        ).toBeautyParams()

        assertTrue(params.enabled)
        assertEquals(0.5f, params.smoothing, 0.001f)
        assertEquals(0.3f, params.whitening, 0.001f)
        assertEquals(0.4f, params.bigEyes, 0.001f)
        assertEquals(-0.54f, params.slimFace, 0.001f)
        assertEquals(0.6f, params.lipColor, 0.001f)
        assertEquals(5, params.lipColorIndex)
        assertEquals(0.25f, params.blush, 0.001f)
        assertEquals(1, params.blushColorFamily)
    }

    @Test
    fun `toBeautyParams maps color grading and style filter values`() {
        assertEquals(1.0f, BeautySettings(exposure = 50f, enabled = true).toBeautyParams().exposure, 0.001f)
        assertEquals(1.0f, BeautySettings(contrast = 50f, enabled = true).toBeautyParams().contrast, 0.001f)
        assertEquals(2.0f, BeautySettings(contrast = 100f, enabled = true).toBeautyParams().contrast, 0.001f)
        assertEquals(1.0f, BeautySettings(saturation = 100f, enabled = true).toBeautyParams().saturation, 0.001f)
        assertEquals(0f, BeautySettings(temperature = 5000f, enabled = true).toBeautyParams().temperature, 0.001f)
        assertEquals(1.0f, BeautySettings(temperature = 8000f, enabled = true).toBeautyParams().temperature, 0.001f)
        assertEquals(0f, BeautySettings(brightness = 0f, enabled = true).toBeautyParams().brightness, 0.001f)
        assertEquals(1.0f, BeautySettings(redAdjustment = 100f, enabled = true).toBeautyParams().redAdjustment, 0.001f)

        val filterCases = listOf(
            StyleFilter.NONE to StyleEffect.NONE,
            StyleFilter.TOON to StyleEffect.TOON,
            StyleFilter.SKETCH to StyleEffect.SKETCH
        )
        for ((filter, expected) in filterCases) {
            assertEquals(expected, BeautySettings(styleFilter = filter, enabled = true).toBeautyParams().styleEffect)
        }
    }

    @Test
    fun `toBeautyParams coerces out-of-range slimFace and lipColorIndex`() {
        assertEquals(-1.0f, BeautySettings(enabled = true, slimFace = 100f).toBeautyParams().slimFace, 0.001f)
        assertEquals(
            11,
            BeautySettings(enabled = true, lipColor = 50f, lipColorIndex = 20).toBeautyParams().lipColorIndex
        )
    }
}
