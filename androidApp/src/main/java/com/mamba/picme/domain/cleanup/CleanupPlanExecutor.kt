package com.mamba.picme.domain.cleanup

import com.mamba.picme.core.common.Logger
import com.mamba.picme.domain.trash.TrashBackend
import com.mamba.picme.domain.trash.TrashOutcome
import com.mamba.picme.domain.trash.TrashSessionController
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 一次方案执行的阶段。 */
enum class CleanupExecutePhase { RUNNING, WAITING_CONSENT, COMPLETED, CANCELLED, FAILED }

/** 执行进度快照（仅内存；终态值停留在 [CleanupPlanExecutor.progress] 直到下一次执行）。 */
data class CleanupExecuteProgress(
    val planId: String,
    val phase: CleanupExecutePhase,
    /** 执行清单总数 = 勾选集大小。 */
    val total: Int,
    val trashedCount: Int,
    val freedBytes: Long,
    /** 开始执行时已不在媒体库的 uri 数（不算失败）。 */
    val skippedCount: Int = 0,
    /** 系统确认后仍未删除的 uri 数。 */
    val failedCount: Int = 0,
) {
    val isActive: Boolean
        get() = phase == CleanupExecutePhase.RUNNING || phase == CleanupExecutePhase.WAITING_CONSENT
    val processedCount: Int get() = trashedCount + skippedCount + failedCount

    /** 等待系统确认期间为不定进度。 */
    val fraction: Float?
        get() = when {
            phase == CleanupExecutePhase.WAITING_CONSENT -> null
            total <= 0 -> 1f
            else -> (processedCount.toFloat() / total).coerceIn(0f, 1f)
        }
}

/**
 * 清理方案执行器（Agent 清理 spec §4/§15 D1）：批准后串行驱动既有回收站通路。
 * - 静默可用：`TrashBackend.trySilentTrash` 分批（[SILENT_BATCH_SIZE]），批间更新进度、落库、可取消；
 * - 否则 / 漏网：剩余 uri 合成一个系统确认请求，经独占的 [TrashSessionController] 等界面宿主拉起弹窗；
 * - 已回收的不回滚（回收站即撤销通道），CANCEL 只停后续；
 * - 同一时刻只跑一个方案（单授权通道）。
 */
