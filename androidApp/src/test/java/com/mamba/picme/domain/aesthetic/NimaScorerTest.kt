package com.mamba.picme.domain.aesthetic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NimaScorerTest {

    @Test
    fun `preprocessPixels outputs NHWC interleaved values normalized to -1 to 1`() {
        val red = 0xFFFF0000.toInt()
        val green = 0xFF00FF00.toInt()
        assertArrayEquals(floatArrayOf(1f, -1f, -1f, -1f, 1f, -1f), NimaScorer.preprocessPixels(intArrayOf(red, green)), 1e-5f)

        assertTrue(kotlin.math.abs(NimaScorer.preprocessPixels(intArrayOf(0xFF808080.toInt()))[0]) < 0.01f)
        assertArrayEquals(floatArrayOf(1f, 1f, 1f), NimaScorer.preprocessPixels(intArrayOf(0xFFFFFFFF.toInt())), 1e-5f)
        assertEquals(-1f, NimaScorer.preprocessPixels(intArrayOf(0xFF000000.toInt()))[0], 1e-5f)
    }

    @Test
    fun `expectedScore computes uniform midpoint, extremes, and stays within 1 to 10`() {
        assertEquals(5.5f, NimaScorer.expectedScore(List(10) { 0.1f }), 1e-4f)
        assertEquals(1f, NimaScorer.expectedScore(listOf(1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)), 1e-5f)
        assertEquals(10f, NimaScorer.expectedScore(listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f)), 1e-5f)
        val s = NimaScorer.expectedScore(listOf(0.05f, 0.1f, 0.2f, 0.25f, 0.2f, 0.1f, 0.05f, 0.03f, 0.015f, 0.005f))
        assertTrue("in [1,10]: $s", s in 1f..10f)
    }
}
