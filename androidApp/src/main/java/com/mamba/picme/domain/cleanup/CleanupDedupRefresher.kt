@file:Suppress("TooGenericExceptionCaught") // 观察者跑在无异常处理器的应用级作用域：任何失败只能记日志
package com.mamba.picme.domain.cleanup

import com.mamba.picme.core.common.Logger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * D5 无快照冷启动（Agent 清理 spec §15）：去重结果缺失 / 过旧时把后台分析跑起来，
 * 分析完成后更新草稿并回联。方案本身始终即时出（过期截图 / 应用转存 / 大文件），不等分析。
 */
class CleanupDedupRefresher(
    private val coordinator: CleanupPlanCoordinator,
    private val plans: CleanupPlanRepository,
    private val signals: DedupSignalsSource,
    private val startAnalysis: () -> Unit,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : CleanupDedupHook {

    /** 生成 / 复用草稿前调用（经 [CleanupDedupHook]）：结果过旧且没在跑 → 触发后台分析。 */
    override suspend fun ensureAnalysis(): Boolean {
        val coverage = DedupCoverageRules.at(clock(), signals.lastCompletedAt.first(), signals.scanning.first())
        if (coverage != DedupCoverage.Stale) return false
        Logger.i(TAG, "dedup results stale, starting background analysis")
        startAnalysis()
        return true
    }

    /** 方案相对去重分析的实时状态（方案页横幅用）。 */
    fun observeCoverage(plan: CleanupPlan): Flow<DedupCoverage> =
        combine(signals.lastCompletedAt, signals.scanning) { last, scanning ->
            DedupCoverageRules.at(plan.createdAt, last, scanning)
        }

    /**
     * 应用级观察者：每次去重分析完成，把保鲜期内（30 分钟）、且生成于这次完成之前的草稿原地更新
     * （每个范围各一份，同一个 id，方案页与聊天方案卡随之刷新），每份经 [onRefreshed] 回联一次。
     * 启动时的首个值（历史完成记录）不触发。
     */
    fun start(scope: CoroutineScope, onRefreshed: suspend (CleanupPlan) -> Unit): Job = scope.launch {
        signals.lastCompletedAt.drop(1).filterNotNull().collect { completedAt ->
            guard {
                plans.openPlans().forEach { draft ->
                    // 单份草稿处理失败（如回联写库失败）只记日志：不连累别的范围的草稿，也不炸观察者
                    guard {
                        val refreshed = refreshDraft(draft, completedAt) ?: return@guard
                        Logger.i(TAG, "plan refreshed after dedup analysis id=${refreshed.id}")
                        onRefreshed(refreshed)
                    }
                }
            }
        }
    }

    /** 这份草稿要不要更新：仍是草稿、没过保鲜期、且这次分析完成晚于它的生成时间。 */
    private suspend fun refreshDraft(draft: CleanupPlan, completedAt: Long): CleanupPlan? {
        val tooOld = clock() - draft.createdAt > CleanupPlanCoordinator.DRAFT_TTL_MS
        val updatable = draft.status == CleanupPlanStatus.DRAFT && !tooOld && completedAt > draft.createdAt
        return if (updatable) coordinator.rebuild(draft) else null
    }

    /** 观察者跑在无 CEH 的应用级作用域：除取消外任何异常只记日志（CancellationException 照常上抛）。 */
    private suspend fun guard(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e(TAG, "dedup refresh failed", e)
        }
    }

    private companion object {
        const val TAG = "CleanupDedup"
    }
}
