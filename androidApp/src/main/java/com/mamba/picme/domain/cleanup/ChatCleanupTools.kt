@file:Suppress("TooGenericExceptionCaught") // 删除类功能的兜底：catch(Exception) 只记日志并把失败落成可见结局
package com.mamba.picme.domain.cleanup

import com.mamba.picme.core.common.Logger
import com.mamba.picme.domain.chat.CleanupPlanNotice
import com.mamba.picme.domain.organize.OrganizeCategorizer
import com.mamba.picme.domain.organize.StorageStory
import com.mamba.picme.domain.repository.OrganizeRepository
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** 聊天清理工具的结论：[Reply] 是给 LLM 的事实与引导；[Failure] 由 Capability 映射成 `Error:` observation。 */
sealed interface CleanupToolResult {
    data class Reply(val text: String) : CleanupToolResult
    data class Failure(val message: String) : CleanupToolResult
}

/** 聊天清理工具的执行面（实现 [ChatCleanupTools]；Capability 经它解耦，单测用 fake）。 */
interface ChatCleanupGateway {
    suspend fun prepare(sessionId: String): CleanupToolResult

    /** [sessionId] 非空且方案还是草稿时，把方案卡重新插进该会话（「查看方案」入口就在回复上方，不用往上翻）。 */
    suspend fun execute(planId: String, sessionId: String? = null): CleanupToolResult

    suspend fun storageStory(): CleanupToolResult
}

/**
 * 聊天里的 AI 清理工具面（Agent 清理 spec §10 三能力的执行点）。
 * - `prepare`：走 [CleanupPlanCoordinator.openPlan]（复用 30 分钟内的草稿），方案卡由端侧插进发起请求的会话。
 *   工具调用有 20s 级的超时，大库冷读可能更慢——所以只等 [PREPARE_BUDGET_MS]：没好就先回「正在生成」，
 *   结局（卡 / 失败 / 没有可清理内容）由后台补进会话，绝不出现「说在生成然后没下文」。
 *   D5：拿到方案后读一次去重分析状态（[refresher]），结论里按状态多说一句；分析完成后草稿的更新与回联
 *   由应用级观察者 `CleanupDedupRefresher.start` 负责，这里不为整个生命周期订阅。
 * - `execute`：**永不批准**。只对 `CleanupPlanOps.isResumable(plan)`（带批准凭据且已离开草稿态）的方案续跑；草稿、作废的草稿一律拒绝。
 * - `storageStory`：同步算账本，只回计数与字节。
 */
