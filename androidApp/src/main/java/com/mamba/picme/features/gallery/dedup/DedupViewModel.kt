package com.mamba.picme.features.gallery.dedup

import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mamba.picme.core.common.Logger
import com.mamba.picme.domain.cleanup.CleanupProtectionSource
import com.mamba.picme.domain.repository.OrganizeRepository
import com.mamba.picme.domain.dedup.DedupGroup
import com.mamba.picme.domain.dedup.DedupLevel
import com.mamba.picme.domain.dedup.DedupScanConfig
import com.mamba.picme.domain.dedup.DedupScanProgress
import com.mamba.picme.domain.dedup.DedupScanSession
import com.mamba.picme.domain.dedup.DedupScanState
import com.mamba.picme.domain.dedup.DedupTrashManager
import com.mamba.picme.domain.dedup.KeepPolicy
import com.mamba.picme.domain.dedup.KeepPolicyEngine
import com.mamba.picme.domain.organize.CleanupSuggestions
import com.mamba.picme.domain.organize.OrganizeBoard
import com.mamba.picme.domain.organize.OrganizeCategorizer
import com.mamba.picme.domain.organize.OrganizeHubProjections
import com.mamba.picme.domain.organize.OrganizeItem
import com.mamba.picme.domain.organize.StorageStory
import com.mamba.picme.domain.repository.UserSettingsRepository
import com.mamba.picme.domain.swipe.SwipeMonth
import com.mamba.picme.domain.swipe.SwipeMonths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 去重 2.0 页面状态机（Agent First：sealed 枚举全部合法状态，无布尔组合）。
 *
 * Config → Scanning（渐进式 GroupFound）→ Results →（系统授权）→ Cleaned →（undo/done）→ Config。
 * 字节格式化在 UI 层，VM 只产出原始数值。
 */
sealed interface DedupUiState {
    data class Config(val config: DedupScanConfig = DedupScanConfig()) : DedupUiState

    data class Scanning(
        val phase: DedupLevel,
        val phaseIndex: Int,
        val phaseCount: Int,
        val scanned: Int,
        val total: Int,
        val paused: Boolean,
        val foundGroups: List<DedupGroup>,
    ) : DedupUiState

    data class Results(
        val groups: List<DedupGroup>,
        val selectedTab: DedupLevel,
        val policy: KeepPolicy,
    ) : DedupUiState

    data class Cleaned(
        val deletedCount: Int,
        val reclaimedBytes: Long,
        val trashedUris: List<String>,
        /** 按类型细分删除后未被清理的组（其他 Tab/未预选组），「继续整理」回 Results 用。 */
        val remainingGroups: List<DedupGroup> = emptyList(),
    ) : DedupUiState
}

/** 待 UI 发起的系统授权请求（回收站删除/恢复同款：uris + IntentSender）。 */
data class PendingTrash(
    val uris: List<String>,
    val intentSender: IntentSender,
    /** 非空 = 组详情「保留所选·删除其余」发起的逐组删除（确认后留在 Results 原地刷新）；null = 结果页底部 CTA 的按 Tab 批量删除（确认后进 Cleaned 完成页）。 */
    val groupId: String? = null,
)

/**
 * 整理首页 hub 一次 items 发射的全部产出：看板、存储叙事、清理建议、滑动整理封面兜底、按月回顾月份
 * 共享同一份 items 快照（不二次聚类；Task 7 合并派生，整理首页 v3 增后三项），hub 只订阅
 * [DedupViewModel.organizeHub] 这一条流。
 * 值上还随带这一次计算所用的清单与钟点（[items] / [computedAt]）：只供 AI 清理方案复用清单，
 * 不参与相等比较。注意去抖会把「投影没变的重算」挡掉、值上的钟点不走——方案生成看的「最近一次计算」
 * 记在 [DedupViewModel.hubComputation]（每次计算都刷新），不读这里的钟点。
 */
