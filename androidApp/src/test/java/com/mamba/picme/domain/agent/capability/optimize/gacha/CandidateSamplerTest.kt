package com.mamba.picme.domain.agent.capability.optimize.gacha

import com.mamba.picme.domain.agent.capability.optimize.analyzer.Scene
import com.mamba.picme.domain.agent.capability.optimize.preset.AdjustmentPreset
import com.mamba.picme.domain.agent.capability.optimize.preset.BeautyPreset
import com.mamba.picme.domain.agent.capability.optimize.preset.FilterPreset
import com.mamba.picme.domain.agent.capability.optimize.preset.OptimizePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CandidateSamplerTest {

    private fun basePreset() = OptimizePreset(
        scene = "GENERAL",
        beauty = BeautyPreset(enabled = true, smoothing = 15f, whitening = 10f, slimFace = 5f),
        filter = FilterPreset("NONE", "NONE"),
        adjustment = AdjustmentPreset(
            brightness = 2f, exposure = 0f, contrast = 52f,
            saturation = 100f, temperature = 5000f, tint = 0f
        )
    )

    @Test
    fun `sample preserves base anchor, determinism, distinct fingerprints, reroll exclusion, and space cap`() {
        val base = basePreset()
        val cards = CandidateSampler(Random(42)).sample(base, Scene.GENERAL)
        assertEquals(CandidateSampler.DEFAULT_COUNT, cards.size)
        assertEquals("base", cards[0].direction)
        assertEquals(base, cards[0].preset)
        cards.forEachIndexed { i, card -> assertEquals(i, card.index) }

        assertEquals(
            CandidateSampler(Random(7)).sample(base, Scene.GENERAL),
            CandidateSampler(Random(7)).sample(base, Scene.GENERAL)
        )

        val fps = cards.map { CandidateSampler.fingerprint(it.preset) }
        assertEquals(fps.size, fps.toSet().size)

        val reroll = CandidateSampler(Random(4)).sample(base, Scene.GENERAL, exclude = fps.toSet())
        assertTrue(reroll.drop(1).map { CandidateSampler.fingerprint(it.preset) }.none { it in fps })

        val p2 = base.copy(adjustment = base.adjustment.copy(brightness = 2.4f))
        val p3 = base.copy(adjustment = base.adjustment.copy(brightness = 3.0f))
        assertEquals(CandidateSampler.fingerprint(base), CandidateSampler.fingerprint(p2))
        assertNotEquals(CandidateSampler.fingerprint(base), CandidateSampler.fingerprint(p3))

        val capped = CandidateSampler(Random(0)).sample(base, Scene.DOCUMENT, count = 100)
        assertTrue(capped.isNotEmpty() && capped.size < 100)
        assertEquals("base", capped[0].direction)
    }

    @Test
    fun `sample keeps params within legal bounds and skips beauty jitter on non-portrait scenes`() {
        val base = basePreset()
        for (seed in 0L until 50L) {
            for (c in CandidateSampler(Random(seed)).sample(base, Scene.SELFIE)) {
                val a = c.preset.adjustment
                assertTrue(a.brightness in -100f..100f)
                assertTrue(a.exposure in -100f..100f)
                assertTrue(a.contrast in 0f..200f)
                assertTrue(a.saturation in 0f..200f)
                assertTrue(a.temperature in 2000f..8000f)
                assertTrue(a.tint in -100f..100f)
                assertTrue(c.preset.beauty.smoothing in 0f..100f)
                assertTrue(c.preset.beauty.whitening in 0f..100f)
                assertEquals(base.beauty.slimFace, c.preset.beauty.slimFace, 0.001f)
                assertEquals(base.beauty.bigEyes, c.preset.beauty.bigEyes, 0.001f)
            }
        }

        CandidateSampler(Random(9)).sample(base, Scene.LANDSCAPE).forEach { c ->
            assertEquals(base.beauty.smoothing, c.preset.beauty.smoothing, 0.001f)
            assertEquals(base.beauty.whitening, c.preset.beauty.whitening, 0.001f)
        }
    }
}
