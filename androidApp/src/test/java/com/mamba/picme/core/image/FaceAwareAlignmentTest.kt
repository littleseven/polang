package com.mamba.picme.core.image

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class FaceAwareAlignmentTest {

    @Test
    fun `faceAwareVerticalAlignment centers on null, biases upward, clamps bounds, and centers landscape`() {
        val space = IntSize(100, 100)
        val portrait = IntSize(100, 150)

        assertEquals(
            Alignment.Center.align(portrait, space, LayoutDirection.Ltr),
            faceAwareVerticalAlignment(null).align(portrait, space, LayoutDirection.Ltr)
        )
        assertEquals(IntOffset(0, -42), faceAwareVerticalAlignment(0.5f).align(portrait, space, LayoutDirection.Ltr))
        assertEquals(IntOffset(0, 0), faceAwareVerticalAlignment(0.2f).align(portrait, space, LayoutDirection.Ltr))
        assertEquals(IntOffset(0, -50), faceAwareVerticalAlignment(0.9f).align(portrait, space, LayoutDirection.Ltr))
        assertEquals(IntOffset(-50, 0), faceAwareVerticalAlignment(0.5f).align(IntSize(200, 150), IntSize(100, 150), LayoutDirection.Ltr))
    }
}