data class OrganizeHubData(
    val board: OrganizeBoard,
    /** 存储空间叙事（「空间去哪了」卡）；null = hub 未加载，不渲染空间卡。 */
    val story: StorageStory?,
    /** 清理建议（Hero 主数字与建议列表同源）；null = 未加载，UI 回退 CleanupSuggestions.EMPTY。 */
    val suggestions: CleanupSuggestions?,
    /** 「滑动整理」瓷贴封面的兜底 = 最新一张非截图照片（[OrganizeHubProjections.newestPhotoUri]；低质量类目预览优先，见 organizeTilesOf）。 */
    val quickTidyCover: String?,
    /** 按月回顾可用月份（新→旧，与建队同口径只统计非视频）；空 = 无可回顾月份（不出「按月回顾」瓷贴）。 */
    val swipeMonths: List<SwipeMonth>,
    /** 这一次 hub 计算所用的媒体清单快照（AI 清理方案生成复用它，省掉一次 mergeRows）。 */
    val items: List<OrganizeItem> = emptyList(),
    /** hub 计算开始的时刻（毫秒）；0 = 还没算过（EMPTY）。 */
    val computedAt: Long = 0L,
) {
    /**
     * 相等只看五个投影（board / story / suggestions / quickTidyCover / swipeMonths），[items] 与 [computedAt] 不参与：
     * hub 下游靠 `distinctUntilChanged()` 的相等比较把「结果没变」的重算挡掉（防抖重组），而每次重算的钟点都不同、
     * 媒体库任何写都会换一份 items——它们若参与相等比较，防抖就失效了（后台打标每隔几秒写一行都会重组整个首页）。
     */
    override fun equals(other: Any?): Boolean = other is OrganizeHubData && other.projections() == projections()

    override fun hashCode(): Int = projections().hashCode()

    private fun projections(): List<Any?> = listOf(board, story, suggestions, quickTidyCover, swipeMonths)

    companion object {
        /** stateIn 初值 / 投影失败降级值（hub 未加载态）：Hero、清理建议、瓷贴不渲染防 0 假数据；索引带与最近区块不依赖本值。 */
        val EMPTY = OrganizeHubData(
            board = OrganizeBoard(categories = emptyList(), heroReclaimBytes = 0L, heroReviewCount = 0),
            story = null,
            suggestions = null,
            quickTidyCover = null,
            swipeMonths = emptyList(),
        )
    }
}

/** hub 一次计算所用的媒体清单与钟点（[DedupViewModel.hubComputation] 的值）。 */
internal data class HubComputation(val items: List<OrganizeItem>, val computedAt: Long)

