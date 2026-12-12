package com.mamba.picme.domain.cleanup

import org.junit.Assert.assertEquals
import org.junit.Test

/** D5 覆盖判定（纯函数）：一份方案相对重复照片分析的状态，有效期与后台预分析同口径（24h）。 */
class DedupCoverageTest {

    @Test
    fun `at resolves Updatable, Fresh, Analyzing, and Stale across 24h boundary`() {
        val t = 1_800_000_000_000L
        val staleMs = DedupCoverageRules.STALE_MS
        val cases = listOf(
            Triple(t + 1, false, DedupCoverage.Updatable),
            Triple(t + 1, true, DedupCoverage.Updatable),
            Triple(t, false, DedupCoverage.Fresh),
            Triple(t - (staleMs - 1), false, DedupCoverage.Fresh),
            Triple(t - 1, true, DedupCoverage.Fresh),
            Triple(null, true, DedupCoverage.Analyzing),
            Triple(null, false, DedupCoverage.Stale),
            Triple(t - staleMs, false, DedupCoverage.Stale),
            Triple(t - staleMs, true, DedupCoverage.Analyzing),
            Triple(t - staleMs - 1, false, DedupCoverage.Stale),
            Triple(t - staleMs - 1, true, DedupCoverage.Analyzing),
        )
        for ((lastCompletedAt, scanning, expected) in cases) {
            assertEquals("last=$lastCompletedAt scanning=$scanning", expected, DedupCoverageRules.at(t, lastCompletedAt, scanning))
        }
    }
}
