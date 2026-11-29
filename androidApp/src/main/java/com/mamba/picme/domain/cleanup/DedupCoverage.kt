package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.PreAnalysisConditions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** 方案生成后，重复照片分析（去重扫描）相对这份方案的状态（Agent 清理 spec §15 D5）。 */
sealed interface DedupCoverage {
    /** 生成方案前 24h 内完成过分析：方案里的重复组可信。 */
    data object Fresh : DedupCoverage
    /** 结果缺失或过旧，分析正在后台跑；完成后会自动并入方案。 */
    data object Analyzing : DedupCoverage
    /** 结果缺失或过旧，且现在没有分析在跑（触发被跳过，或从没触发过）。 */
    data object Stale : DedupCoverage
    /** 方案生成之后分析出了新结果——这份方案可能缺重复照片。 */
    data object Updatable : DedupCoverage
}

/** 去重分析的现场信号（实现见 data/local/cleanup 的 `DataDedupSignalsSource`）；两个流都是去重后的状态量。 */
interface DedupSignalsSource {
    /** 上次去重扫描完成的时间；没有完成记录为 null。 */
    val lastCompletedAt: Flow<Long?>

    /** 去重扫描是否正在进行（RUNNING / PAUSED）。 */
    val scanning: Flow<Boolean>

    companion object {
        /** 无信号源（单测 / 预览）：永远「从未分析、也没在跑」。 */
        val NONE: DedupSignalsSource = object : DedupSignalsSource {
            override val lastCompletedAt: Flow<Long?> = flowOf(null)
            override val scanning: Flow<Boolean> = flowOf(false)
        }
    }
}

/** 生成 / 复用草稿前的去重分析钩子（D5；实现 = `CleanupDedupRefresher.ensureAnalysis`）。 */
fun interface CleanupDedupHook {
    /** 返回是否触发了后台分析。 */
    suspend fun ensureAnalysis(): Boolean

    companion object {
        val NONE: CleanupDedupHook = CleanupDedupHook { false }
    }
}

object DedupCoverageRules {
    /** 去重结果有效期，与后台预分析同口径。 */
    const val STALE_MS: Long = PreAnalysisConditions.DEDUP_STALE_MS

    fun at(planCreatedAt: Long, lastCompletedAt: Long?, scanning: Boolean): DedupCoverage = when {
        // 方案生成之后才完成的分析 = 新结果（优先于 Fresh：生成时数据再新，新结果仍可能多出重复组）
        lastCompletedAt != null && lastCompletedAt > planCreatedAt -> DedupCoverage.Updatable
        lastCompletedAt != null && planCreatedAt - lastCompletedAt < STALE_MS -> DedupCoverage.Fresh
        scanning -> DedupCoverage.Analyzing
        else -> DedupCoverage.Stale
    }
}
