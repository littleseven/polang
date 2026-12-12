package com.mamba.picme.features.editor

import android.graphics.Bitmap
import com.mamba.picme.beauty.api.PhotoProcessor
import com.mamba.picme.domain.matting.MaskSource
import com.mamba.picme.domain.matting.MattingEngine
import com.mamba.picme.domain.matting.MattingResult
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecipeApplierCutoutTest {

    private val processor = mockk<PhotoProcessor>(relaxed = true)

    @Test
    fun `applyCutout handles passthrough transparent and solid color modes`() = runBlocking {
        val zeroMaskEngine = object : MattingEngine {
            override suspend fun removeBackground(bitmap: Bitmap, maskSource: MaskSource): MattingResult =
                MattingResult(FloatArray(bitmap.width * bitmap.height) { 0f }, bitmap.width, bitmap.height)
        }
        val applier = RecipeApplier(processor, mattingEngine = zeroMaskEngine)
        val src = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)

        assertTrue(src === applier.applyCutout(src, cutout = null))
        assertTrue(src === RecipeApplier(processor).applyCutout(src, CutoutRecipe(bgMode = CutoutRecipe.BgMode.TRANSPARENT)))

        val transparentOut = applier.applyCutout(src, CutoutRecipe(bgMode = CutoutRecipe.BgMode.TRANSPARENT))
        assertEquals(0, (transparentOut.getPixel(0, 0) ushr 24) and 0xFF)

        val red = 0xFFFF0000.toInt()
        val colorOut = applier.applyCutout(src, CutoutRecipe(bgMode = CutoutRecipe.BgMode.COLOR, bgColor = red))
        assertEquals(red, colorOut.getPixel(0, 0))
    }
}
