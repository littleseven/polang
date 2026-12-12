package com.mamba.picme.beauty.api

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [QA] BeautySettings 单元测试（逐字段覆盖见 [BeautySettingsHasAnyEffectTest]）。
 */
class BeautySettingsTest {

    @Test
    fun `hasAnyEffect handles defaults, index-only, boundary values, and multi-effect combinations`() {
        val cases = listOf(
            "default" to (BeautySettings() to false),
            "lipColorIndex only" to (BeautySettings(lipColorIndex = 5, lipColor = 0f, blush = 0f) to false),
            "smoothing 0" to (BeautySettings(smoothing = 0f, lipColor = 0f, blush = 0f) to false),
            "smoothing 0.1" to (BeautySettings(smoothing = 0.1f, lipColor = 0f, blush = 0f) to true),
            "smoothing 100" to (BeautySettings(smoothing = 100f, lipColor = 0f, blush = 0f) to true),
            "slimFace 0" to (BeautySettings(slimFace = 0f, lipColor = 0f, blush = 0f) to false),
            "slimFace +0.1" to (BeautySettings(slimFace = 0.1f, lipColor = 0f, blush = 0f) to true),
            "slimFace -0.1" to (BeautySettings(slimFace = -0.1f, lipColor = 0f, blush = 0f) to true),
            "slimFace +50" to (BeautySettings(slimFace = 50f, lipColor = 0f, blush = 0f) to true),
            "slimFace -50" to (BeautySettings(slimFace = -50f, lipColor = 0f, blush = 0f) to true),
            "multiple effects" to (BeautySettings(smoothing = 10f, whitening = 20f, bigEyes = 30f) to true),
            "all color grade defaults" to (
                BeautySettings(
                    lipColor = 0f, blush = 0f,
                    colorFilter = FilterType.NONE, styleFilter = StyleFilter.NONE,
                    exposure = 0f, contrast = 50f, saturation = 100f,
                    temperature = 5000f, tint = 0f, brightness = 0f,
                    redAdjustment = 100f, greenAdjustment = 100f, blueAdjustment = 100f
                ) to false
            ),
        )
        for ((name, pair) in cases) {
            assertEquals(name, pair.second, pair.first.hasAnyEffect())
        }
    }
}
