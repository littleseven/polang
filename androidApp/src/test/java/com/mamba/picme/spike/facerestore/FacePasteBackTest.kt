package com.mamba.picme.spike.facerestore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 纯数学单测：验证 [FacePasteBack] 贴回合成的正确性。
 */
class FacePasteBackTest {

    private val size = FaceAlign512.SIZE
    private val identity = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

    private fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun `invertAffine3x3 and ellipseAlphaMask satisfy identity, round-trip, singularity, and mask bounds`() {
        val invId = FacePasteBack.invertAffine3x3(identity)!!
        for (i in 0 until 9) assertEquals(identity[i], invId[i], 1e-5f)

        val m = floatArrayOf(2f, 0.5f, 10f, -0.3f, 1.5f, 20f, 0f, 0f, 1f)
        val inv = FacePasteBack.invertAffine3x3(m)
        assertNotNull(inv)
        val i = inv!!
        assertEquals(1f, m[0] * i[0] + m[1] * i[3], 1e-4f)
        assertEquals(0f, m[0] * i[1] + m[1] * i[4], 1e-4f)
        assertEquals(0f, m[0] * i[2] + m[1] * i[5] + m[2], 1e-4f)
        assertEquals(0f, m[3] * i[0] + m[4] * i[3], 1e-4f)
        assertEquals(1f, m[3] * i[1] + m[4] * i[4], 1e-4f)
        assertEquals(0f, m[3] * i[2] + m[4] * i[5] + m[5], 1e-4f)

        assertNull(FacePasteBack.invertAffine3x3(floatArrayOf(2f, 4f, 0f, 1f, 2f, 0f, 0f, 0f, 1f)))

        val mask = FacePasteBack.ellipseAlphaMask(10, 10, centerX = 5f, centerY = 5f, radiusX = 3f, radiusY = 3f)
        assertEquals(1f, mask[5 * 10 + 5], 0f)
        assertEquals(0f, mask[0], 0f)
    }

    @Test
    fun `pasteBack handles zero, half, full alpha, seamless small image, singular matrix, and scaled transform`() {
        val origPixel = argb(255, 100, 50, 25)
        val restoredWhite = IntArray(size * size) { argb(255, 200, 200, 200) }
        assertEquals(origPixel, FacePasteBack.pasteBack(intArrayOf(origPixel), 1, 1, restoredWhite, identity, FloatArray(size * size) { 0f })[0])

        val fullAlpha = FloatArray(size * size) { 1f }
        assertEquals(origPixel, FacePasteBack.pasteBack(intArrayOf(origPixel), 1, 1, IntArray(size * size) { origPixel }, identity, fullAlpha)[0])

        val blended = FacePasteBack.pasteBack(
            intArrayOf(argb(255, 0, 0, 0)), 1, 1,
            IntArray(size * size) { argb(255, 200, 0, 0) }, identity, FloatArray(size * size) { 0.5f }
        )
        assertEquals(100, (blended[0] shr 16) and 0xFF)

        val singular = floatArrayOf(2f, 4f, 0f, 1f, 2f, 0f, 0f, 0f, 1f)
        assertEquals(origPixel, FacePasteBack.pasteBack(intArrayOf(origPixel), 1, 1, restoredWhite, singular, fullAlpha)[0])

        // 4x4 seamless identity restore
        val orig4 = IntArray(16) { idx -> argb(255, idx * 10, 255 - idx * 10, 128) }
        val restored4 = IntArray(size * size) { argb(255, 0, 0, 0) }
        for (y in 0 until 4) for (x in 0 until 4) restored4[y * size + x] = orig4[y * 4 + x]
        val out4 = FacePasteBack.pasteBack(orig4, 4, 4, restored4, identity, fullAlpha)
        for (idx in orig4.indices) assertEquals("pixel $idx", orig4[idx], out4[idx])

        // 2x2 scaled forward + translate transform
        val orig2 = intArrayOf(argb(255, 10, 10, 10), argb(255, 20, 20, 20), argb(255, 30, 30, 30), argb(255, 40, 40, 40))
        val inverse = floatArrayOf(0.5f, 0f, -0.5f, 0f, 0.5f, -0.5f, 0f, 0f, 1f)
        val restored2 = IntArray(size * size) { argb(255, 0, 0, 0) }
        restored2[1 * size + 1] = orig2[0]
        restored2[1 * size + 3] = orig2[1]
        restored2[3 * size + 1] = orig2[2]
        restored2[3 * size + 3] = orig2[3]
        val out2 = FacePasteBack.pasteBack(orig2, 2, 2, restored2, inverse, fullAlpha)
        for (idx in orig2.indices) assertEquals("scaled pixel $idx", orig2[idx], out2[idx])
    }
}
