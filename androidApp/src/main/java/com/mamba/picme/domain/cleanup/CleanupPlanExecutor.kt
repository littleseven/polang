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
    /** 开始执行时已不在媒体库、或被删除前最后一道闸挡下（不可选成员）的 uri 数（不算失败）。 */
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
 * 清理方案执行器：批准后串行驱动既有回收站通路。
 * - 静默可用：`TrashBackend.trySilentTrash` 分批（[SILENT_BATCH_SIZE]），批间更新进度、落库、可取消；
 * - 否则 / 漏网：剩余 uri 合成一个系统确认请求，经独占的 [TrashSessionController] 等界面宿主拉起弹窗；
 * - 已回收的不回滚（回收站即撤销通道），CANCEL 只停后续；
 * - 同一时刻只跑一个方案（单授权通道）；
 * - 任何非取消异常 / 系统确认请求被丢弃 → 落 FAILED（方案行停在 EXECUTING，RETRY 从已执行集续跑），
 *   绝不停在「运行中」；[run] 开头读保护信号失败同样走这条兜底，运行槽随之释放。
 */
/** 撤销恢复结果（战报卡「撤销」按钮，2026-12-05）。 */
sealed interface CleanupRestoreResult {
    /** 恢复成功（含部分恢复）：[count] = 实际回到库中的项数。 */
    data class Restored(val count: Int) : CleanupRestoreResult

    /** 用户取消系统授权 / 授权流程未走完 / token 构建失败。 */
    data object NotCompleted : CleanupRestoreResult

    /** 未发起：执行器忙 / 平台不支持 / 方案不存在 / 方案未完成 / 没有已执行项 / 授权通道被占。 */
    data object Rejected : CleanupRestoreResult
}

