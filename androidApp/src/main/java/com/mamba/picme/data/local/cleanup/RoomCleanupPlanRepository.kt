package com.mamba.picme.data.local.cleanup

import com.mamba.picme.data.local.dao.CleanupPlanDao
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanRepository
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [CleanupPlanRepository] 的 Room 实现（`cleanup_plan` 表）。
 * `save` 整行 REPLACE（明细 + 勾选集 + 已执行集）；`updateStatus` / `appendExecuted` 只动各自的列，
 * 不重写方案明细。`appendExecuted` 由执行器串行调用，无并发写。
 */
class RoomCleanupPlanRepository(
    private val dao: CleanupPlanDao,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : CleanupPlanRepository {

    override fun observePlan(planId: String): Flow<CleanupPlan?> = dao.observeById(planId)
        .map { entity -> entity?.let(CleanupPlanCodec::decode) }
        .flowOn(ioDispatcher)

    override suspend fun getPlan(planId: String): CleanupPlan? = withContext(ioDispatcher) {
        dao.getById(planId)?.let(CleanupPlanCodec::decode)
    }

    override suspend fun save(plan: CleanupPlan) = withContext(ioDispatcher) {
        dao.upsert(CleanupPlanCodec.toEntity(plan, updatedAt = clock()))
    }

    override suspend fun updateStatus(planId: String, status: CleanupPlanStatus, completedAt: Long?) =
        withContext(ioDispatcher) {
            dao.updateStatus(planId, status.name, clock(), completedAt)
        }

    override suspend fun appendExecuted(planId: String, uris: List<String>) = withContext(ioDispatcher) {
        val existing = dao.getById(planId) ?: return@withContext
        val executed = CleanupPlanCodec.decodeExecuted(existing.executedJson)
        val all = (executed + uris).distinct()
        if (all == executed) return@withContext
        dao.updateExecuted(planId, CleanupPlanCodec.encodeExecuted(all), clock())
    }

    override suspend fun latestOpenPlan(): CleanupPlan? = withContext(ioDispatcher) {
        dao.getLatestOpen()?.let(CleanupPlanCodec::decode)
    }

    override suspend fun cancelOtherDrafts(keepPlanId: String, now: Long) = withContext(ioDispatcher) {
        dao.cancelOtherDrafts(keepPlanId, now)
    }
}
