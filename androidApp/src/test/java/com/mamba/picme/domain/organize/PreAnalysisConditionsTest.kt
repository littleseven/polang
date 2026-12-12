package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 后台预分析条件守卫（Agent 清理 M1 Task 6）纯函数单测。
 */
class PreAnalysisConditionsTest {

    private companion object {
        const val NOW = 1_760_000_000_000L
    }

    private fun inputs(
        isCharging: Boolean = true,
        isScreenOn: Boolean = false,
        tagActive: Boolean = false,
        dedupActive: Boolean = false,
        lastDedup: Long? = null,
        now: Long = NOW,
    ) = PreAnalysisInputs(
        isCharging = isCharging,
        isScreenOn = isScreenOn,
        tagScanActive = tagActive,
        dedupScanActive = dedupActive,
        lastDedupScanCompletedAt = lastDedup,
        now = now,
    )

    @Test
    fun `automatic mode enforces charging, screen-off, tag-scan mutex, and dedup staleness`() {
        val cases = listOf(
            "charging+idle+no dedup" to (inputs(isCharging = true, isScreenOn = false, lastDedup = null) to PreAnalysisDecision.RUN_METADATA_AND_DEDUP),
            "screen on" to (inputs(isCharging = true, isScreenOn = true) to PreAnalysisDecision.SKIP),
            "not charging" to (inputs(isCharging = false, isScreenOn = false) to PreAnalysisDecision.SKIP),
            "fresh dedup" to (inputs(isCharging = true, isScreenOn = false, lastDedup = NOW - 3600_000) to PreAnalysisDecision.RUN_METADATA_ONLY),
            "tag active" to (inputs(tagActive = true) to PreAnalysisDecision.SKIP),
            "dedup running" to (inputs(dedupActive = true) to PreAnalysisDecision.RUN_METADATA_ONLY),
            "exact 24h boundary" to (inputs(lastDedup = NOW - PreAnalysisConditions.DEDUP_STALE_MS) to PreAnalysisDecision.RUN_METADATA_AND_DEDUP),
        )
        for ((name, pair) in cases) {
            assertEquals(name, pair.second, PreAnalysisConditions.decide(pair.first))
        }
    }

    @Test
    fun `manual trigger exempts charging and screen-on while keeping tag and dedup guards`() {
        val cases = listOf(
            "stale dedup" to (inputs(isCharging = false, isScreenOn = true, lastDedup = null) to PreAnalysisDecision.RUN_METADATA_AND_DEDUP),
            "tag active" to (inputs(isCharging = false, isScreenOn = true, tagActive = true) to PreAnalysisDecision.SKIP),
            "dedup active" to (inputs(isCharging = false, isScreenOn = true, dedupActive = true) to PreAnalysisDecision.RUN_METADATA_ONLY),
        )
        for ((name, pair) in cases) {
            assertEquals(name, pair.second, PreAnalysisConditions.decide(pair.first, manual = true))
        }
    }
}