class DedupViewModel(
    /** 扫描会话（服务所有）：VM 只观察进度并转发控制命令，不再自驱扫描。 */
    private val session: DedupScanSession,
    private val trashManager: DedupTrashManager,
    /** 整理中心 hub（Config 态）类目统计数据源。 */
    private val organizeRepository: OrganizeRepository,
    /** 上次预分析落点（organizePreAnalysisRanAtMsFlow，hub 新鲜度行）。 */
    private val settingsRepository: UserSettingsRepository,
    /** API < 30 无回收站授权接口，由 UI 层注入旧删除流回调兜底。 */
    private val legacyDeleter: ((List<String>) -> Unit)? = null,
    /** 测试注入作用域（避开 Dispatchers.Main）；生产为 null → viewModelScope。 */
    coroutineScope: CoroutineScope? = null,
    /** 清理建议 / AI 清理方案的保护信号（M2）；默认空源，旧测试与旧调用方零改动。 */
    private val protectionSource: CleanupProtectionSource = CleanupProtectionSource.NONE,
    /**
     * 去重结果里用户改过的保留项（[DedupGroup.userOverride]）的出口（保护信号镜像，Agent 清理 M2）：
     * 每次变化推一次，初值空集。生产由容器接 AppContainer.dedupUserKeptUris，
     * 供拿不到本 VM 的无界面调用方（对话路径 prepare_cleanup_plan）读；默认丢弃，旧调用方零改动。
     */
    private val userKeptUrisSink: (Set<String>) -> Unit = {},
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow<DedupUiState>(DedupUiState.Config())

    /** 本次扫描是不是用户在本页点「开始扫描」发起的；后台触发的（预分析 / AI 清理 D5）不接管页面。 */
    private var scanStartedHere = false

    /** 后台扫描完成后先收着的结果：等用户点去重入口（[showBackgroundResults]）时再看。 */
    private var backgroundResults: DedupUiState.Results? = null
    val uiState: StateFlow<DedupUiState> = _uiState.asStateFlow()

    /**
     * hub 最近一次计算所用的媒体清单与钟点。与 [organizeHub] 的当前值分开记：那条流靠 `distinctUntilChanged()`
     * 去抖，投影没变的重算不换值（值上的 computedAt 也就不走）——而 AI 清理方案复用清单要的是
     * 「最近一次真算过」的钟点。真机 2026-11-29：只看值上的钟点时，在首页停留超过保鲜期后，
     * 方案生成总是回退自己读全量媒体库（慢 2 s，还多几十 MB 临时垃圾、和首页的大查询抢数据库连接）。
     */
    private val _hubComputation = MutableStateFlow<HubComputation?>(null)
    internal val hubComputation: StateFlow<HubComputation?> = _hubComputation.asStateFlow()

    /**
     * hub 上游是否在跑（有订阅者、或最后一个订阅者离开还没到 [HUB_STOP_TIMEOUT_MS]）。在跑 = 清单是活的：
     * 媒体库任何写都会触发重算。主分页 5 页常驻组合（`beyondViewportPageCount = 4`），所以进程在它就基本一直在跑。
     */
    private val _hubUpstreamAlive = MutableStateFlow(false)
    internal val hubUpstreamAlive: StateFlow<Boolean> = _hubUpstreamAlive.asStateFlow()

    /**
     * 整理首页 hub 数据流（Config 态由 UI 订阅）：一次 [OrganizeRepository.observeItems] 发射派生全部产出
     * （hub 看板 + 存储叙事 + 清理建议 + 滑动整理封面 + 按月回顾月份共享一次 O(n²) 聚类）。
     * 双上游：媒体库 items × 保护信号（[protectionSource]，Agent 清理 M2）——任一变化都用最新的另一路重算，
     * 清理建议行与 AI 清理方案吃同一份保护信号（Hero 数字与方案对账）。
     * 订阅只有上述两路（Room `media_assets` + `face_embeddings`/`persons`，以及 KEEP 历史 DataStore）：
     * 媒体库任何写都会触发 observeItems 重算（后台打标扫描每隔几秒写一行），月份列表不再另起订阅。
     * 投影抛错时降级为 [OrganizeHubData.EMPTY]（记日志）而非崩溃整个 hub，
     * 取消异常照常上抛。
     */
    val organizeHub: StateFlow<OrganizeHubData> = combine(
        organizeRepository.observeItems(),
        protectionSource.observeProtections(),
    ) { items, protections ->
        val now = System.currentTimeMillis()
        // 每次计算都记一笔（在去抖之前）：方案复用清单要的是「最近一次真算过」的钟点
        _hubComputation.value = HubComputation(items = items, computedAt = now)
        val board = OrganizeCategorizer.board(items, now)
        OrganizeHubData(
            board = board,
            story = StorageStory.of(items, board, now),
            suggestions = CleanupSuggestions.of(items, now, protections),
            quickTidyCover = OrganizeHubProjections.newestPhotoUri(items),
            swipeMonths = SwipeMonths.availableMonths(items),
            items = items,
            computedAt = now,
        )
    }
        // 媒体库任何写都会触发 observeItems 重算，相同结果不下发（防抖重组）；判等只比五个投影，
        // 随值携带的 items / computedAt 不参与（见 OrganizeHubData.equals），否则每次重算的钟点都不同、防抖失效
        .distinctUntilChanged()
        .catch { error ->
            if (error is CancellationException) throw error
            Logger.w(ORGANIZE_TAG, "organize hub projection failed", error)
            emit(OrganizeHubData.EMPTY)
        }
        .flowOn(ioDispatcher)
        // 上游起停各记一笔（在共享协程里跑，恰好是「有没有订阅者 / 还在不在保留期」）：方案复用清单据此判清单是不是活的
        .onStart { _hubUpstreamAlive.value = true }
        .onCompletion { _hubUpstreamAlive.value = false }
        .stateIn(scope, SharingStarted.WhileSubscribed(HUB_STOP_TIMEOUT_MS), OrganizeHubData.EMPTY)

    /**
     * hub 看板切片：类目卡聚合 + Hero 口径，管线单一事实来源。由 [organizeHub] 派生（不再另起上游订阅），
     * 供「全部类目」页（OrganizeCategoriesScreen）单独订阅。
     */
    val organizeBoard: StateFlow<OrganizeBoard> = organizeHub
        .map { hub -> hub.board }
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), OrganizeHubData.EMPTY.board)

    /** 上次后台预分析落点（0 = 从未），「空间去哪了」卡新鲜度行数据源（DataStore 流，非 Room 订阅）。 */
    val preAnalysisRanAt: StateFlow<Long> = settingsRepository.organizePreAnalysisRanAtMsFlow
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), 0L)

    /**
     * 「让 AI 整理」入口是否显示：开关开 且 设备支持系统回收站（API 30+，同 [trashManager.isSupported]）。
     * 关 = 回滚闸（整理首页不渲染主按钮与「方案详情」，行点击回到旧去向）；平台不支持时恒 false。
     */
    val aiCleanupEnabled: StateFlow<Boolean> = settingsRepository.organizeAiCleanupEnabledFlow
        .map { enabled -> enabled && trashManager.isSupported }
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), false)

    init {
        // 去重保留项镜像（保护信号）：Results 态里用户改过的保留项一变就推给 sink（容器镜像给无界面调用方）
        _uiState
            .map { state -> userKeptUrisOf(state) }
            .distinctUntilChanged()
            .onEach { kept -> userKeptUrisSink(kept) }
            .launchIn(scope)

        // 整理中心 v2：后台分批补算模糊/曝光分（缺分即 LOW 覆盖，hub 引导态承接；补算回写经 Room Flow 自动刷新）
        scope.launch(ioDispatcher) {
            runCatching {
                // 跨批累计永久失败行（解码失败/云端占位符），下一批排除——否则失败行永久占据
                // 批次头部，后续待补算行静默停摆（written=0 即退出的旧逻辑）
                val failedUris = LinkedHashSet<String>()
                var batch = organizeRepository.backfillQualitySignals(excludeUris = failedUris)
                failedUris += batch.failedUris
                var batches = 1
                // 循环条件按 attempted（排除已知失败后仍有待算行）：全败批次不再提前退出；
                // BACKFILL_MAX_BATCHES 兜底防永久失败行反复入批放大为死循环（200/批 × 1000 = 20 万张覆盖）
                while (batch.attempted > 0 && batches < BACKFILL_MAX_BATCHES) {
                    batch = organizeRepository.backfillQualitySignals(excludeUris = failedUris)
                    batches++
                    failedUris += batch.failedUris
                    // 排除集容量封顶：只保留最近 500 个失败 uri（超出则最早逐出，
                    // 被逐出行下轮可能重试一次后再次入集，不会死循环——attempted 终为 0）
                    while (failedUris.size > BACKFILL_FAILED_URIS_CAP) {
                        failedUris.remove(failedUris.first())
                    }
                }
                if (failedUris.isNotEmpty() || batch.attempted > 0) {
                    // 循环结束仍有未补算残留：失败行 blurScore 恒 null 不进 LOW_QUALITY_PHOTOS，
                    // 或命中批次上限仍有积压——如实上报，真机排查看此日志
                    Logger.w(
                        ORGANIZE_TAG,
                        "backfill residual: ${failedUris.size} rows failed decode (skipped, " +
                            "blurScore stays null); lastBatch attempted=${batch.attempted} " +
                            "written=${batch.written}, batches=$batches"
                    )
                }
            }.onFailure { error -> Logger.w(TAG, "backfill quality signals failed", error) }
        }

        // 扫描会话观察：服务端会话进度驱动 uiState 迁移（Scanning/Results/Config）
        scope.launch {
            session.progress.collect { progress -> onSessionProgress(progress) }
        }
    }

    /** VM 级保留策略（Config/Results 共用）：Config 规则行与规则弹层改它；进入 Results 时带入 state.policy。 */
    private val _policy = MutableStateFlow(KeepPolicy.BEST_QUALITY)
    val policy: StateFlow<KeepPolicy> = _policy.asStateFlow()

    private val _pendingTrash = MutableStateFlow<PendingTrash?>(null)
    val pendingTrash: StateFlow<PendingTrash?> = _pendingTrash.asStateFlow()

    private val _pendingRestore = MutableStateFlow<PendingTrash?>(null)
    val pendingRestore: StateFlow<PendingTrash?> = _pendingRestore.asStateFlow()

    /** 一次性 UI 事件槽位（PendingTrash 同款模式）：回收站部分拒绝时置位，UI 弹 snackbar 后调 [consumePartialTrashNotice]。 */
    private val _partialTrashNotice = MutableStateFlow(false)
    val partialTrashNotice: StateFlow<Boolean> = _partialTrashNotice.asStateFlow()

    fun consumePartialTrashNotice() {
        _partialTrashNotice.value = false
    }

    // ---------- 扫描生命周期（转发 + 观察，执行归服务会话） ----------

    /**
     * 用户在本页点「开始扫描」。用户自己的扫描优先于后台扫完暂存的那份：暂存结果作废（它可能比这一份旧、
     * 里面的照片可能已经被这次扫描的结果回收掉），之后走去重入口不再把它端出来。
     */
    fun startScan(config: DedupScanConfig) {
        if (_uiState.value is DedupUiState.Scanning) return // 防重入；会话侧亦有活跃态守卫
        scanStartedHere = true
        backgroundResults = null
        session.startScan(config)
        // 后台扫描正在进行时用户点了开始：会话侧按活跃态守卫忽略重入，这里按当前进度立刻接管页面
        //（否则要等下一次进度跳动才从首页切成扫描态）
        val current = session.progress.value
        if (current != null && (current.state == DedupScanState.RUNNING || current.state == DedupScanState.PAUSED)) {
            onSessionProgress(current)
        }
    }

    /**
     * 去重入口点击：有后台扫完、用户还没看过的结果就直接看结果（返回 true），否则返回 false 交给调用方开配置弹层。
     * 后台触发的扫描（充电预分析 / AI 清理 D5）不接管整理首页——真机 2026-11-29：AI 清理在后台起了去重分析，
     * 几秒后整理首页被换成去重结果页，「让 AI 整理」「方案详情」入口随之消失，而结果页只有删除一个出口。
     */
    fun showBackgroundResults(): Boolean {
        if (_uiState.value !is DedupUiState.Config) return false
        val results = backgroundResults ?: return false
        backgroundResults = null
        _uiState.value = results
        return true
    }

    fun pauseScan() {
        if (_uiState.value !is DedupUiState.Scanning) return
        session.pauseScan()
    }

    fun resumeScan() {
        session.resumeScan()
    }

    fun cancelScan() {
        if (_uiState.value !is DedupUiState.Scanning) return
        session.cancelScan()
    }

    /** 会话进度 → uiState：活跃态映射 Scanning；COMPLETED 落 Results（沿用 Done 分支的排序/选 Tab 逻辑）；CANCELLED/null 退 Config。 */
    private fun onSessionProgress(progress: DedupScanProgress?) {
        when (progress?.state) {
            DedupScanState.RUNNING, DedupScanState.PAUSED -> if (scanStartedHere) {
                _uiState.value = DedupUiState.Scanning(
                    phase = progress.phase,
                    phaseIndex = progress.phaseIndex,
                    phaseCount = progress.phaseCount,
                    scanned = progress.scanned,
                    total = progress.total,
                    paused = progress.state == DedupScanState.PAUSED,
                    foundGroups = progress.foundGroups,
                )
            }
            DedupScanState.COMPLETED -> {
                // 扫描器按 BEST_QUALITY 建组；完成时按当前保留规则重算默认勾选
                //（resortGroup 天然跳过 userOverride，扫描态不会产生 override）
                val groups = progress.resultGroups.orEmpty().map { group -> resortGroup(group, _policy.value) }
                val firstTab = DedupLevel.entries.firstOrNull { level ->
                    groups.any { group -> group.level == level }
                } ?: DedupLevel.EXACT
                val results = DedupUiState.Results(
                    groups = groups,
                    selectedTab = firstTab,
                    policy = _policy.value,
                )
                // 用户在本页发起的扫描：完成后落到结果页；后台触发的：结果先收着，不接管页面
                if (scanStartedHere) _uiState.value = results else backgroundResults = results
                scanStartedHere = false
            }
            DedupScanState.CANCELLED, null -> {
                if (_uiState.value is DedupUiState.Scanning) _uiState.value = DedupUiState.Config()
                if (progress == null || progress.state == DedupScanState.CANCELLED) scanStartedHere = false
            }
        }
    }

    // ---------- 结果操作 ----------

    /** 仅 Results 态生效（扫描屏只展示不改选，Scanning 态调用忽略，避免 Done 覆盖丢失 override）。 */
    fun setKeep(groupId: String, uri: String) {
        val state = _uiState.value as? DedupUiState.Results ?: return
        _uiState.value =
            state.copy(groups = state.groups.map { group -> withKeep(group, groupId, uri) })
    }

    private fun withKeep(group: DedupGroup, groupId: String, uri: String): DedupGroup {
        if (group.id != groupId || group.members.none { member -> member.uri == uri }) return group
        return group.copy(keepUri = uri, userOverride = true)
    }

    /** 去重结果页里用户手动改过的保留项（`DedupGroup.userOverride`）；生成方案时并进保护信号。 */
    fun currentUserKeptUris(): Set<String> = userKeptUrisOf(_uiState.value)

    /** [DedupUiState.Results] 里 userOverride 组的 keepUri；其它态为空。[currentUserKeptUris] 与 init 里的 sink 推送共用。 */
    private fun userKeptUrisOf(state: DedupUiState): Set<String> = (state as? DedupUiState.Results)
        ?.groups
        .orEmpty()
        .filter { group -> group.userOverride }
        .mapTo(mutableSetOf()) { group -> group.keepUri }

    /** Config/Results 均生效：先更新 VM 级策略；Results 态同时对 !userOverride 组重算默认保留。 */
    fun applyPolicy(policy: KeepPolicy) {
        _policy.value = policy
        val state = _uiState.value as? DedupUiState.Results ?: return
        _uiState.value = state.copy(
            policy = policy,
            groups = state.groups.map { group -> resortGroup(group, policy) },
        )
    }

    /**
     * 仅当前 Tab 内 autoPreselected 的组清 userOverride 并按当前 policy 重算（按类型细分：
     * 全选只作用于 selectedTab；SCENE 组本就不预选，天然不受影响）；未预选组保留原状不勾选。
     */
    fun smartSelectAll() {
        val state = _uiState.value as? DedupUiState.Results ?: return
        _uiState.value = state.copy(
            groups = state.groups.map { group ->
                if (!group.autoPreselected || group.level != state.selectedTab) {
                    group
                } else {
                    resortGroup(group.copy(userOverride = false), state.policy)
                }
            },
        )
    }

    private fun resortGroup(group: DedupGroup, policy: KeepPolicy): DedupGroup {
        if (group.userOverride) return group
        val sorted = KeepPolicyEngine.recommend(policy, group.members)
        return group.copy(members = sorted, keepUri = sorted.first().uri)
    }

    fun selectTab(level: DedupLevel) {
        val state = _uiState.value as? DedupUiState.Results ?: return
        _uiState.value = state.copy(selectedTab = level)
    }

    fun getGroup(id: String): DedupGroup? = when (val state = _uiState.value) {
        is DedupUiState.Results -> state.groups.firstOrNull { group -> group.id == id }
        is DedupUiState.Scanning -> state.foundGroups.firstOrNull { group -> group.id == id }
        else -> null
    }

    // ---------- 删除 / 撤销 ----------

    /**
     * 批量删除候选聚合（spec §4/§10.5 安全约束）：SCENE 相似场景组不参与批量删除，
     * 需逐组人工确认；未预选组（VISUAL 截图/文档）仅在用户改选（userOverride）后参与。
     * 统一口径收口在 [DedupGroup.batchEligible]，VM 删除流与结果页底部 CTA 共用。
     */
    fun batchDeleteUris(groups: List<DedupGroup>): List<String> =
        groups
            .filter { group -> group.batchEligible }
            .flatMap { group -> group.deleteUris }
            .distinct()

    /** [batchDeleteUris] 对应的可释放字节数（同一 uri 跨组只计一次）。 */
    fun batchReclaimBytes(groups: List<DedupGroup>, uris: List<String>): Long =
        groups
            .filter { group -> group.batchEligible }
            .flatMap { group -> group.members }
            .filter { member -> member.uri in uris }
            .distinctBy { member -> member.uri }
            .sumOf { member -> member.sizeBytes }

    /**
     * 当前 Tab 的批量删除候选 uri（按类型细分处理：仅 selectedTab 级别内的 batchEligible
     * 组参与）。结果页底部 CTA 与 [deleteSelected] 删除流共用此口径。
     */
    fun tabBatchUris(state: DedupUiState.Results): List<String> =
        batchDeleteUris(state.groups.filter { group -> group.level == state.selectedTab })

    /**
     * 删除当前 Tab 的批量候选（见 [tabBatchUris]）。API 30+ 发回收站
     * 授权（[pendingTrash]，UI 启动 IntentSender 后回调 [onTrashResult]）；API < 30
     * 走 [legacyDeleter] 旧删除流，状态保持 Results 由旧流自行管理。
     */
    fun deleteSelected() {
        val state = _uiState.value as? DedupUiState.Results ?: return
        val uris = tabBatchUris(state)
        if (uris.isEmpty()) return
        Logger.d(TAG, "deleteSelected: ${uris.size} uris")
        if (trashManager.isSupported) {
            // buildTrashIntent 是 MediaStore IPC：移出主线程并兜底异常，失败保持 Results 态
            scope.launch {
                val sender = withContext(ioDispatcher) {
                    runCatching { trashManager.buildTrashIntent(uris) }
                        .onFailure { error -> Logger.w(TAG, "buildTrashIntent failed", error) }
                        .getOrNull()
                }
                // IPC 窗口内选择集可能已变（setKeep 改选/切 Tab/双击）：复查仍为 Results、
                // 无在途授权且当前 Tab 选择集一致才发授权，避免弹窗覆盖 stale uris
                val current = _uiState.value as? DedupUiState.Results
                if (
                    sender != null &&
                    current != null &&
                    _pendingTrash.value == null &&
                    tabBatchUris(current) == uris
                ) {
                    _pendingTrash.value = PendingTrash(uris, sender)
                }
            }
        } else {
            legacyDeleter?.invoke(uris)
        }
    }

    /**
     * 组详情页「保留所选 · 删除其余 N 张」：逐组立即删除（spec §4 逐组确认语义，L3 场景相似
     * 的唯一删除通路）。与 [deleteSelected] 共用回收站授权流，但 [PendingTrash.groupId]
     * 标记为逐组删除——确认后留在 Results 原地刷新（该组消失/跨级重叠组瘦身），不进完成页。
     * deleteUris 为空（未预选且未改选）时 no-op，按钮仅承担「确认本组选择」。
     */
    fun deleteGroup(groupId: String) {
        val state = _uiState.value as? DedupUiState.Results ?: return
        val group = state.groups.firstOrNull { item -> item.id == groupId } ?: return
        val uris = group.deleteUris
        if (uris.isEmpty()) return
        Logger.d(TAG, "deleteGroup: $groupId, ${uris.size} uris")
        if (trashManager.isSupported) {
            scope.launch {
                val sender = withContext(ioDispatcher) {
                    runCatching { trashManager.buildTrashIntent(uris) }
                        .onFailure { error -> Logger.w(TAG, "buildTrashIntent failed", error) }
                        .getOrNull()
                }
                // IPC 窗口内组可能已改选：复查仍为 Results、无在途授权且该组选择集一致才发授权
                val current = (_uiState.value as? DedupUiState.Results)
                    ?.groups?.firstOrNull { item -> item.id == groupId }
                if (
                    sender != null &&
                    current != null &&
                    _pendingTrash.value == null &&
                    current.deleteUris == uris
                ) {
                    _pendingTrash.value = PendingTrash(uris, sender, groupId)
                }
            }
        } else {
            legacyDeleter?.invoke(uris)
        }
    }

    /**
     * 回收站授权结果。拒绝 → 整批留在 Results 不动；确认 → 复查仍存在的 uri（部分拒绝
     * V1 简化：有残留则整批不动，并置位 [partialTrashNotice] 提示用户）。
     * 批量（groupId=null）→ 全部消失才统计进 Cleaned；逐组（groupId 非空）→ 留在 Results
     * 原地刷新（授权弹窗下详情页已收起，用户期望回到结果页看到该组消失）。
     */
    fun onTrashResult(ok: Boolean) {
        val pending = _pendingTrash.value ?: return
        _pendingTrash.value = null
        if (!ok) return
        val state = _uiState.value as? DedupUiState.Results ?: return
        scope.launch {
            val remaining = withContext(ioDispatcher) { trashManager.queryExisting(pending.uris) }
            if (remaining.isNotEmpty()) {
                Logger.d(TAG, "trash partially confirmed, ${remaining.size} uris remain, keep Results intact")
                _partialTrashNotice.value = true
                return@launch
            }
            val deleted = pending.uris.toSet()
            val remainingGroups = computeRemainingGroups(state, deleted)
            if (pending.groupId != null) {
                // 逐组删除：原地刷新 Results，保留当前 Tab 与保留策略
                _uiState.value = state.copy(groups = remainingGroups)
            } else {
                _uiState.value = DedupUiState.Cleaned(
                    deletedCount = deleted.size,
                    reclaimedBytes = batchReclaimBytes(state.groups, pending.uris),
                    trashedUris = pending.uris,
                    remainingGroups = remainingGroups,
                )
            }
        }
    }

    /**
     * 删除后存活组计算（批量/逐组共用）：本次删干净的组（batchEligible 且 deleteUris 全部
     * 入回收站）移出结果；跨级重叠组先把已删成员从快照剔除：keepUri 被删的按当前 policy
     * 重算保留项（手动改选的对象已消失，override 一并失效），存活成员不足 2 的组不再成组，
     * 杜绝「快照回灌 Results 后把某组最后一张也送进回收站」。
     */
    private fun computeRemainingGroups(
        state: DedupUiState.Results,
        deleted: Set<String>,
    ): List<DedupGroup> =
        state.groups.mapNotNull { group ->
            if (
                group.batchEligible &&
                group.deleteUris.isNotEmpty() &&
                group.deleteUris.all { uri -> uri in deleted }
            ) {
                null
            } else {
                val alive = group.members.filter { member -> member.uri !in deleted }
                when {
                    alive.size < 2 -> null
                    group.keepUri in deleted -> {
                        val sorted = KeepPolicyEngine.recommend(state.policy, alive)
                        group.copy(members = sorted, keepUri = sorted.first().uri, userOverride = false)
                    }
                    else -> if (alive.size == group.members.size) group else group.copy(members = alive)
                }
            }
        }

    /** Cleaned 状态下发起恢复授权（[pendingRestore]，UI 回调 [onRestoreResult]）。 */
    fun undoTrash() {
        val state = _uiState.value as? DedupUiState.Cleaned ?: return
        if (state.trashedUris.isEmpty() || !trashManager.isSupported) return
        _pendingRestore.value = PendingTrash(state.trashedUris, trashManager.buildRestoreIntent(state.trashedUris))
    }

    fun onRestoreResult(ok: Boolean) {
        if (_pendingRestore.value == null) return
        _pendingRestore.value = null
        if (ok) _uiState.value = DedupUiState.Config()
    }

    /** Cleaned → Results（「继续整理」）：带剩余组回去，切到还有组的第一个 Tab。 */
    fun continueWithRemaining() {
        val state = _uiState.value as? DedupUiState.Cleaned ?: return
        if (state.remainingGroups.isEmpty()) return
        val firstTab = DedupLevel.entries.firstOrNull { level ->
            state.remainingGroups.any { group -> group.level == level }
        } ?: DedupLevel.EXACT
        _uiState.value = DedupUiState.Results(
            groups = state.remainingGroups,
            selectedTab = firstTab,
            policy = _policy.value,
        )
    }

    /** Cleaned → Config（「完成」按钮）。 */
    fun resetToConfig() {
        if (_uiState.value is DedupUiState.Cleaned) _uiState.value = DedupUiState.Config()
    }

    // 会话归服务所有：VM 销毁不触碰扫描生命周期（转后台/关页扫描继续，onDestroy 清 sessionProgress 兜底）

    private companion object {
        const val TAG = "Dedup"

        /** 整理中心补算日志标签（与 OrganizeRepositoryImpl 一致，便于真机按 organize 域过滤）。 */
        const val ORGANIZE_TAG = "PoLang:Organize"

        /** init 质量分补算循环批次上限：200/批 × 1000 = 20 万张覆盖，防御永久失败行死循环。 */
        const val BACKFILL_MAX_BATCHES = 1000

        /** 永久失败行排除集容量：只保留最近 500 个失败 uri（防无界增长；逐出行重试一次后仍败再入集）。 */
        const val BACKFILL_FAILED_URIS_CAP = 500
    }
}

