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
    suspend fun execute(planId: String): CleanupToolResult
    suspend fun storageStory(): CleanupToolResult
}

/**
 * 聊天里的 AI 清理工具面（Agent 清理 spec §10 三能力的执行点）。
 * - `prepare`：走 [CleanupPlanCoordinator.openPlan]（复用 30 分钟内的草稿），方案卡由端侧插进发起请求的会话。
 *   工具调用有 20s 级的超时，大库冷读可能更慢——所以只等 [PREPARE_BUDGET_MS]：没好就先回「正在生成」，
 *   结局（卡 / 失败 / 没有可清理内容）由后台补进会话，绝不出现「说在生成然后没下文」。
 * - `execute`：**永不批准**。只对 `CleanupPlanOps.isResumable(plan)`（带批准凭据且已离开草稿态）的方案续跑；草稿、作废的草稿一律拒绝。
 * - `storageStory`：同步算账本，只回计数与字节。
 */
class ChatCleanupTools(
    private val coordinator: CleanupPlanCoordinator,
    private val executor: CleanupPlanExecutor,
    private val plans: CleanupPlanRepository,
    private val organizeRepository: OrganizeRepository,
    private val publisher: CleanupPlanCardPublisher,
    /** 去重结果页里用户改过的保留项（保护信号，永不默认勾选）。 */
    private val userKeptUris: suspend () -> Set<String>,
    private val supported: () -> Boolean,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : ChatCleanupGateway {

    /** 进行中的方案生成（同一时刻只起一个；后来的调用直接回「正在生成」）。 */
    private val preparing = AtomicReference<Deferred<Result<CleanupPlan>>?>()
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

    override suspend fun execute(planId: String): CleanupToolResult {
        if (!supported()) return CleanupToolResult.Reply(CleanupToolTexts.UNSUPPORTED)
        val plan = resolvePlan(planId) ?: return CleanupToolResult.Reply(CleanupToolTexts.NO_PLAN)
        return when {
            plan.status == CleanupPlanStatus.COMPLETED -> CleanupToolResult.Reply(CleanupToolTexts.done(plan))
            // 删除红线：没有批准凭据（草稿 / 作废的草稿）一律不执行
            !CleanupPlanOps.isResumable(plan) -> unapproved(plan)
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

    private fun unapproved(plan: CleanupPlan): CleanupToolResult.Reply = CleanupToolResult.Reply(
        if (plan.status == CleanupPlanStatus.DRAFT) CleanupToolTexts.NOT_APPROVED else CleanupToolTexts.DISCARDED,
    )

    /** 后台生成永不抛（取消除外）：失败也落成 `Result.failure`，不让异常漏进 applicationScope。 */
    private fun launchPreparation(sessionId: String): Deferred<Result<CleanupPlan>> = scope.async {
        val outcome: Result<CleanupPlan> = try {
            Result.success(coordinator.openPlan(userKeptUris()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        outcome.getOrNull()?.takeIf { plan -> plan.groups.isNotEmpty() }?.let { plan -> publishCard(sessionId, plan) }
        outcome
    }

    private suspend fun settlePrepared(plan: CleanupPlan): CleanupToolResult {
        if (plan.groups.isNotEmpty()) return CleanupToolResult.Reply(CleanupToolTexts.summary(plan))
        coordinator.discard(plan.id) // 没有可清理内容：不留一份空草稿
        return CleanupToolResult.Reply(CleanupToolTexts.NOTHING_TO_CLEAN)
    }

    private fun watchSlowPath(deferred: Deferred<Result<CleanupPlan>>, sessionId: String): CleanupToolResult {
        scope.launch {
            runCatching { finishSlowPath(deferred, sessionId) }.onFailure { error ->
                if (error is CancellationException) throw error
                Logger.e(TAG, "slow path finish failed", error)
            }
        }
        return CleanupToolResult.Reply(CleanupToolTexts.PREPARING)
    }

    private suspend fun finishSlowPath(deferred: Deferred<Result<CleanupPlan>>, sessionId: String) {
        val outcome = deferred.await()
        val plan = outcome.getOrNull()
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
         * 不做成构造参数：10 个参数已触 detekt LongParameterList 上限，测试用虚拟时间推过预算即可。
         */
        const val PREPARE_BUDGET_MS: Long = 8_000L
        private const val TAG = "CleanupChat"
    }
}
