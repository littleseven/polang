package com.mamba.picme.features.editor

import com.mamba.picme.data.local.dao.PhotoEditRecipeDao
import com.mamba.picme.data.repository.PhotoEditRecipeRepository
import com.mamba.picme.domain.matting.MaskSource
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CutoutRecipeSerializationTest {

    private val repo = PhotoEditRecipeRepository(mockk<PhotoEditRecipeDao>(relaxed = true))

    @Test
    fun `cutout recipe round-trips null transparent and solid color modes`() {
        val without = PhotoEditRecipeRepository.fromJsonForTest(
            repo.toJsonForTest(EditRecipe(sourceUri = "file://a.jpg")),
            "file://a.jpg"
        )
        assertNull(without.cutout)

        val transparent = PhotoEditRecipeRepository.fromJsonForTest(
            repo.toJsonForTest(
                EditRecipe(
                    sourceUri = "file://a.jpg",
                    cutout = CutoutRecipe(
                        maskSource = MaskSource.U2NETP,
                        threshold = 0.5f,
                        bgMode = CutoutRecipe.BgMode.TRANSPARENT
                    )
                )
            ),
            "file://a.jpg"
        ).cutout
        assertNotNull(transparent)
        assertEquals(MaskSource.U2NETP, transparent!!.maskSource)
        assertEquals(0.5f, transparent.threshold, 0.0001f)
        assertEquals(CutoutRecipe.BgMode.TRANSPARENT, transparent.bgMode)
        assertNull(transparent.bgColor)

        val red = 0xFFFF0000.toInt()
        val colored = PhotoEditRecipeRepository.fromJsonForTest(
            repo.toJsonForTest(
                EditRecipe(
                    sourceUri = "file://a.jpg",
                    cutout = CutoutRecipe(bgMode = CutoutRecipe.BgMode.COLOR, bgColor = red)
                )
            ),
            "file://a.jpg"
        )
        assertEquals(red, colored.cutout?.bgColor)
    }
}
