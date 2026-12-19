package com.mamba.picme.data.local.cleanup

import com.mamba.picme.core.common.Logger
import com.mamba.picme.data.local.dao.CleanupPlanDao
import com.mamba.picme.data.local.dao.RoutineCleanupPlanDao
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanOps
import com.mamba.picme.domain.cleanup.CleanupPlanRepository
import com.mamba.picme.domain.cleanup.CleanupRoutinePlanStateSource
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [CleanupPlanRepository] 的 Room 实现（`cleanup_plan` 表）。
 * `save` 只写草稿：没有行就整行插入；有行就只在行仍是 DRAFT 时改写 payloadJson（明细 + 勾选集）与 createdAt
 * （原地重建草稿时刷新，D5），`status` / `executedJson` 两列绝不由 `save` 触碰。`updateStatus` 只动状态列，终态的 completedAt 由仓库派生；
 * 批准凭据的存废由 DAO 决定（进 / 出草稿都清，不经过草稿的流转保留）。
 * `discardDraft` 是同一条语句的「仅草稿」版：置 CANCELLED（带完成时间）并作废凭据，非草稿行返回 false。
 * `appendExecuted` 只动已执行集，轨迹损坏时中止写入。`appendExecuted` 由执行器串行调用，无并发写。
 * `approve` 是单语句：只对草稿行盖批准凭据（`approvedAt`）并置 APPROVED，非草稿行返回 false。
 */
class RoomCleanupPlanRepository(
    private val dao: CleanupPlanDao,
    private val routineDao: RoutineCleanupPlanDao,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : CleanupPlanRepository, CleanupRoutinePlanStateSource {

    override fun observePlan(planId: String): Flow<CleanupPlan?> = dao.observeById(planId)
        .map { entity -> entity?.let(CleanupPlanCodec::decode) }
        .flowOn(ioDispatcher)

    override suspend fun getPlan(planId: String): CleanupPlan? = withContext(ioDispatcher) {
        dao.getById(planId)?.let(CleanupPlanCodec::decode)
    }

    override suspend fun save(plan: CleanupPlan) = withContext(ioDispatcher) {
        // 分段计时走系统钟而非注入的 clock（测试里是固定钟点）；真机上单行落库曾要 2–3 s，超过阈值就把慢在哪一步打出来
        val startedAt = System.currentTimeMillis()
        val existing = dao.getById(plan.id)
        val lookedUpAt = System.currentTimeMillis()
        if (existing == null) {
            val entity = CleanupPlanCodec.toEntity(plan, clock())
            val encodedAt = System.currentTimeMillis()
            dao.upsert(entity)
            logSlowSave(plan, startedAt, lookedUpAt, encodedAt, System.currentTimeMillis())
        } else {
            val payload = CleanupPlanCodec.encodePayload(plan)
            val encodedAt = System.currentTimeMillis()
            // createdAt 一并写回：原地重建（D5）取的是现在；改勾选时方案对象来自行本身，写回的是同一个值
            val rows = dao.updateDraftPayload(plan.id, payload, plan.createdAt, clock())
            if (rows == 0) Logger.w(TAG, "plan not a draft, selection not saved id=${plan.id}")
            logSlowSave(plan, startedAt, lookedUpAt, encodedAt, System.currentTimeMillis())
        }
    }

    /**
     * 落库总耗时超过 [SLOW_SAVE_MS] 才打一行分段耗时：查行 / 编码 payload / 写行；rows = payload 里的成员行数。
     * Room 挂起 DAO 调用排队等执行器的时间算在对应那一段里——「写」段很长多半是执行器被大查询占住，而不是这条写入本身。
     */
    private fun logSlowSave(
        plan: CleanupPlan,
        startedAt: Long,
        lookedUpAt: Long,
        encodedAt: Long,
        finishedAt: Long,
    ) {
        val total = finishedAt - startedAt
        if (total <= SLOW_SAVE_MS) return
        val rows = plan.groups.sumOf { group -> group.members.size }
        Logger.i(
            TAG,
            "plan save slow total=${total}ms lookup=${lookedUpAt - startedAt}ms " +
                "encode=${encodedAt - lookedUpAt}ms write=${finishedAt - encodedAt}ms rows=$rows",
        )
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

    override suspend fun removeExecuted(planId: String, uris: List<String>) = withContext(ioDispatcher) {
        val existing = dao.getById(planId)
        if (existing == null) {
            Logger.w(TAG, "removeExecuted skipped: plan row missing id=$planId")
            return@withContext
        }
        val executed = CleanupPlanCodec.decodeExecuted(existing.executedJson)
        if (executed == null) {
            // 同 appendExecuted：轨迹损坏绝不整列重写
            Logger.e(TAG, "removeExecuted refused: executed trail is corrupt id=$planId")
            return@withContext
        }
        val remaining = executed - uris.toSet()
        if (remaining.size == executed.size) return@withContext
        dao.updateExecuted(planId, CleanupPlanCodec.encodeExecuted(remaining), clock())
    }

    /** 同 DAO `getLatestOpen`：未终态，或带批准凭据的 CANCELLED（被停止、可续跑）；作废的草稿与 COMPLETED 不算。 */
    override suspend fun latestOpenPlan(): CleanupPlan? = withContext(ioDispatcher) {
        dao.getLatestOpen()?.let(CleanupPlanCodec::decode)
    }

    override suspend fun openPlans(): List<CleanupPlan> = withContext(ioDispatcher) {
        dao.getOpen().mapNotNull { entity -> CleanupPlanCodec.decode(entity) }
    }


    override suspend fun latestCompletedAt(): Long? = withContext(ioDispatcher) {
        routineDao.latestCompletedAt()
    }

    override suspend fun hasActiveExecution(): Boolean = withContext(ioDispatcher) {
        routineDao.hasActiveExecution()
    }

    companion object {
        private const val TAG = "CleanupPlan"

        /** 落库超过这个总时长才打 `plan save slow` 分段耗时行（info）。 */
        private const val SLOW_SAVE_MS = 200L
    }
}
