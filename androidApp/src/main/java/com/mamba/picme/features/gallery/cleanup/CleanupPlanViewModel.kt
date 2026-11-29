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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 方案页一次性提示（批准被拒的原因 / 操作失败），界面映射为 snackbar 文案。 */
enum class CleanupPlanEvent { BUSY, NOTHING_SELECTED, UNSUPPORTED, NOT_FOUND, NOT_DRAFT, FAILED }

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

    /** 串行化勾选编辑：两次快速点击都要读到仓库最新行，不能各自拿旧快照整份覆盖。 */
    private val selectionMutex = Mutex()

    val plan: StateFlow<CleanupPlan?> = coordinator.observePlan(planId)
        .stateIn(scope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT_MS), null)

    /**
     * 方案流是否已发过首帧。[plan] 的初值就是 null（行不存在也是 null），界面靠它区分「还在加载」与「方案不存在」。
     */
    val loaded: StateFlow<Boolean> = plan
        .map { true }
        .stateIn(scope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT_MS), false)

    /** 本方案对应的用户任务（任务中心同一条），用于读实时进度。 */
    val task: StateFlow<UserTask?> = registry.tasks
        .map { tasks -> tasks.firstOrNull { task -> task.id == CleanupExecuteTaskAdapter.taskIdFor(planId) } }
        .stateIn(scope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT_MS), null)

    val silentTrashAvailable: StateFlow<Boolean> = flow { emit(coordinator.silentTrashAvailable()) }
        .stateIn(scope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT_MS), true)

    /**
     * 重复照片分析相对本方案的状态（方案页横幅）；方案未读到或已不是草稿时无意义，界面自行忽略。
     * 方案每次重发（改勾选 / 原地重建）都换成新方案的覆盖流，上一份的订阅随之取消。
     */
    val dedupCoverage: StateFlow<DedupCoverage?> = plan
        .filterNotNull()
        .flatMapLatest { current -> refresher.observeCoverage(current) }
        .stateIn(scope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT_MS), null)

    fun toggleMember(uri: String) = saveSelection { plan -> CleanupPlanOps.toggleMember(plan, uri) }

    fun toggleGroup(group: CleanupPlanGroup, selected: Boolean) =
        saveSelection { plan -> CleanupPlanOps.setGroupSelected(plan, group, selected) }

    /** 节级勾选：节内每个分组整体选中 / 取消，一次变换、一次落库（keeper 与用户保留项照旧不可选）。 */
    internal fun toggleBucket(bucket: CleanupPlanBucket, selected: Boolean) = saveSelection { plan ->
        bucket.groups.fold(plan) { acc, group -> CleanupPlanOps.setGroupSelected(acc, group, selected) }
    }

    /**
     * 批准排在已排队的勾选写入之后（[selectionMutex] 公平 / FIFO）：用户取消勾选后立刻点「批准清理」，
     * 协调器必须读到取消之后的勾选集——否则批准先落上，那笔迟到的勾选写入会因「行已不是草稿」被丢弃，
     * 用户刚取消勾选的照片照样被回收（删除红线）。
     */
    @Suppress("TooGenericExceptionCaught") // 删除路径兜底：协调器读方案失败只发失败事件，不得漏到 viewModelScope 炸掉应用
    fun approve() {
        scope.launch {
            try {
                val result = selectionMutex.withLock { coordinator.approve(planId) }
                if (result is CleanupApproveResult.Rejected) _events.send(result.reason.toEvent())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Logger.e(TAG, "approve failed plan=$planId", error)
                _events.send(CleanupPlanEvent.FAILED)
            }
        }
    }

    fun discard() {
        scope.launch { coordinator.discard(planId) }
    }

    fun cancel() {
        coordinator.cancel(planId)
    }

    fun retry() {
        scope.launch { coordinator.retry(planId) }
    }

    /** 横幅「开始分析」：结果过旧且没在跑时触发后台去重分析（已在跑 / 已新鲜时钩子自己不触发）。 */
    fun startDedupAnalysis() {
        scope.launch { refresher.ensureAnalysis() }
    }

    /**
     * 横幅「更新方案」：分析有了新结果，原地重建这份草稿（同一个 id，勾选改动带过去）。
     * 重建要读全量媒体行，可能出错：失败只发失败事件让界面提示重试，不得漏到 viewModelScope 炸掉应用——同 [approve]。
     */
    @Suppress("TooGenericExceptionCaught") // 重建路径兜底：协调器读媒体库 / 落库失败只发失败事件
    fun refreshPlan() {
        scope.launch {
            val current = plan.value ?: return@launch
            try {
                coordinator.rebuild(current)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Logger.e(TAG, "refresh plan failed plan=$planId", error)
                _events.send(CleanupPlanEvent.FAILED)
            }
        }
    }

    /**
     * 勾选编辑串行执行，并在互斥区里从仓库重读最新行：`plan.value` 是 Room 回填的 StateFlow，
     * 两次快速点击若都读同一旧快照，第一次的改动会被第二次整份覆盖。变换返回同一实例（不可勾选的成员）时不写。
     */
    private fun saveSelection(transform: (CleanupPlan) -> CleanupPlan) {
        scope.launch {
            selectionMutex.withLock {
                val current = coordinator.latestPlan(planId) ?: return@withLock
                val next = transform(current)
                if (next !== current) coordinator.saveSelection(next)
            }
        }
    }

    private fun CleanupRejectReason.toEvent(): CleanupPlanEvent = when (this) {
        CleanupRejectReason.NOT_FOUND -> CleanupPlanEvent.NOT_FOUND
        CleanupRejectReason.NOT_DRAFT -> CleanupPlanEvent.NOT_DRAFT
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
