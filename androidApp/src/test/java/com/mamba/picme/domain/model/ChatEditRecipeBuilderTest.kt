package com.mamba.picme.domain.model

import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.command.EditParams
import com.mamba.picme.beauty.api.FilterType
import com.mamba.picme.features.editor.AdjustmentRecipe
import com.mamba.picme.features.editor.EditRecipe
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatEditRecipeBuilderTest {

    private val base = EditRecipe(sourceUri = "file:///test.jpg")

    @Test
    fun `absolute beauty and filter params set target values directly without delta cap`() {
        val smoothing = ChatEditRecipeBuilder.build(
            base,
            AgentCommand.EditImage(params = EditParams(smoothing = EditParams.Absolute(35f)))
        )
        assertEquals(35f, smoothing.beauty.smoothing, 0.001f)

        val slimFace = ChatEditRecipeBuilder.build(
            base,
            AgentCommand.EditImage(params = EditParams(slimFace = EditParams.Absolute(30f)))
        )
        assertEquals(30f, slimFace.beauty.slimFace, 0.001f)

        val whitening = ChatEditRecipeBuilder.build(
            base,
            AgentCommand.EditImage(params = EditParams(whitening = EditParams.Absolute(60f)))
        )
        assertEquals(60f, whitening.beauty.whitening, 0.001f)

        val defaultIntensity = ChatEditRecipeBuilder.build(
            base,
            AgentCommand.EditImage(params = EditParams(filterName = EditParams.AbsoluteString("FILM_GOLD")))
        )
        assertEquals(FilterType.FILM_GOLD, defaultIntensity.colorFilter)
        assertEquals(1.0f, defaultIntensity.filterIntensity, 0.001f)

        val customIntensity = ChatEditRecipeBuilder.build(
            base,
            AgentCommand.EditImage(
                params = EditParams(filterName = EditParams.AbsoluteString("COOL"), filterIntensity = 0.4f)
            )
        )
        assertEquals(FilterType.COOL, customIntensity.colorFilter)
        assertEquals(0.4f, customIntensity.filterIntensity, 0.001f)
    }

    @Test
    fun `beauty deltas preserve small steps and cap large steps per dimension`() {
        val slimPos = ChatEditRecipeBuilder.build(
            base.copy(beauty = base.beauty.copy(slimFace = 0f)),
            AgentCommand.EditImage(params = EditParams(slimFace = EditParams.Delta(20f)))
        )
        assertEquals(5f, slimPos.beauty.slimFace, 0.001f)

        val slimNeg = ChatEditRecipeBuilder.build(
            base.copy(beauty = base.beauty.copy(slimFace = 0f)),
            AgentCommand.EditImage(params = EditParams(slimFace = EditParams.Delta(-20f)))
        )
        assertEquals(-5f, slimNeg.beauty.slimFace, 0.001f)

        val slimSmall = ChatEditRecipeBuilder.build(
            base.copy(beauty = base.beauty.copy(slimFace = 10f)),
            AgentCommand.EditImage(params = EditParams(slimFace = EditParams.Delta(3f)))
        )
        assertEquals(13f, slimSmall.beauty.slimFace, 0.001f)

        val smoothingCap = ChatEditRecipeBuilder.build(
            base.copy(beauty = base.beauty.copy(smoothing = 20f)),
            AgentCommand.EditImage(params = EditParams(smoothing = EditParams.Delta(40f)))
        )
        assertEquals(30f, smoothingCap.beauty.smoothing, 0.001f)
    }

    @Test
    fun `adjustment deltas add to current and enforce per-step caps`() {
        val brightAdd = ChatEditRecipeBuilder.build(
            base.copy(adjustments = AdjustmentRecipe(brightness = 10f)),
            AgentCommand.EditImage(params = EditParams(brightness = EditParams.Delta(15f)))
        )
        assertEquals(25f, brightAdd.adjustments.brightness, 0.001f)

        val brightCap = ChatEditRecipeBuilder.build(
            base.copy(adjustments = AdjustmentRecipe(brightness = 0f)),
            AgentCommand.EditImage(params = EditParams(brightness = EditParams.Delta(50f)))
        )
        assertEquals(15f, brightCap.adjustments.brightness, 0.001f)

        val satCap = ChatEditRecipeBuilder.build(
            base.copy(adjustments = AdjustmentRecipe(saturation = 100f)),
            AgentCommand.EditImage(params = EditParams(saturation = EditParams.Delta(-40f)))
        )
        assertEquals(85f, satCap.adjustments.saturation, 0.001f)

        val tempAdd = ChatEditRecipeBuilder.build(
            base.copy(adjustments = AdjustmentRecipe(temperature = 5000f)),
            AgentCommand.EditImage(params = EditParams(temperature = EditParams.Delta(300f)))
        )
        assertEquals(5300f, tempAdd.adjustments.temperature, 0.001f)

        val tempCap = ChatEditRecipeBuilder.build(
            base.copy(adjustments = AdjustmentRecipe(temperature = 5000f)),
            AgentCommand.EditImage(params = EditParams(temperature = EditParams.Delta(2000f)))
        )
        assertEquals(5500f, tempCap.adjustments.temperature, 0.001f)

        val tintCap = ChatEditRecipeBuilder.build(
            base.copy(adjustments = AdjustmentRecipe(tint = 0f)),
            AgentCommand.EditImage(params = EditParams(tint = EditParams.Delta(30f)))
        )
        assertEquals(15f, tintCap.adjustments.tint, 0.001f)
    }
}