// 第 10 个构造参数 = D5 的去重分析状态源；其余 9 个是三工具执行面既有的依赖，不为凑数分组
class ChatCleanupTools @Suppress("LongParameterList") constructor(
    private val coordinator: CleanupPlanCoordinator,
    private val executor: CleanupPlanExecutor,
    private val plans: CleanupPlanRepository,
    private val organizeRepository: OrganizeRepository,
    private val publisher: CleanupPlanCardPublisher,
    /** 去重结果页里用户改过的保留项（保护信号，永不默认勾选）。 */
    private val userKeptUris: suspend () -> Set<String>,
    private val supported: () -> Boolean,
    /** D5：读方案相对去重分析的状态（只在拿到方案后读一次）。 */
    private val refresher: CleanupDedupRefresher,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : ChatCleanupGateway {

    /** 后台生成的产物：方案 + 拿到方案那一刻的去重分析状态（结论文案用；慢路径补卡时不用）。 */
    private data class Prepared(val plan: CleanupPlan, val dedupCoverage: DedupCoverage)

    /** 进行中的方案生成（同一时刻只起一个；后来的调用直接回「正在生成」）。 */
    private val preparing = AtomicReference<Deferred<Result<Prepared>>?>()
    private val prepareMutex = Mutex()

    override suspend fun prepare(sessionId: String): CleanupToolResult {
        if (!supported()) return CleanupToolResult.Reply(CleanupToolTexts.UNSUPPORTED)
        return prepareMutex.withLock {
            if (preparing.get()?.isCompleted == false) {
                return@withLock CleanupToolResult.Reply(CleanupToolTexts.PREPARING)
            }
            val deferred = launchPreparation(sessionId)
            preparing.set(deferred)
            val outcome = withTimeoutOrNull(PREPARE_BUDGET_MS) { deferred.await() }
            if (outcome == null) return@withLock watchSlowPath(deferred, sessionId)
            outcome.fold(
                onSuccess = { plan -> settlePrepared(plan) },
                onFailure = { error -> CleanupToolResult.Failure(error.message ?: error.javaClass.simpleName) },
            )
        }
    }

    override suspend fun execute(planId: String, sessionId: String?): CleanupToolResult {
        if (!supported()) return CleanupToolResult.Reply(CleanupToolTexts.UNSUPPORTED)
        val plan = resolvePlan(planId) ?: return CleanupToolResult.Reply(CleanupToolTexts.NO_PLAN)
        return when {
            plan.status == CleanupPlanStatus.COMPLETED -> CleanupToolResult.Reply(CleanupToolTexts.done(plan))
            // 删除红线：没有批准凭据（草稿 / 作废的草稿）一律不执行
            !CleanupPlanOps.isResumable(plan) -> unapproved(plan, sessionId)
            executor.isRunning -> CleanupToolResult.Reply(CleanupToolTexts.BUSY)
            CleanupPlanOps.remainingUris(plan).isEmpty() -> CleanupToolResult.Reply(CleanupToolTexts.NOTHING_LEFT)
            coordinator.retry(plan.id) -> CleanupToolResult.Reply(CleanupToolTexts.STARTED)
            else -> CleanupToolResult.Reply(CleanupToolTexts.BUSY)
        }
    }

    override suspend fun storageStory(): CleanupToolResult {
        val now = clock()
        val items = organizeRepository.loadItems()
        val story = StorageStory.of(items, OrganizeCategorizer.board(items, now), now)
        return CleanupToolResult.Reply(CleanupToolTexts.story(story))
    }

    /** 空串 = 最近一份未结束的方案（用户说「执行吧」时模型不一定带着 planId）。 */
    private suspend fun resolvePlan(planId: String): CleanupPlan? {
        val id = planId.ifBlank { plans.latestOpenPlan()?.id ?: return null }
        return plans.getPlan(id)
    }

    private suspend fun unapproved(plan: CleanupPlan, sessionId: String?): CleanupToolResult.Reply {
        // 真机 2026-11-29：模型会沿用会话历史里的 planId 直接调 execute，回复让用户「往上翻到那张方案卡」——
        // 草稿还在就把卡重新插到当前会话；作废的草稿不出卡（要重新生成）。
        if (plan.status == CleanupPlanStatus.DRAFT && sessionId != null) publishCard(sessionId, plan)
        val text = if (plan.status == CleanupPlanStatus.DRAFT) CleanupToolTexts.NOT_APPROVED else CleanupToolTexts.DISCARDED
        return CleanupToolResult.Reply(text)
    }

    /** 后台生成永不抛（取消除外）：失败也落成 `Result.failure`，不让异常漏进 applicationScope。 */
    private fun launchPreparation(sessionId: String): Deferred<Result<Prepared>> = scope.async {
        val outcome: Result<Prepared> = try {
            val plan = coordinator.openPlan(userKeptUris())
            // D5：拿到方案后读一次覆盖状态（openPlan 内部已按需触发后台分析）；读完即止，不留订阅
            Result.success(Prepared(plan, refresher.observeCoverage(plan).first()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        outcome.getOrNull()?.takeIf { prepared -> prepared.plan.groups.isNotEmpty() }?.let { prepared ->
            publishCard(sessionId, prepared.plan)
        }
        outcome
    }

    private suspend fun settlePrepared(prepared: Prepared): CleanupToolResult {
        val plan = prepared.plan
        if (plan.groups.isNotEmpty()) return CleanupToolResult.Reply(CleanupToolTexts.summary(plan, prepared.dedupCoverage))
        coordinator.discard(plan.id) // 没有可清理内容：不留一份空草稿
        return CleanupToolResult.Reply(CleanupToolTexts.NOTHING_TO_CLEAN)
    }

    private fun watchSlowPath(deferred: Deferred<Result<Prepared>>, sessionId: String): CleanupToolResult {
        scope.launch {
            runCatching { finishSlowPath(deferred, sessionId) }.onFailure { error ->
                if (error is CancellationException) throw error
                Logger.e(TAG, "slow path finish failed", error)
            }
        }
        return CleanupToolResult.Reply(CleanupToolTexts.PREPARING)
    }

    private suspend fun finishSlowPath(deferred: Deferred<Result<Prepared>>, sessionId: String) {
        val outcome = deferred.await()
        val plan = outcome.getOrNull()?.plan
        when {
            plan == null -> publisher.publishNotice(sessionId, CleanupPlanNotice.FAILED)
            plan.groups.isEmpty() -> {
                coordinator.discard(plan.id)
                publisher.publishNotice(sessionId, CleanupPlanNotice.NOTHING_TO_CLEAN)
            }
        }
    }

    private suspend fun publishCard(sessionId: String, plan: CleanupPlan) {
        runCatching { publisher.publishPlanCard(sessionId, plan.id) }
            .onFailure { error ->
                if (error is CancellationException) throw error
                Logger.e(TAG, "plan card publish failed id=${plan.id}", error)
            }
    }

    companion object {
        /**
         * 工具调用内等待方案生成的预算；超了先回「正在生成」，结局由后台补进会话。
         * 不做成构造参数：构造参数已到 detekt LongParameterList 上限（D5 的 refresher 是第 10 个，构造上已 Suppress），
         * 测试用虚拟时间推过预算即可。
         */
        const val PREPARE_BUDGET_MS: Long = 8_000L
        private const val TAG = "CleanupChat"
    }
}
