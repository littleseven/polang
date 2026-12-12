package com.mamba.picme.domain.agent.capability.optimize.recipe

import com.mamba.picme.beauty.api.BeautySettings
import com.mamba.picme.beauty.api.FilterType
import com.mamba.picme.beauty.api.StyleFilter
import com.mamba.picme.domain.agent.capability.optimize.OptimizeResultDto
import com.mamba.picme.domain.agent.capability.optimize.analyzer.Scene
import com.mamba.picme.domain.agent.capability.optimize.preset.AdjustmentPreset
import com.mamba.picme.domain.agent.capability.optimize.preset.BeautyPreset
import com.mamba.picme.domain.agent.capability.optimize.preset.FilterPreset
import com.mamba.picme.domain.agent.capability.optimize.preset.OptimizePreset
import com.mamba.picme.features.editor.AdjustmentRecipe
import com.mamba.picme.features.editor.CropRecipe
import com.mamba.picme.features.editor.EditRecipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [QA] OptimizeRecipeMapper 单元测试
 */
class OptimizeRecipeMapperTest {

    @Test
    fun `toEditRecipe maps preset fields and preserves base recipe crop`() {
        val preset = OptimizePreset(
            scene = Scene.PORTRAIT.name,
            beauty = BeautyPreset(enabled = true, smoothing = 30f, whitening = 20f, slimFace = 5f, bigEyes = 10f),
            filter = FilterPreset(colorFilter = "COOL", styleFilter = "NONE"),
            adjustment = AdjustmentPreset(brightness = 10f, contrast = 60f, saturation = 110f)
        )
        val baseRecipe = EditRecipe(sourceUri = "file:///original.jpg", crop = CropRecipe(rotation = 90))

        val recipe = OptimizeRecipeMapper.toEditRecipe(preset = preset, sourceUri = "file:///test.jpg", baseRecipe = baseRecipe)

        assertEquals("file:///test.jpg", recipe.sourceUri)
        assertEquals(90, recipe.crop.rotation)
        assertTrue(recipe.beauty.enabled)
        assertEquals(30f, recipe.beauty.smoothing, 0.001f)
        assertEquals(20f, recipe.beauty.whitening, 0.001f)
        assertEquals(5f, recipe.beauty.slimFace, 0.001f)
        assertEquals(10f, recipe.beauty.bigEyes, 0.001f)
        assertEquals(FilterType.COOL, recipe.colorFilter)
        assertEquals(StyleFilter.NONE, recipe.styleFilter)
        assertEquals(10f, recipe.adjustments.brightness, 0.001f)
        assertEquals(60f, recipe.adjustments.contrast, 0.001f)
        assertEquals(110f, recipe.adjustments.saturation, 0.001f)
    }

    @Test
    fun `resolveFilterType and resolveStyleFilter handle aliases and unknown fallback`() {
        val filterCases = listOf(
            "COOL" to FilterType.COOL,
            "cold" to FilterType.COOL,
            "暖色" to FilterType.WARM,
            "徕卡经典" to FilterType.LEICA_CLASSIC,
            "MONOCHROME" to FilterType.LEICA_BW,
            "复古" to FilterType.VINTAGE,
            "UNKNOWN_FILTER" to FilterType.NONE
        )
        for ((name, expected) in filterCases) {
            assertEquals("filter=$name", expected, OptimizeRecipeMapper.resolveFilterType(name))
        }

        val styleCases = listOf(
            "CARTOON" to StyleFilter.TOON,
            "素描" to StyleFilter.SKETCH,
            "海报" to StyleFilter.POSTERIZE,
            "UNKNOWN_STYLE" to StyleFilter.NONE
        )
        for ((name, expected) in styleCases) {
            assertEquals("style=$name", expected, OptimizeRecipeMapper.resolveStyleFilter(name))
        }
    }

    @Test
    fun `buildExplanation returns non-blank localized text for every scene`() {
        Scene.entries.forEach { scene ->
            val explanation = OptimizeRecipeMapper.buildExplanation(scene)
            assertNotNull(explanation)
            assertTrue(explanation.isNotBlank())
        }
    }

    @Test
    fun `toOptimizePreset, toResultDto, and forward-reverse round-trip preserve all fields`() {
        val recipe = EditRecipe(
            sourceUri = "file:///test.jpg",
            beauty = BeautySettings(
                enabled = true,
                smoothing = 35f,
                whitening = 25f,
                slimFace = -10f,
                bigEyes = 15f,
                lipColor = 40f,
                blush = 30f
            ),
            colorFilter = FilterType.COOL,
            styleFilter = StyleFilter.TOON,
            adjustments = AdjustmentRecipe(
                brightness = 12f,
                exposure = -8f,
                contrast = 70f,
                saturation = 120f,
                temperature = 6500f,
                tint = 5f
            )
        )

        val preset = OptimizeRecipeMapper.toOptimizePreset(Scene.SELFIE, recipe)
        assertEquals(Scene.SELFIE.name, preset.scene)
        assertEquals(true, preset.beauty.enabled)
        assertEquals(35f, preset.beauty.smoothing, 0.001f)
        assertEquals(-10f, preset.beauty.slimFace, 0.001f)
        assertEquals(FilterType.COOL.name, preset.filter.colorFilter)
        assertEquals(StyleFilter.TOON.name, preset.filter.styleFilter)
        assertEquals(12f, preset.adjustment.brightness, 0.001f)
        assertEquals(6500f, preset.adjustment.temperature, 0.001f)

        val dto: OptimizeResultDto = OptimizeRecipeMapper.toResultDto(
            sourceUri = "file:///orig.jpg",
            scene = Scene.PORTRAIT,
            explanation = "detected portrait",
            recipe = recipe
        )
        assertEquals("file:///orig.jpg", dto.sourceUri)
        assertEquals(Scene.PORTRAIT.name, dto.scene)
        assertEquals("detected portrait", dto.explanation)
        assertEquals(OptimizeRecipeMapper.toOptimizePreset(Scene.PORTRAIT, recipe), dto.preset)

        val original = OptimizePreset(
            scene = Scene.FOOD.name,
            beauty = BeautyPreset(enabled = true, smoothing = 40f, whitening = 10f, slimFace = 3f, bigEyes = 6f, lipColor = 20f, blush = 15f),
            filter = FilterPreset(colorFilter = "WARM", styleFilter = "NONE"),
            adjustment = AdjustmentPreset(brightness = 15f, exposure = 5f, contrast = 65f, saturation = 130f, temperature = 6000f, tint = 3f)
        )
        val rebuilt = OptimizeRecipeMapper.toOptimizePreset(Scene.FOOD, OptimizeRecipeMapper.toEditRecipe(original, "file:///rt.jpg"))
        assertEquals(original, rebuilt)
    }
}
