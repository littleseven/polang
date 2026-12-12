package com.mamba.picme.features.gallery.components

import org.junit.Assert.assertEquals
import org.junit.Test

class IsLongImageTest {

    @Test
    fun `isLongImage classifies aspect ratios and invalid dimensions`() {
        val cases = listOf(
            Triple(1080, 1080 * 4, true),
            Triple(100, 250, true),
            Triple(2, 5, true),
            Triple(1080, 1920, false),
            Triple(1080, 1080, false),
            Triple(1920, 1080, false),
            Triple(100, 249, false),
            Triple(0, 0, false),
            Triple(0, 500, false),
        )
        cases.forEach { (w, h, expected) ->
            assertEquals("${w}x${h}", expected, isLongImage(width = w, height = h))
        }
    }
}
