package com.mamba.picme.domain.cleanup

import org.junit.Assert.assertEquals
import org.junit.Test

/** D5 覆盖判定（纯函数）：一份方案相对重复照片分析的状态，有效期与后台预分析同口径（24h）。 */
class DedupCoverageTest {

    private val planCreatedAt = 1_800_000_000_000L
    private val staleMs = DedupCoverageRules.STALE_MS

    @Test
    fun `方案生成后才完成的分析是可更新`() {
        // 分析在方案生成之后才出结果：这份方案可能缺重复照片
        assertEquals(DedupCoverage.Updatable, DedupCoverageRules.at(planCreatedAt, lastCompletedAt = planCreatedAt + 1, scanning = false))
        // 新结果优先于一切：哪怕此刻又有一轮在跑，仍是「可更新」
        assertEquals(DedupCoverage.Updatable, DedupCoverageRules.at(planCreatedAt, lastCompletedAt = planCreatedAt + 1, scanning = true))
    }

    @Test
    fun `生成前 24h 内完成过是新鲜`() {
        assertEquals(DedupCoverage.Fresh, DedupCoverageRules.at(planCreatedAt, lastCompletedAt = planCreatedAt, scanning = false))
        assertEquals(
            DedupCoverage.Fresh,
            DedupCoverageRules.at(planCreatedAt, lastCompletedAt = planCreatedAt - (staleMs - 1), scanning = false),
        )
        // 结果新鲜但此刻又有一轮在跑：方案里的重复组仍可信，按新鲜算
        assertEquals(DedupCoverage.Fresh, DedupCoverageRules.at(planCreatedAt, lastCompletedAt = planCreatedAt - 1, scanning = true))
    }

    @Test
    fun `结果缺失或过旧：在跑是分析中，没跑是过期`() {
        // 从没完成过
        assertEquals(DedupCoverage.Analyzing, DedupCoverageRules.at(planCreatedAt, lastCompletedAt = null, scanning = true))
        assertEquals(DedupCoverage.Stale, DedupCoverageRules.at(planCreatedAt, lastCompletedAt = null, scanning = false))
        // 完成过，但已超过 24h
        val tooOld = planCreatedAt - staleMs - 1
        assertEquals(DedupCoverage.Analyzing, DedupCoverageRules.at(planCreatedAt, lastCompletedAt = tooOld, scanning = true))
        assertEquals(DedupCoverage.Stale, DedupCoverageRules.at(planCreatedAt, lastCompletedAt = tooOld, scanning = false))
    }

    @Test
    fun `恰好 24h 视为过期`() {
        // 与 PreAnalysisConditions 同口径：距今 ≥ 24h 即过期（24h - 1ms 仍新鲜，见上一条）
        val exactlyStale = planCreatedAt - staleMs
        assertEquals(DedupCoverage.Stale, DedupCoverageRules.at(planCreatedAt, lastCompletedAt = exactlyStale, scanning = false))
        assertEquals(DedupCoverage.Analyzing, DedupCoverageRules.at(planCreatedAt, lastCompletedAt = exactlyStale, scanning = true))
    }
}