/** hub 媒体清单快照的保鲜期：首页算完清单超过这么久就当它已旧（媒体库大概率已变），调用方回退自己加载。 */
internal const val HUB_SNAPSHOT_MAX_AGE_MS: Long = 2L * 60 * 1000

/**
 * 离开整理首页后 hub 订阅再保留多久（毫秒）。原来 5 s：从方案页 / 聊天页回到首页就要把全量媒体行重算一遍
 * （真机 2.5~6 s，期间占着数据库连接，刚生成的清理方案要排队等它——单行写入实测等了 2.6~3.1 s）。
 * 真机 2026-11-29 实测：进方案页通常不到一分钟就回来，保留一分钟基本消除这次重算；超过一分钟没回来才停订阅。
 */
internal const val HUB_STOP_TIMEOUT_MS: Long = 60_000L

/**
 * hub 最近一次计算用的媒体清单；超过 [HUB_SNAPSHOT_MAX_AGE_MS] 或还没算过返回 null（调用方回退自己加载）。
 * 用它生成方案 = 方案与首页 Hero 数字同源（同一份清单、同一份分组），也省掉一次全量 mergeRows
 * （observeItems 与 loadItems 走同一条 mergeRows 管线）。写成本文件内的顶层扩展而不是成员：
 * [DedupViewModel] 的函数数早已超出 detekt 的类上限（基线里的 TooManyFunctions），不再往类里加。
 */
internal fun DedupViewModel.hubItemsSnapshot(now: Long = System.currentTimeMillis()): List<OrganizeItem>? {
    val last = hubComputation.value ?: return null
    // 订阅活着 = 清单是活的：媒体库任何写都会触发重算，不看钟点。真机 2026-11-29：主分页 5 页常驻组合
    //（beyondViewportPageCount = 4），hub 只在启动时算一次——按钟点判「旧」会让之后的方案生成总是回退自己
    // 读全量媒体库。上游停了（离开主分页超过 [HUB_STOP_TIMEOUT_MS]）才按钟点判过期。
    val live = hubUpstreamAlive.value
    if (!live && now - last.computedAt > HUB_SNAPSHOT_MAX_AGE_MS) return null
    return last.items.takeIf { list -> list.isNotEmpty() }
}
