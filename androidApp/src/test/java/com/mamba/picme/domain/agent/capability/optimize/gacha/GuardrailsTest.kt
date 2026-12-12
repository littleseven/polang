package com.mamba.picme.domain.agent.capability.optimize.gacha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardrailsTest {

    private fun pixel(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun `highlightClipRatio and meanLuminance handle normal and empty pixel arrays`() {
        val px = intArrayOf(
            pixel(255, 255, 255), pixel(100, 100, 100),
            pixel(50, 50, 50), pixel(200, 200, 200)
        )
        assertEquals(0.25f, Guardrails.highlightClipRatio(px, step = 1), 0.001f)
        assertEquals(0f, Guardrails.highlightClipRatio(intArrayOf()), 0.001f)

        assertEquals(1f, Guardrails.meanLuminance(IntArray(16) { pixel(255, 255, 255) }), 0.001f)
        assertEquals(0f, Guardrails.meanLuminance(IntArray(16) { pixel(0, 0, 0) }), 0.001f)
    }

    @Test
    fun `check enforces highlight clip delta and luminance drift thresholds`() {
        val fullWhite = IntArray(64) { pixel(255, 255, 255) }
        val whiteReason = Guardrails.check(fullWhite, originalMeanLuminance = 1.0f, originalClipRatio = 0f)
        assertNotNull(whiteReason)
        assertTrue(whiteReason!!.startsWith("highlight_clip"))

        val mildBright = IntArray(100) { if (it < 12) pixel(255, 255, 255) else pixel(200, 200, 200) }
        assertNull(Guardrails.check(mildBright, originalMeanLuminance = 0.9f, originalClipRatio = 0.10f))

        val blownBright = IntArray(100) { if (it < 20) pixel(255, 255, 255) else pixel(200, 200, 200) }
        val blownReason = Guardrails.check(blownBright, originalMeanLuminance = 0.9f, originalClipRatio = 0.10f)
        assertNotNull(blownReason)
        assertTrue(blownReason!!.startsWith("highlight_clip"))

        val drifted = IntArray(64) { pixel(240, 240, 240) }
        val driftReason = Guardrails.check(drifted, originalMeanLuminance = 0.5f, originalClipRatio = 0f)
        assertNotNull(driftReason)
        assertTrue(driftReason!!.startsWith("luminance_drift"))

        val midGray = IntArray(64) { pixel(128, 128, 128) }
        assertNull(Guardrails.check(midGray, originalMeanLuminance = 0.5f, originalClipRatio = 0f))
    }
}
