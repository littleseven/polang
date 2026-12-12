package com.mamba.picme.domain.agent.capability.optimize.gacha

import android.graphics.Bitmap
import com.mamba.picme.domain.aesthetic.AestheticScorer
import com.mamba.picme.domain.agent.capability.optimize.preset.AdjustmentPreset
import com.mamba.picme.domain.agent.capability.optimize.preset.BeautyPreset
import com.mamba.picme.domain.agent.capability.optimize.preset.FilterPreset
import com.mamba.picme.domain.agent.capability.optimize.preset.OptimizePreset
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OptimizeScorerTest {

    private fun preset() = OptimizePreset(
        scene = "GENERAL", beauty = BeautyPreset(), filter = FilterPreset(), adjustment = AdjustmentPreset()
    )

    private fun candidate(index: Int) = OptimizeCandidate(index = index, direction = "d$index", preset = preset())
    private fun grayPx() = IntArray(64) { (0xFF shl 24) or (128 shl 16) or (128 shl 8) or 128 }

    @Test
    fun `scoreCandidate rejects guardrail failures without calling scorer and marks null NIMA`() {
        val scorer = mockk<AestheticScorer>()
        val whitePx = IntArray(64) { (0xFF shl 24) or (255 shl 16) or (255 shl 8) or 255 }
        val clipRejected = OptimizeScorer(scorer).scoreCandidate(
            candidate = candidate(0), rendered = mockk<Bitmap>(), renderedPx = whitePx,
            originalMeanLuminance = 1.0f, originalClipRatio = 0f
        )
        assertTrue(clipRejected.rejected)
        assertTrue(clipRejected.rejectReason!!.startsWith("highlight_clip:"))
        assertNull(clipRejected.nimaScore)

        every { scorer.score(any()) } returns null
        val nimaRejected = OptimizeScorer(scorer).scoreCandidate(
            candidate = candidate(0), rendered = mockk<Bitmap>(), renderedPx = grayPx(),
            originalMeanLuminance = 0.5f, originalClipRatio = 0f
        )
        assertTrue(nimaRejected.rejected)
        assertEquals("nima_failed", nimaRejected.rejectReason)
    }

    @Test
    fun `select handles Selected, KeepOriginal, null originalScore, and Unavailable`() {
        val optScorer = OptimizeScorer(mockk())

        val selected = optScorer.select(
            listOf(
                ScoredCandidate(candidate(0), nimaScore = 5.0f, rejected = false),
                ScoredCandidate(candidate(1), nimaScore = 5.3f, rejected = false),
                ScoredCandidate(candidate(2), nimaScore = 4.8f, rejected = false)
            ),
            originalScore = 5.0f
        )
        assertTrue(selected is GachaResult.Selected)
        assertEquals(1, (selected as GachaResult.Selected).best.candidate.index)

        val keepOriginal = optScorer.select(
            listOf(
                ScoredCandidate(candidate(0), nimaScore = 5.0f, rejected = false),
                ScoredCandidate(candidate(1), nimaScore = 5.04f, rejected = false)
            ),
            originalScore = 5.0f
        )
        assertTrue(keepOriginal is GachaResult.KeepOriginal)

        val noOrigScore = optScorer.select(
            listOf(
                ScoredCandidate(candidate(0), nimaScore = 5.0f, rejected = false),
                ScoredCandidate(candidate(1), nimaScore = 5.0f, rejected = false)
            ),
            originalScore = null
        )
        assertTrue(noOrigScore is GachaResult.Selected)

        val unavailable = optScorer.select(
            listOf(
                ScoredCandidate(candidate(0), nimaScore = 5.0f, rejected = false),
                ScoredCandidate(candidate(1), nimaScore = null, rejected = true, rejectReason = "nima_failed")
            ),
            originalScore = 5.0f
        )
        assertEquals(GachaResult.Unavailable, unavailable)
    }
}
