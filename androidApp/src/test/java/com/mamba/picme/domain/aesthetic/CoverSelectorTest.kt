package com.mamba.picme.domain.aesthetic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoverSelectorTest {

    @Test
    fun `combinedScore and bestCoverMediaId weight face quality over aesthetic and handle partial or null scores`() {
        assertEquals(0.5511f, CoverSelector.combinedScore(aestheticScore = 8f, faceQualityScore = 0.4f)!!, 0.001f)
        assertEquals(0.7f, CoverSelector.combinedScore(null, 0.7f)!!, 0.0001f)

        assertEquals(
            2L,
            CoverSelector.bestCoverMediaId(
                listOf(CoverCandidate(1, 9f, 0.3f), CoverCandidate(2, 6f, 0.8f))
            )
        )
        assertEquals(
            2L,
            CoverSelector.bestCoverMediaId(
                listOf(CoverCandidate(1, null, 0.2f), CoverCandidate(2, null, 0.7f))
            )
        )
        assertEquals(
            2L,
            CoverSelector.bestCoverMediaId(
                listOf(CoverCandidate(1, 5f, null), CoverCandidate(2, 9f, null))
            )
        )
        assertNull(
            CoverSelector.bestCoverMediaId(
                listOf(CoverCandidate(1, null, null), CoverCandidate(2, null, null))
            )
        )
    }
}
