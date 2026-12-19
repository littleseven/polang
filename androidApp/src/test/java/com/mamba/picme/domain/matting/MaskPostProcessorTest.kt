package com.mamba.picme.domain.matting

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class MaskPostProcessorTest {

    @Test
    fun `binarize and upsample handle threshold, interpolation, and identity size`() {
        assertArrayEquals(
            floatArrayOf(0f, 1f, 1f, 1f),
            MaskPostProcessor.binarize(floatArrayOf(0.2f, 0.6f, 0.5f, 0.9f), threshold = 0.5f),
            0.0001f
        )

        val up = MaskPostProcessor.upsample(floatArrayOf(0f, 1f, 0f, 1f), srcW = 2, srcH = 2, dstW = 4, dstH = 4)
        assertEquals(16, up.size)
        assertEquals(0f, up[0], 0.01f)
        assertEquals(1f, up[3], 0.01f)

        val same = floatArrayOf(0.1f, 0.2f, 0.3f, 0.4f)
        assertArrayEquals(same, MaskPostProcessor.upsample(same, 2, 2, 2, 2), 0.0001f)
    }

    @Test
    fun `feather and sharpenAlpha smooth or sharpen edges and no-op at identity params`() {
        val square = floatArrayOf(1f, 0f, 0f, 1f)
        assertArrayEquals(square, MaskPostProcessor.feather(square, w = 2, h = 2, radius = 0), 0.0001f)

        val feathered = MaskPostProcessor.feather(floatArrayOf(1f, 1f, 0f, 0f), w = 4, h = 1, radius = 1)
        assertEquals(2f / 3f, feathered[1], 0.01f)
        assertEquals(1f / 3f, feathered[2], 0.01f)

        assertArrayEquals(
            floatArrayOf(0f, 0f, 0.5f, 1f, 1f),
            MaskPostProcessor.sharpenAlpha(floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f), contrast = 2f),
            1e-5f
        )
        assertArrayEquals(
            floatArrayOf(0.2f, 0.8f),
            MaskPostProcessor.sharpenAlpha(floatArrayOf(0.2f, 0.8f), contrast = 1f),
            1e-6f
        )
    }

    @Test
    fun `erode and dilate apply morphological ops, clamp edges, and no-op at radius 0`() {
        val strip = floatArrayOf(0f, 1f, 1f, 1f, 0f)
        assertArrayEquals(strip, MaskPostProcessor.erode(strip, w = 5, h = 1, radius = 0), 0.0001f)
        assertArrayEquals(floatArrayOf(0f, 0f, 1f, 0f, 0f), MaskPostProcessor.erode(strip, w = 5, h = 1, radius = 1), 0.0001f)

        val hole2d = floatArrayOf(1f, 1f, 1f, 1f, 0f, 1f, 1f, 1f, 1f)
        assertArrayEquals(FloatArray(9) { 0f }, MaskPostProcessor.erode(hole2d, w = 3, h = 3, radius = 1), 0.0001f)

        val dot = floatArrayOf(0f, 0f, 1f, 0f, 0f)
        assertArrayEquals(dot, MaskPostProcessor.dilate(dot, w = 5, h = 1, radius = 0), 0.0001f)
        assertArrayEquals(floatArrayOf(0f, 1f, 1f, 1f, 0f), MaskPostProcessor.dilate(dot, w = 5, h = 1, radius = 1), 0.0001f)
        assertArrayEquals(floatArrayOf(1f, 1f, 0f), MaskPostProcessor.dilate(floatArrayOf(1f, 0f, 0f), w = 3, h = 1, radius = 1), 0.0001f)
    }

    @Test
    fun `adjustEdges delegates to sharpen, dilate, erode, and feather according to EdgeParams`() {
        val alpha = floatArrayOf(0f, 0.3f, 0.7f, 1f)
        assertArrayEquals(
            MaskPostProcessor.sharpenAlpha(alpha, contrast = EdgeParams.DEFAULT_CONTRAST),
            MaskPostProcessor.adjustEdges(alpha, w = 4, h = 1, params = EdgeParams()),
            1e-5f
        )
        assertArrayEquals(
            floatArrayOf(0f, 1f, 1f, 1f, 0f),
            MaskPostProcessor.adjustEdges(floatArrayOf(0f, 0f, 1f, 0f, 0f), w = 5, h = 1, params = EdgeParams(contrast = 1f, shrinkExpandPx = 1)),
            0.0001f
        )
        assertArrayEquals(
            floatArrayOf(0f, 0f, 1f, 0f, 0f),
            MaskPostProcessor.adjustEdges(floatArrayOf(0f, 1f, 1f, 1f, 0f), w = 5, h = 1, params = EdgeParams(contrast = 1f, shrinkExpandPx = -1)),
            0.0001f
        )
        assertArrayEquals(
            floatArrayOf(0.3f, 0.3f, 0.3f),
            MaskPostProcessor.adjustEdges(
                floatArrayOf(0.4f, 0.4f, 0.4f),
                w = 3,
                h = 1,
                params = EdgeParams(contrast = 2f, shrinkExpandPx = 0, featherRadiusPx = 0),
            ),
            1e-5f
        )
        val feathered = MaskPostProcessor.adjustEdges(floatArrayOf(1f, 1f, 0f, 0f), w = 4, h = 1, params = EdgeParams(contrast = 1f, featherRadiusPx = 1))
        assertEquals(2f / 3f, feathered[1], 0.01f)
        assertEquals(1f / 3f, feathered[2], 0.01f)
    }
}
