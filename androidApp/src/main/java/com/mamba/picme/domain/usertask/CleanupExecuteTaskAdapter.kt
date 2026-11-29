package com.mamba.picme.domain.usertask

import androidx.annotation.VisibleForTesting
import com.mamba.picme.domain.cleanup.CleanupExecutePhase
import com.mamba.picme.domain.cleanup.CleanupExecuteProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** 清理任务的引擎控制口（真实实现转给 `CleanupPlanCoordinator.control`）。 */
fun interface CleanupExecuteControl {
    /** action ∈ [CleanupExecuteTaskAdapter.ACTION_CANCEL] / [CleanupExecuteTaskAdapter.ACTION_RETRY]。 */
    suspend operator fun invoke(action: String, planId: String)
}

/**
 * `CLEANUP_EXECUTE` 适配器（Agent 清理 M2，仿 [DedupScanTaskAdapter]）：一个方案一个任务（`cleanup:<planId>`），
 * 进度取自执行器的 `progress` 流；动词经 [CleanupExecuteControl] 转发。引擎零侵入。
 *
 * 进度口径：`progress` = 已处理 / 执行清单（等待系统确认期间为 null → 不定进度）；
 * 文案「已处理/总数」。带失败数的完成态附 PARTIAL_FAILURES（errorDetail = 失败数）。
 * 启动对账：进度流为 null 时，库里的活动行对应的方案必然不在执行中（终态值会停留在流里）→
 * 进程曾死在任务里 → FAILED(PROCESS_TERMINATED)，RETRY 即续跑。
 */
class CleanupExecuteTaskAdapter(
    private val registry: UserTaskRegistry,
    private val control: CleanupExecuteControl,
    private val scope: CoroutineScope,
    private val progressFlow: Flow<CleanupExecuteProgress?>,
) : UserTaskAdapter {

    override val kind: UserTaskKind = UserTaskKind.CLEANUP_EXECUTE

    /** 非幂等：重复调用会起双订阅；当前唯一调用方 UserTaskRegistry.registerAdapter 保证单次。 */
    override fun start() {
        scope.launch { progressFlow.collect { progress -> sync(progress) } }
    }

    @VisibleForTesting
    internal suspend fun sync(progress: CleanupExecuteProgress?) {
        when {
            progress != null && progress.isActive -> syncActive(progress)
            progress != null -> syncTerminal(progress)
            else -> reconcileOrphans()
        }
    }

    private suspend fun syncActive(progress: CleanupExecuteProgress) {
        val taskId = taskIdFor(progress.planId)
        registry.upsertStatus(taskId, kind, displayName = null, status = UserTaskStatus.RUNNING)
        registry.updateProgress(
            taskId,
            TaskProgressSnapshot(
                progress = progress.fraction,
                progressText = "${progress.processedCount}/${progress.total}",
                etaMs = null,
            ),
        )
    }

    private suspend fun syncTerminal(progress: CleanupExecuteProgress) {
        val status = when (progress.phase) {
            CleanupExecutePhase.COMPLETED -> UserTaskStatus.COMPLETED
            CleanupExecutePhase.CANCELLED -> UserTaskStatus.CANCELLED
            CleanupExecutePhase.FAILED,
            CleanupExecutePhase.RUNNING,
            CleanupExecutePhase.WAITING_CONSENT,
            -> UserTaskStatus.FAILED
        }
        val partial = progress.phase == CleanupExecutePhase.COMPLETED && progress.failedCount > 0
        registry.upsertStatus(
            id = taskIdFor(progress.planId),
            kind = kind,
            displayName = null,
            status = status,
            errorCode = if (partial) UserTaskErrorCode.PARTIAL_FAILURES else null,
            errorDetail = if (partial) progress.failedCount.toString() else null,
        )
    }

    private suspend fun reconcileOrphans() {
        registry.activeIdsOfKind(kind).forEach { taskId ->
            registry.upsertStatus(taskId, kind, displayName = null, status = UserTaskStatus.FAILED, errorCode = UserTaskErrorCode.PROCESS_TERMINATED)
        }
    }

    override suspend fun perform(taskId: String, action: UserTaskAction) {
        val planId = planIdOf(taskId) ?: return
        val verb = when (action) {
            UserTaskAction.CANCEL -> ACTION_CANCEL
            UserTaskAction.RETRY -> ACTION_RETRY
            UserTaskAction.PAUSE,
            UserTaskAction.RESUME,
            -> return
        }
        control(verb, planId)
    }

    companion object {
        const val ID_PREFIX = "cleanup:"
        const val ACTION_CANCEL = "cancel"
        const val ACTION_RETRY = "retry"

        fun taskIdFor(planId: String): String = ID_PREFIX + planId

        fun planIdOf(taskId: String): String? =
            taskId.takeIf { id -> id.startsWith(ID_PREFIX) && id.length > ID_PREFIX.length }
                ?.removePrefix(ID_PREFIX)
    }
}