class CleanupPlanExecutor(
    private val plans: CleanupPlanRepository,
    private val backend: TrashBackend,
    private val consent: TrashSessionController,
    private val ioDispatcher: CoroutineDispatcher,
    private val scope: CoroutineScope,
    private val onTrashed: suspend (uris: List<String>) -> Unit = {},
    private val onCompleted: suspend (plan: CleanupPlan) -> Unit = {},
    private val batchSize: Int = SILENT_BATCH_SIZE,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val running = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)
    private val _progress = MutableStateFlow<CleanupExecuteProgress?>(null)
    val progress: StateFlow<CleanupExecuteProgress?> = _progress.asStateFlow()

    /** 当前系统确认请求的结局等待句柄；outcome / errorEvent 任一到达即完成。 */
    @Volatile
    private var outcomeAwaiter: CompletableDeferred<TrashOutcome?>? = null

    init {
        // 订阅者必须先于首个请求就位：outcomes 是 replay=0 的 SharedFlow，Cancelled / Unsupported 走 tryEmit
        scope.launch {
            consent.outcomes.collect { outcome -> outcomeAwaiter?.complete(outcome) }
        }
        scope.launch {
            consent.errorEvent.collect { raised ->
                if (raised) {
                    consent.consumeErrorEvent()
                    outcomeAwaiter?.complete(null)
                }
            }
        }
    }

    val isRunning: Boolean get() = running.get()

    /** 启动或续跑：方案须为 APPROVED（首次）或 EXECUTING（续跑）；已有执行在跑返回 false。 */
    suspend fun start(planId: String): Boolean {
        if (!running.compareAndSet(false, true)) return false
        val plan = plans.getPlan(planId)
        if (plan == null ||
            (plan.status != CleanupPlanStatus.APPROVED && plan.status != CleanupPlanStatus.EXECUTING)
        ) {
            running.set(false)
            return false
        }
        cancelRequested.set(false)
        scope.launch { run(plan) }
        return true
    }

    /** 停止后续批次；已回收的不回滚。系统确认弹窗开着时等于撤回该请求。 */
    fun cancel(planId: String) {
        if (!running.get() || _progress.value?.planId != planId) return
        cancelRequested.set(true)
        consent.cancelPendingRequest(tagFor(planId))
    }

    private suspend fun run(plan: CleanupPlan) {
        val planId = plan.id
        try {
            if (plan.status != CleanupPlanStatus.EXECUTING) {
                plans.updateStatus(planId, CleanupPlanStatus.EXECUTING)
            }
            val tally = Tally(plan)
            publish(CleanupExecutePhase.RUNNING, tally, planId)
            val remaining = CleanupPlanOps.remainingUris(plan)
            val existing = withContext(ioDispatcher) { backend.queryExisting(remaining) }.toSet()
            val targets = remaining.filter { uri -> uri in existing }
            tally.skipped = remaining.size - targets.size
            if (!backend.isSupported) {
                settle(planId, CleanupExecutePhase.FAILED, tally)
                return
            }
            val leftovers = if (backend.canSilentTrash()) trashSilently(planId, tally, targets) else targets
            if (leftovers.isNotEmpty() && !cancelRequested.get()) {
                tally.failed = requestConsent(planId, tally, leftovers).size
            }
            val phase = if (cancelRequested.get()) CleanupExecutePhase.CANCELLED else CleanupExecutePhase.COMPLETED
            settle(planId, phase, tally)
        } finally {
            running.set(false)
        }
    }

    /** 静默分批；返回静默没搞定的 uri（留待系统确认）。 */
    private suspend fun trashSilently(planId: String, tally: Tally, targets: List<String>): List<String> {
        var leftovers = emptyList<String>()
        for (batch in targets.chunked(batchSize)) {
            if (cancelRequested.get()) break
            val done = silentTrash(batch)
            recordTrashed(planId, tally, batch.filter { uri -> uri in done })
            leftovers += batch.filter { uri -> uri !in done }
            publish(CleanupExecutePhase.RUNNING, tally, planId)
        }
        return leftovers
    }

    /**
     * 一批静默直写。快路径抛异常按「不可用」结算——与 [TrashSessionController] 同口径：
     * 该批整体回落系统确认，不让一次 IPC 异常炸掉整次执行；协程取消照常向上穿透。
     */
    private suspend fun silentTrash(batch: List<String>): Set<String> = withContext(ioDispatcher) {
        runCatching { backend.trySilentTrash(batch) }
            .onFailure { error -> if (error is CancellationException) throw error }
            .fold(
                onSuccess = { done -> done?.toSet().orEmpty() },
                onFailure = { error ->
                    Logger.w(TAG, "silent trash failed, falling back to system consent count=${batch.size}", error)
                    emptySet()
                },
            )
    }

    /** 发一次系统确认并等结局；返回确认后仍未删除的 uri。 */
    private suspend fun requestConsent(planId: String, tally: Tally, uris: List<String>): List<String> {
        if (consent.pendingRequest.value != null) return uris
        val awaiter = CompletableDeferred<TrashOutcome?>()
        outcomeAwaiter = awaiter
        publish(CleanupExecutePhase.WAITING_CONSENT, tally, planId)
        consent.requestTrash(uris, tagFor(planId))
        return when (val outcome = awaiter.await()) {
            is TrashOutcome.Trashed -> {
                // 只认本次请求里的 uri：已执行集永远 ⊆ 勾选集
                val requested = uris.toSet()
                val trashed = outcome.trashedUris.filter { uri -> uri in requested }
                recordTrashed(planId, tally, trashed)
                uris - trashed.toSet()
            }
            is TrashOutcome.Cancelled -> {
                cancelRequested.set(true)
                uris
            }
            // null = 授权请求构造失败；Unsupported = 平台不支持——都按「未能删除」结算
            else -> uris
        }
    }

    /**
     * 已回收的一批：记账、落库、通知宿主刷新本地媒体缓存（否则被回收的项会留在 media_assets 里
     * 继续出现在清理建议中）。静默批与系统确认共用，两条路径回收的都要进已执行集。
     */
    private suspend fun recordTrashed(planId: String, tally: Tally, hit: List<String>) {
        if (hit.isEmpty()) return
        tally.trashed += hit
        plans.appendExecuted(planId, hit)
        onTrashed(hit)
    }

    private suspend fun settle(planId: String, phase: CleanupExecutePhase, tally: Tally) {
        val status = when (phase) {
            CleanupExecutePhase.COMPLETED -> CleanupPlanStatus.COMPLETED
            CleanupExecutePhase.CANCELLED -> CleanupPlanStatus.CANCELLED
            CleanupExecutePhase.RUNNING,
            CleanupExecutePhase.WAITING_CONSENT,
            CleanupExecutePhase.FAILED,
            -> null
        }
        if (status != null) plans.updateStatus(planId, status, clock())
        publish(phase, tally, planId)
        if (phase == CleanupExecutePhase.COMPLETED) {
            plans.getPlan(planId)?.let { finalPlan -> onCompleted(finalPlan) }
        }
    }

    private fun publish(phase: CleanupExecutePhase, tally: Tally, planId: String) {
        _progress.value = CleanupExecuteProgress(
            planId = planId,
            phase = phase,
            total = tally.total,
            trashedCount = tally.trashed.size,
            freedBytes = tally.freedBytes(),
            skippedCount = tally.skipped,
            failedCount = tally.failed,
        )
    }

    private class Tally(val plan: CleanupPlan) {
        val total: Int = plan.selectedUris.size
        var trashed: MutableList<String> = plan.executedUris.toMutableList()
        var skipped = 0
        var failed = 0
        private val sizes: Map<String, Long> = plan.groups
            .flatMap { group -> group.members }
            .associate { member -> member.uri to member.sizeBytes }

        fun freedBytes(): Long = trashed.sumOf { uri -> sizes[uri] ?: 0L }
    }

    companion object {
        /** 静默回收每批 uri 数（spec §15 D1；`createTrashRequest` 的 URI 数没有平台上限，保守取值）。 */
        const val SILENT_BATCH_SIZE = 50
        private const val TAG = "CleanupPlanExecutor"
        private const val TAG_PREFIX = "cleanup:"
        fun tagFor(planId: String): String = TAG_PREFIX + planId
    }
}
