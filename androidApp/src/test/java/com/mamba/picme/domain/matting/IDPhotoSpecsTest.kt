package com.mamba.picme.domain.matting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IDPhotoSpecsTest {

    @Test
    fun `IDPhotoSpecs defines valid portrait sizes, 1-inch standard, and three standard colors`() {
        assertTrue(IDPhotoSpecs.SIZES.isNotEmpty())
        IDPhotoSpecs.SIZES.forEach {
            assertTrue("${it.labelCn} w>0", it.widthPx > 0)
            assertTrue("${it.labelCn} h>0", it.heightPx > 0)
            assertTrue("${it.labelCn} should be portrait", it.heightPx > it.widthPx)
        }
        val oneInch = IDPhotoSpecs.SIZES.first { it.labelCn == "1寸" }
        assertEquals(295, oneInch.widthPx)
        assertEquals(413, oneInch.heightPx)

        assertEquals(setOf("标准蓝", "标准红", "白"), IDPhotoSpecs.COLORS.map { it.labelCn }.toSet())
    }
}
