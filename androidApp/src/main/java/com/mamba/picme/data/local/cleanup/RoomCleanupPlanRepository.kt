package com.mamba.picme.data.local.cleanup

import com.mamba.picme.core.common.Logger
import com.mamba.picme.data.local.dao.CleanupPlanDao
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanOps
import com.mamba.picme.domain.cleanup.CleanupPlanRepository
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [CleanupPlanRepository] 的 Room 实现（`cleanup_plan` 表）。
 * `save` 只写草稿：没有行就整行插入；有行就只在行仍是 DRAFT 时改写 payloadJson（明细 + 勾选集），
 * `status` / `executedJson` 两列绝不由 `save` 触碰。`updateStatus` 只动状态列，终态的 completedAt 由仓库派生；
 * 批准凭据的存废由 DAO 决定（进 / 出草稿都清，不经过草稿的流转保留）。
 * `discardDraft` 是同一条语句的「仅草稿」版：置 CANCELLED（带完成时间）并作废凭据，非草稿行返回 false。
 * `appendExecuted` 只动已执行集，轨迹损坏时中止写入。`appendExecuted` 由执行器串行调用，无并发写。
 * `approve` 是单语句：只对草稿行盖批准凭据（`approvedAt`）并置 APPROVED，非草稿行返回 false。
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
        val existing = dao.getById(plan.id)
        if (existing == null) {
            dao.upsert(CleanupPlanCodec.toEntity(plan, clock()))
        } else {
            val rows = dao.updateDraftPayload(plan.id, CleanupPlanCodec.encodePayload(plan), clock())
            if (rows == 0) Logger.w(TAG, "plan not a draft, selection not saved id=${plan.id}")
        }
    }

    override suspend fun updateStatus(planId: String, status: CleanupPlanStatus, completedAt: Long?) {
        withContext(ioDispatcher) {
            val now = clock()
            // 终态一定带时间（调用方没给就用时钟）；任何非终态流转（如 CANCELLED → EXECUTING 续跑）都清掉它
            val effectiveCompletedAt = if (CleanupPlanOps.isTerminal(status)) completedAt ?: now else null
            dao.updateStatus(planId, status.name, now, effectiveCompletedAt, requireDraft = 0)
        }
    }

    override suspend fun approve(planId: String, now: Long): Boolean = withContext(ioDispatcher) {
        dao.approve(planId, now) == 1
    }

    override suspend fun discardDraft(planId: String): Boolean = withContext(ioDispatcher) {
        val now = clock()
        dao.updateStatus(planId, CleanupPlanStatus.CANCELLED.name, now, now, requireDraft = 1) == 1
    }

    override suspend fun appendExecuted(planId: String, uris: List<String>) = withContext(ioDispatcher) {
        val existing = dao.getById(planId)
        if (existing == null) {
            Logger.w(TAG, "appendExecuted skipped: plan row missing id=$planId")
            return@withContext
        }
        val executed = CleanupPlanCodec.decodeExecuted(existing.executedJson)
        if (executed == null) {
            // 已执行轨迹损坏：宁可这一批不记账，也绝不用新 uri 覆盖旧轨迹（会把已回收的照片当成没回收）
            Logger.e(TAG, "appendExecuted refused: executed trail is corrupt id=$planId")
            return@withContext
        }
        val all = (executed + uris).distinct()
        if (all == executed) return@withContext
        dao.updateExecuted(planId, CleanupPlanCodec.encodeExecuted(all), clock())
    }

    override suspend fun latestOpenPlan(): CleanupPlan? = withContext(ioDispatcher) {
        dao.getLatestOpen()?.let(CleanupPlanCodec::decode)
    }

    override suspend fun openPlans(): List<CleanupPlan> = withContext(ioDispatcher) {
        dao.getOpen().mapNotNull { entity -> CleanupPlanCodec.decode(entity) }
    }

    companion object {
        private const val TAG = "CleanupPlan"
    }
}
