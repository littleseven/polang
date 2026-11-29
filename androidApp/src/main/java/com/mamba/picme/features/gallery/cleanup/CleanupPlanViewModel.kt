package com.mamba.picme.features.gallery.cleanup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mamba.picme.core.common.Logger
import com.mamba.picme.domain.cleanup.CleanupApproveResult
import com.mamba.picme.domain.cleanup.CleanupDedupRefresher
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanCoordinator
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanOps
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.domain.cleanup.CleanupRejectReason
import com.mamba.picme.domain.cleanup.DedupCoverage
import com.mamba.picme.domain.usertask.CleanupExecuteTaskAdapter
import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskRegistry
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 方案页一次性提示（批准被拒的原因 / 操作失败），界面映射为 snackbar 文案。 */
enum class CleanupPlanEvent { BUSY, NOTHING_SELECTED, UNSUPPORTED, NOT_FOUND, NOT_DRAFT, EXPIRED, FAILED }

/** 方案详情审批页的 ViewModel：只做协调器转发与流投影，状态机在 [CleanupPlanCoordinator]。 */
@OptIn(ExperimentalCoroutinesApi::class)
class CleanupPlanViewModel(
    private val planId: String,
    private val coordinator: CleanupPlanCoordinator,
    registry: UserTaskRegistry,
    /** D5：重复照片分析相对本方案的状态（横幅）与「开始分析」钩子。 */
    private val refresher: CleanupDedupRefresher,
    coroutineScope: CoroutineScope? = null,
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope
    private val _events = Channel<CleanupPlanEvent>(Channel.BUFFERED)
    val events: Flow<CleanupPlanEvent> = _events.receiveAsFlow()

    /** 方案流是否已发出首帧（见 [loaded]）；只在方案流真正发帧（含读失败降级为 null 的那一帧）时置 true。 */
    private val _loaded = MutableStateFlow(false)

    /**
     * 方案流读失败（Room 查询抛异常）降级为 null：界面显示既有的「方案不存在或已被替换」，而不是让异常
     * 炸掉收集协程。取消异常照常上抛。
     * 每次发帧顺带置 [loaded] 并做自动补记（[closeOutIfExhausted]），只起协程、不挂起收集。
     */
    val plan: StateFlow<CleanupPlan?> = coordinator.observePlan(planId)
        .onEach { current ->
            _loaded.value = true
            closeOutIfExhausted(current)
        }
        .catch { error ->
            if (error is CancellationException) throw error
            Logger.e(TAG, "observe plan failed plan=$planId", error)
            _loaded.value = true
            emit(null)
        }
        .stateIn(scope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT_MS), null)

    /**
     * 方案流是否已发过首帧。[plan] 的初值就是 null（行不存在也是 null），界面靠它区分「还在加载」与「方案不存在」。
     * 初值 false，方案流发出第一帧（含读失败降级为 null 的那一帧）之后才为 true——不能用 `plan.map { true }`：
     * [plan] 是 StateFlow，一有订阅者就读到初值 null，那样首帧还没到 loaded 就是 true 了。
     */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    /** 本方案对应的用户任务（任务中心同一条），用于读实时进度。 */
    val task: StateFlow<UserTask?> = registry.tasks
        .map { tasks -> tasks.firstOrNull { task -> task.id == CleanupExecuteTaskAdapter.taskIdFor(planId) } }
        .stateIn(scope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT_MS), null)

    /** 静默回收可用性探测失败按「可用」处理（只是「去开启」提示，不影响批准闸门）。 */
    val silentTrashAvailable: StateFlow<Boolean> = flow { emit(coordinator.silentTrashAvailable()) }
        .catch { error ->
            if (error is CancellationException) throw error
            Logger.e(TAG, "silent trash probe failed plan=$planId", error)
            emit(true)
        }
        .stateIn(scope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT_MS), true)

    /**
     * 重复照片分析相对本方案的状态（方案页横幅）；方案未读到或已不是草稿时无意义，界面自行忽略。
     * 方案每次重发（改勾选 / 原地重建）都换成新方案的覆盖流，上一份的订阅随之取消。
     */
    val dedupCoverage: StateFlow<DedupCoverage?> = plan
        .filterNotNull()
        .flatMapLatest { current -> refresher.observeCoverage(current) }
        .stateIn(scope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT_MS), null)

    fun toggleMember(uri: String) = editSelection { plan -> CleanupPlanOps.toggleMember(plan, uri) }

    fun toggleGroup(group: CleanupPlanGroup, selected: Boolean) =
        editSelection { plan -> CleanupPlanOps.setGroupSelected(plan, group, selected) }

    /** 节级勾选：节内每个分组整体选中 / 取消，一次变换、一次落库（keeper 与用户保留项照旧不可选）。 */
    internal fun toggleBucket(bucket: CleanupPlanBucket, selected: Boolean) = editSelection { plan ->
        bucket.groups.fold(plan) { acc, group -> CleanupPlanOps.setGroupSelected(acc, group, selected) }
    }

    /**
     * 批准：把页面此刻显示的方案作为 `seen` 带上——用户点「批准清理」时看到的那份。等锁期间方案若被原地重建，
     * 并进来的新候选他没看过，协调器只执行 seen 的成员；页面流还是旧快照时（Room 重发未到）同理。
     */
    fun approve() = launchReportingFailure("approve") {
        val result = coordinator.approve(planId, seen = plan.value)
        if (result is CleanupApproveResult.Rejected) _events.send(result.reason.toEvent())
    }

    fun discard() = launchReportingFailure("discard") { coordinator.discard(planId) }

    fun cancel() {
        coordinator.cancel(planId)
    }

    fun retry() = launchReportingFailure("retry") { coordinator.retry(planId) }

    /** 横幅「开始分析」：结果过旧且没在跑时触发后台去重分析（已在跑 / 已新鲜时钩子自己不触发）。 */
    fun startDedupAnalysis() = launchReportingFailure("startDedupAnalysis") { refresher.ensureAnalysis() }

    /** 横幅「更新方案」：分析有了新结果，原地重建这份草稿（同一个 id，勾选改动带过去）。 */
    fun refreshPlan() = launchReportingFailure("refreshPlan") {
        val current = plan.value ?: return@launchReportingFailure
        coordinator.rebuild(current)
    }

    /**
     * 勾选编辑：在协调器的串行区里从仓库重读最新行 → 变换 → 落库（`plan.value` 是 Room 回填的 StateFlow，
     * 两次快速点击若都读同一旧快照，第一次的改动会被第二次整份覆盖）。变换返回同一实例（不可勾选的成员）时不写。
     */
    private fun editSelection(transform: (CleanupPlan) -> CleanupPlan) =
        launchReportingFailure("edit") { coordinator.editDraft(planId, transform) }

    /**
     * 本次页面生命周期里是否已经起过自动补记（[closeOutIfExhausted]）：只起一次。补记自己会把行写成 EXECUTING
     * （方案流因此再发帧）；补记失败时（如保护信号持续读不出来）行仍是「可续跑 + 没有剩余」——不设这个标记，
     * 每次发帧都会再补一次，成了「写一行 → 再失败」的死循环。执行器正忙（别的清理在跑）时同理，重开页面会再试。
     */
    private var closeOutStarted = false

    /**
     * 自动补记完成：被停止 / 被中断、但清单里的照片其实都已回收的方案（可续跑、未 COMPLETED、没有剩余项）——
     * 页面没有「继续清理剩余项」可点（`CleanupPlanUiMapper` 的 `canRetry` 要求有剩余项），不补就一直停在「已停止」、
     * 也没有战报。交给 [CleanupPlanCoordinator.retry]：执行器对空清单直接补成 COMPLETED 并发战报；行变成 COMPLETED 后
     * 方案流再发帧也不再触发。只起协程，不挂起方案流的收集；每次页面生命周期只起一次（[closeOutStarted]）。
     */
    private fun closeOutIfExhausted(current: CleanupPlan?) {
        if (current == null || current.status == CleanupPlanStatus.COMPLETED) return
        if (closeOutStarted) return
        if (!CleanupPlanOps.isResumable(current) || CleanupPlanOps.remainingUris(current).isNotEmpty()) return
        closeOutStarted = true
        launchReportingFailure("close out") { coordinator.retry(current.id) }
    }

    /**
     * 把一次协调器调用挂到页面作用域上：取消异常照常上抛，其它异常记日志并转成 [CleanupPlanEvent.FAILED]
     * （界面提示重试），绝不让它漏到 viewModelScope 炸掉应用。
     *
     * 串行化不在这里：改勾选、批准、重建都走协调器里的同一把锁（公平 / FIFO），批准因此排在已排队的勾选写入之后——
     * 用户取消勾选后立刻点「批准清理」，协调器必须读到取消之后的勾选集；否则批准先落上，那笔迟到的勾选写入
     * 会因「行已不是草稿」被丢弃，用户刚取消勾选的照片照样被回收（删除红线）。
     */
    @Suppress("TooGenericExceptionCaught") // 删除路径兜底：协调器读方案失败只发失败事件，不得漏到 viewModelScope 炸掉应用
    private fun launchReportingFailure(operation: String, block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Logger.e(TAG, "$operation failed plan=$planId", error)
                _events.send(CleanupPlanEvent.FAILED)
            }
        }
    }

    private fun CleanupRejectReason.toEvent(): CleanupPlanEvent = when (this) {
        CleanupRejectReason.NOT_FOUND -> CleanupPlanEvent.NOT_FOUND
        CleanupRejectReason.NOT_DRAFT -> CleanupPlanEvent.NOT_DRAFT
        CleanupRejectReason.EXPIRED -> CleanupPlanEvent.EXPIRED
        CleanupRejectReason.NOTHING_SELECTED -> CleanupPlanEvent.NOTHING_SELECTED
        CleanupRejectReason.UNSUPPORTED -> CleanupPlanEvent.UNSUPPORTED
        CleanupRejectReason.BUSY -> CleanupPlanEvent.BUSY
    }

    private companion object {
        /** WhileSubscribed 停留时长：页面重建（旋转）不掉订阅、不重读。 */
        const val SUBSCRIBE_TIMEOUT_MS = 5_000L
        private const val TAG = "CleanupPlan"
    }
}
