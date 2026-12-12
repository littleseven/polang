package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BlurAnalyzerTest {

    private val size = 64

    private fun flatImage(gray: Int): IntArray = IntArray(size * size) { gray }

    private fun noisyImage(seed: Int = 42): IntArray =
        IntArray(size * size) { index -> Random(seed + index).nextInt(256) }

    private fun checkerImage(): IntArray = IntArray(size * size) { index ->
        if (((index % size) / 8 + (index / size) / 8) % 2 == 0) 255 else 0
    }

    @Test
    fun `laplacianVariance and meanLuminance handle flat, textured, non-square, border, and degenerate inputs`() {
        assertTrue(BlurAnalyzer.laplacianVariance(flatImage(128), size, size) < 1.0f)
        assertTrue(BlurAnalyzer.laplacianVariance(noisyImage(), size, size) > OrganizeThresholds.BLUR_VARIANCE_LOW * 10)
        assertTrue(BlurAnalyzer.laplacianVariance(checkerImage(), size, size) > OrganizeThresholds.BLUR_VARIANCE_LOW * 10)

        assertEquals(0.0f, BlurAnalyzer.meanLuminance(flatImage(0)), 0.001f)
        assertEquals(1.0f, BlurAnalyzer.meanLuminance(flatImage(255)), 0.001f)
        assertEquals(128 / 255.0f, BlurAnalyzer.meanLuminance(flatImage(128)), 0.01f)

        val w = 8
        val h = 4
        val verticalEdge = IntArray(w * h) { index -> if (index % w < w / 2) 255 else 0 }
        assertEquals(21675.0f, BlurAnalyzer.laplacianVariance(verticalEdge, w, h), 0.5f)
        assertEquals(260100.0f, BlurAnalyzer.laplacianVariance(verticalEdge, h, w), 0.5f)
        assertEquals(0.0f, BlurAnalyzer.laplacianVariance(IntArray(10), w, h), 0.0f)

        val cornerOnly = IntArray(64).apply { this[0] = 255; this[7] = 255; this[56] = 255; this[63] = 255 }
        assertEquals(0.0f, BlurAnalyzer.laplacianVariance(cornerOnly, 8, 8), 0.0f)

        val ring = IntArray(64) { index ->
            val x = index % 8
            val y = index / 8
            if (x == 0 || x == 7 || y == 0 || y == 7) 255 else 0
        }
        assertEquals(28900.0f, BlurAnalyzer.laplacianVariance(ring, 8, 8), 0.5f)

        assertEquals(0.0f, BlurAnalyzer.laplacianVariance(IntArray(0), 0, 0), 0.0f)
        assertEquals(0.0f, BlurAnalyzer.meanLuminance(IntArray(0)), 0.0f)
    }

    @Test
    fun `computeInSampleSize downsamples long edge to at most target`() {
        assertEquals(16, computeInSampleSize(4000, 3000))
        assertEquals(2, computeInSampleSize(500, 400))
        assertEquals(1, computeInSampleSize(256, 256))
        assertEquals(1, computeInSampleSize(100, 80))
        assertEquals(8, computeInSampleSize(4000, 3000, target = 512))
    }
}