// 构造参数都是执行路径各自独立的注入点（仓库 / 后端 / 确认控制器 / 调度器 / 作用域 / 回调 / 批大小 / 钟点 / 保护信号源 /
// 用户保留项读取口），不为凑数分组——同 CleanupPlanCoordinator
class CleanupPlanExecutor @Suppress("LongParameterList") constructor(
    private val plans: CleanupPlanRepository,
    private val backend: TrashBackend,
    private val consent: TrashSessionController,
    private val ioDispatcher: CoroutineDispatcher,
    private val scope: CoroutineScope,
    private val onTrashed: suspend (uris: List<String>) -> Unit = {},
    private val onCompleted: suspend (plan: CleanupPlan) -> Unit = {},
    private val batchSize: Int = SILENT_BATCH_SIZE,
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** 启动时补查保护信号的源（批准之后才变成「必须保留」的照片不执行）；默认无保护数据。 */
    private val protectionSource: CleanupProtectionSource = CleanupProtectionSource.NONE,
    /** 去重结果页里用户改过的保留项的读取口（容器镜像 `AppContainer.dedupUserKeptUris`）：与协调器同一个，保护闸里一并算。 */
    private val userKeptUris: suspend () -> Set<String> = { emptySet() },
) {
    private val running = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)

    /**
     * 当前执行中的方案 id：自 [start] 取到运行标志起、到 [run] 收尾止。[cancel] 以它为准，
     * 不依赖首帧进度——否则进度发布前的取消会被忽略，或被 start 末尾的复位冲掉。
     */
    @Volatile
    private var activePlanId: String? = null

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

    /**
     * 启动或续跑：方案须为 APPROVED（首次）或 EXECUTING（续跑），且必须带批准凭据（[CleanupPlan.approvedAt]）——
     * 没有凭据的方案一律拒绝（协调器闸之外的最后一道防线）；已有执行在跑返回 false。
     * 续跑可能隔在批准后很久：批准之后才变成「必须保留」的照片（[applyProtections]）不执行。这道闸在 [run] 里过、
     * 不在这里：保护信号读不出来时走 run 的兜底（FAILED + 释放运行槽），而不是带着运行标志从本方法漏出、把执行器占死。
     */
    suspend fun start(planId: String): Boolean {
        if (!running.compareAndSet(false, true)) return false
        // 先登记活动方案再复位取消标志：读方案期间到达的 cancel 既不会被忽略，也不会被复位冲掉
        activePlanId = planId
        cancelRequested.set(false)
        val plan = runCatching { plans.getPlan(planId) }
            .onFailure { error ->
                // 读方案失败 / 被取消都不能把运行标志占死——否则此后每次 start 都返回 false
                release()
                if (error is CancellationException) throw error
                Logger.e(TAG, "cannot read plan, start aborted plan=$planId", error)
            }
            .getOrThrow()
        if (plan == null ||
            (plan.status != CleanupPlanStatus.APPROVED && plan.status != CleanupPlanStatus.EXECUTING)
        ) {
            release()
            return false
        }
        if (plan.approvedAt == null) {
            // 最后一道防线：没有批准凭据的方案（作废的草稿、历史行）绝不动媒体库，哪怕状态说它可执行
            Logger.w(TAG, "start refused: no approval credential plan=$planId status=${plan.status}")
            release()
            return false
        }
        scope.launch { run(plan) }
        return true
    }

    /** 停止后续批次；已回收的不回滚。系统确认弹窗开着时等于撤回该请求。 */
    fun cancel(planId: String) {
        if (!running.get() || activePlanId != planId) return
        cancelRequested.set(true)
        consent.cancelPendingRequest(tagFor(planId))
    }

    /**
     * 撤销恢复（2026-12-05 战报卡「撤销」按钮，chat.yaml §3.2 cleanup_report）：把方案已回收的
     * 媒体从系统回收站恢复回来。走与执行同一条 [consent] 单授权通道——执行器忙 / 平台不支持 /
     * 方案不存在 / 方案未完成 / 没有已执行项一律 [CleanupRestoreResult.Rejected]，不发起请求。
     * 恢复成功后从方案已执行集移除已恢复 uri（[CleanupPlanRepository.removeExecuted]）：
     * 战报卡按 executedUris 实时显隐撤销钮，全部恢复后按钮自动消失；部分恢复时剩余项仍可再撤销。
     * outcome 复用 init 里的收集器（执行空闲时 outcomeAwaiter 为 null，收集到的事件自然丢弃）。
     */
    suspend fun restoreExecuted(planId: String): CleanupRestoreResult {
        if (running.get() || !consent.isSupported) return CleanupRestoreResult.Rejected
        val plan = runCatching { plans.getPlan(planId) }
            .onFailure { error -> Logger.e(TAG, "restoreExecuted: cannot read plan $planId", error) }
            .getOrNull() ?: return CleanupRestoreResult.Rejected
        if (plan.status != CleanupPlanStatus.COMPLETED || plan.executedUris.isEmpty()) {
            return CleanupRestoreResult.Rejected
        }
        val awaiter = CompletableDeferred<TrashOutcome?>()
        outcomeAwaiter = awaiter
        try {
            // 单槽拒绝（有 pending / 在途请求）→ 同步丢弃
            if (!consent.requestRestore(plan.executedUris)) return CleanupRestoreResult.Rejected
            return when (val outcome = awaiter.await()) {
                is TrashOutcome.Restored -> {
                    if (outcome.restoredUris.isNotEmpty()) {
                        runCatching { plans.removeExecuted(planId, outcome.restoredUris) }
                            .onFailure { error ->
                                Logger.e(TAG, "restoreExecuted: removeExecuted failed plan=$planId", error)
                            }
                    }
                    CleanupRestoreResult.Restored(outcome.restoredUris.size)
                }
                else -> CleanupRestoreResult.NotCompleted
            }
        } finally {
            outcomeAwaiter = null
        }
    }

    @Suppress("TooGenericExceptionCaught") // 删除路径兜底语义：任何非取消异常都必须落可见终态（FAILED），不得漏回作用域
    private suspend fun run(approved: CleanupPlan) {
        val planId = approved.id
        // 保护闸还没过时的账本（读信号失败落 FAILED 用）：总数按批准时的清单、已回收 = 上次续跑前的已执行集
        var tally = Tally(approved)
        try {
            // 最后一道保护闸：批准之后才变成「必须保留」的照片（KEEP 抑制 / 去重结果改保留项 / 人物被命名）不进执行清单。
            // 放在 try 的第一句、写 EXECUTING 之前：读信号抛异常直接走下面的兜底，不动媒体库，运行槽由 finally 释放
            val plan = applyProtections(approved)
            tally = Tally(plan)
            if (plan.status != CleanupPlanStatus.EXECUTING) {
                plans.updateStatus(planId, CleanupPlanStatus.EXECUTING)
            }
            publish(CleanupExecutePhase.RUNNING, tally, planId)
            // 不支持的设备上不必逐 uri 查库（上千次 binder IPC）
            if (!backend.isSupported) {
                settle(planId, CleanupExecutePhase.FAILED, tally)
                return
            }
            val remaining = CleanupPlanOps.remainingUris(plan)
            val existing = withContext(ioDispatcher) { backend.queryExisting(remaining) }.toSet()
            val targets = deletable(plan, remaining, existing)
            tally.skipped = remaining.size - targets.size
            val leftovers = if (backend.canSilentTrash()) trashSilently(planId, tally, targets) else targets
            if (leftovers.isNotEmpty() && !cancelRequested.get()) {
                tally.failed = requestConsent(planId, tally, leftovers).size
            }
            val phase = when {
                tally.aborted -> CleanupExecutePhase.FAILED
                cancelRequested.get() -> CleanupExecutePhase.CANCELLED
                else -> CleanupExecutePhase.COMPLETED
            }
            settle(planId, phase, tally)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            // 任何非取消异常都落可见终态（任务卡绝不停在「运行中」）。FAILED 不写方案状态：行停在 EXECUTING，
            // 任务 FAILED + RETRY 从已落库的已执行集续跑。
            Logger.e(TAG, "run failed, settling FAILED plan=$planId", error)
            settle(planId, CleanupExecutePhase.FAILED, tally)
        } finally {
            outcomeAwaiter = null
            release()
        }
    }

    /**
     * 保护闸：把**现在**的保护信号补到执行清单上——数据源快照 ∪ 注入读取口的用户保留项（去重结果里改过的保留项，
     * 与协调器 [CleanupPlanCoordinator] 读同一个容器镜像 `dedupUserKeptUris`），数据源快照自带的 userKeptUris 一并算。
     * 只改本次执行清单、不写回方案行（行由协调器在批准前补）。读信号抛异常由 [run] 的兜底接住。
     */
    private suspend fun applyProtections(plan: CleanupPlan): CleanupPlan {
        val snapshot = protectionSource.snapshot()
        val effective = CleanupPlanOps.applyLateProtections(
            plan,
            snapshot.copy(userKeptUris = snapshot.userKeptUris + userKeptUris()),
        )
        if (effective !== plan) {
            Logger.i(
                TAG,
                "late protections dropped ${plan.selectedUris.size - effective.selectedUris.size} uri(s) plan=${plan.id}",
            )
        }
        return effective
    }

    /**
     * 删除前最后一道闸：执行清单里只留「仍在媒体库 ∧ 是方案的可选成员」的 uri。keeper / mustKeep 不在
     * 可选集里，正常路径到不了这里（构建器与解码都不会把它们放进勾选集）——这是删除红线的兜底。
     * 被挡下的 uri 计入 skipped（不算失败），不进任何回收请求。
     */
    private fun deletable(plan: CleanupPlan, remaining: List<String>, existing: Set<String>): List<String> {
        val selectable = plan.groups.flatMapTo(mutableSetOf()) { group -> group.selectableUris }
        val present = remaining.filter { uri -> uri in existing }
        val targets = present.filter { uri -> uri in selectable }
        if (targets.size != present.size) {
            Logger.w(TAG, "selectable gate dropped ${present.size - targets.size} uri(s) plan=${plan.id}")
        }
        return targets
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

    /**
     * 发一次系统确认并等结局；返回确认后仍未删除的 uri。
     * 请求被控制器同步丢弃（别的请求占着确认通道）时没有结局可等：整批按失败记账并标记 [Tally.aborted]，
     * 本次执行落 FAILED（删除通道被堵，用户须重试），而不是干等或冒充完成。
     */
    private suspend fun requestConsent(planId: String, tally: Tally, uris: List<String>): List<String> {
        val awaiter = CompletableDeferred<TrashOutcome?>()
        outcomeAwaiter = awaiter
        val accepted = consent.requestTrash(uris, tagFor(planId))
        if (!accepted) {
            Logger.e(TAG, "consent request dropped (channel busy), plan=$planId count=${uris.size}")
            outcomeAwaiter = null
            tally.aborted = true
            return uris
        }
        publish(CleanupExecutePhase.WAITING_CONSENT, tally, planId)
        val outcome = awaiter.await()
        // 结局已到手：立刻断开等待句柄，迟到的 outcome / errorEvent 不可能再去完成一个过期的等待者
        outcomeAwaiter = null
        return when (outcome) {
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

    /**
     * 收尾：先发布终态进度，再落方案状态。顺序不能反——进程若死在两步之间，任务卡已是 COMPLETED 而方案行还停在
     * EXECUTING：方案页按「被中断」显示，续跑时没有剩余项、直接补完（自愈）。反过来的话任务卡会永远停在
     * RUNNING / FAILED，而 RETRY 对已完成的方案是空操作。
     */
    private suspend fun settle(planId: String, phase: CleanupExecutePhase, tally: Tally) {
        publish(phase, tally, planId)
        val status = when (phase) {
            CleanupExecutePhase.COMPLETED -> CleanupPlanStatus.COMPLETED
            CleanupExecutePhase.CANCELLED -> CleanupPlanStatus.CANCELLED
            CleanupExecutePhase.RUNNING,
            CleanupExecutePhase.WAITING_CONSENT,
            CleanupExecutePhase.FAILED,
            -> null
        }
        if (status != null) persistStatus(planId, status)
        if (phase == CleanupExecutePhase.COMPLETED) publishReport(planId)
    }

    /**
     * 终态进度已发布之后的落库：写失败只记日志。漏回 [run] 会被兜底再次 settle 成 FAILED，
     * 把刚发布的终态（照片其实都已回收）改写掉；行留在 EXECUTING 即可——方案页按被中断显示，续跑无事可做便补完。
     */
    @Suppress("TooGenericExceptionCaught") // 落库失败不得改写已发布的终态进度，也不得漏回作用域
    private suspend fun persistStatus(planId: String, status: CleanupPlanStatus) {
        try {
            plans.updateStatus(planId, status, clock())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Logger.e(TAG, "cannot persist terminal status plan=$planId status=$status", error)
        }
    }

    /**
     * 终态进度发布之后的战报发布：报告器抛异常只记日志——不得把已完成的执行改写成失败，
     * 也不得把异常漏回作用域。
     */
    @Suppress("TooGenericExceptionCaught") // 战报是尽力而为：报告器抛什么都只记日志，终态已发布
    private suspend fun publishReport(planId: String) {
        try {
            plans.getPlan(planId)?.let { finalPlan -> onCompleted(finalPlan) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Logger.e(TAG, "report publisher failed after completion plan=$planId", error)
        }
    }

    /** 释放运行槽。先清活动方案再还标志：反过来的话，随后 start 刚写入的 id 会被这里清掉。 */
    private fun release() {
        activePlanId = null
        running.set(false)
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

        /** 系统确认请求被控制器同步丢弃（删除通道被堵）：本次执行不能算完成，须落 FAILED 让用户重试。 */
        var aborted: Boolean = false

        private val sizes: Map<String, Long> = plan.groups
            .flatMap { group -> group.members }
            .associate { member -> member.uri to member.sizeBytes }

        fun freedBytes(): Long = trashed.sumOf { uri -> sizes[uri] ?: 0L }
    }

    companion object {
        /** 静默回收每批 uri 数（`createTrashRequest` 的 URI 数没有平台上限，保守取值）。 */
        const val SILENT_BATCH_SIZE = 50
        private const val TAG = "CleanupPlanExecutor"
        private const val TAG_PREFIX = "cleanup:"
        fun tagFor(planId: String): String = TAG_PREFIX + planId
    }
}
