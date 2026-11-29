package com.mamba.picme.features.gallery.cleanup

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.R
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.domain.cleanup.DedupCoverage
import com.mamba.picme.features.gallery.dedup.OrganizeHubCard
import com.mamba.picme.features.gallery.dedup.cleanupCategoryLabelRes
import com.mamba.picme.features.gallery.dedup.formatBytes
import com.mamba.picme.features.gallery.dedup.organizeCaptionStyle
import com.mamba.picme.features.gallery.organize.OrganizeHubTokens
import com.mamba.picme.features.gallery.organize.organizeSecondaryText

/** 摘要卡大数字字阶（与整理首页 Hero 同源）。 */
private val RECLAIM_NUMBER_SIZE = 36.sp

/** 摘要卡内部行距。 */
private val SUMMARY_LINE_GAP = 4.dp

/** 卡片内文字按钮（「去开启」/ D5 横幅动作）的点击区圆角。 */
private val ACTION_CORNER = 8.dp

/** 卡片内文字按钮的点击区内边距。 */
private val ACTION_PADDING = 4.dp

/** 静默提示行内图标与文字的间距。 */
private val HINT_ROW_GAP = 8.dp

/** 静默提示行内图标尺寸。 */
private val HINT_ICON_SIZE = 16.dp

/** D5 重复照片分析横幅的两个动作（界面层只转发；单独下发，不撑大 [CleanupPlanActions] 的构造参数）。 */
internal class CleanupPlanDedupActions(
    /** 「开始分析」：触发后台去重分析。 */
    val onStartAnalysis: () -> Unit,
    /** 「更新方案」：原地重建这份草稿。 */
    val onRefreshPlan: () -> Unit,
)

/** 方案页的全部用户动作（界面层只转发，不自行起任何清理）。 */
internal class CleanupPlanActions(
    val onToggleMember: (String) -> Unit,
    val onToggleGroup: (CleanupPlanGroup, Boolean) -> Unit,
    /** 节级（同类目 × 同来源）整体选中 / 取消。 */
    val onToggleBucket: (CleanupPlanBucket, Boolean) -> Unit,
    val onApprove: () -> Unit,
    val onDiscard: () -> Unit,
    val onCancel: () -> Unit,
    val onRetry: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onNavigateBack: () -> Unit,
)

/**
 * 方案详情审批页入口（唯一批准闸门的界面）：收集 plan / task / 静默可用性，映射为 [CleanupPlanUiState]。
 * 「批准清理」防双击：首次点击后置 [approveRequested]，忽略后续点击并禁用按钮——第二次 approve() 会被
 * 协调器以 NOT_DRAFT 拒绝，弹出的提示会盖在正在执行的清理上。批准被拒（有事件）或离开草稿态时复位。
 *
 * [planId] 只做路由自述：ViewModel 已按 planId 建好，这里不再取数（保留入参与方案一致，宿主按路由参数传入）。
 */
@Suppress("UnusedParameter") // planId 见 KDoc：路由自述，取数由 ViewModel 自己的 planId 负责
@Composable
fun CleanupPlanRoute(
    planId: String,
    viewModel: CleanupPlanViewModel,
    onNavigateBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val plan by viewModel.plan.collectAsState()
    val loaded by viewModel.loaded.collectAsState()
    val task by viewModel.task.collectAsState()
    val silentAvailable by viewModel.silentTrashAvailable.collectAsState()
    val dedupCoverage by viewModel.dedupCoverage.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var approveRequested by remember { mutableStateOf(false) }
    val messages = CleanupPlanMessages(
        busy = stringResource(R.string.cleanup_plan_busy),
        nothingSelected = stringResource(R.string.cleanup_plan_nothing_selected),
        unsupported = stringResource(R.string.org_trash_unsupported),
        notFound = stringResource(R.string.cleanup_plan_not_found),
        notDraft = stringResource(R.string.cleanup_plan_not_found),
        expired = stringResource(R.string.cleanup_plan_expired),
        actionFailed = stringResource(R.string.cleanup_plan_action_failed),
    )
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            // 被拒 = 方案仍是草稿，允许再点；成功时没有任何事件，approveRequested 保持到离开草稿态
            approveRequested = false
            snackbarHostState.showSnackbar(messages.text(event))
        }
    }
    val current = plan
    if (current == null) {
        CleanupPlanMissingScreen(loaded = loaded, snackbarHostState = snackbarHostState, onNavigateBack = onNavigateBack)
        return
    }
    // 离开草稿态（批准成功、执行完成…）后复位，之后若再回到草稿（执行器被占退回草稿）按钮可用
    LaunchedEffect(current.status) {
        if (current.status != CleanupPlanStatus.DRAFT) approveRequested = false
    }
    val uiState = remember(current, task, silentAvailable, dedupCoverage) {
        CleanupPlanUiMapper.map(
            plan = current,
            task = task,
            silentAvailable = silentAvailable,
            supported = true,
            partialFailures = task.partialFailureCount(),
            // 还没算出来（null）按新鲜处理 = 不显示横幅；算出来后 remember 失效重映射
            dedupCoverage = dedupCoverage ?: DedupCoverage.Fresh,
        )
    }
    CleanupPlanScreen(
        plan = current,
        uiState = uiState,
        approveRequested = approveRequested,
        snackbarHostState = snackbarHostState,
        actions = CleanupPlanActions(
            onToggleMember = viewModel::toggleMember,
            onToggleGroup = { group, selected -> viewModel.toggleGroup(group, selected) },
            onToggleBucket = { bucket, selected -> viewModel.toggleBucket(bucket, selected) },
            onApprove = {
                if (!approveRequested) {
                    approveRequested = true
                    viewModel.approve()
                }
            },
            onDiscard = viewModel::discard,
            onCancel = viewModel::cancel,
            onRetry = viewModel::retry,
            onOpenSettings = onOpenSettings,
            onNavigateBack = onNavigateBack,
        ),
        dedupActions = CleanupPlanDedupActions(
            onStartAnalysis = viewModel::startDedupAnalysis,
            onRefreshPlan = viewModel::refreshPlan,
        ),
    )
}

/**
 * 标题：整份方案 =「AI 清理方案」；只含某一类的方案（首页点建议行进来）= 类目名——
 * 一眼看出这一页的「批准清理」只清理这一类。
 */
@Composable
private fun planTitle(plan: CleanupPlan): String =
    plan.scopeCategory?.let { category -> stringResource(cleanupCategoryLabelRes(category)) }
        ?: stringResource(R.string.cleanup_plan_title)

/** 顶栏（返回 + 标题）：与整理中心其它二级页同款。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CleanupPlanTopBar(title: String, onNavigateBack: () -> Unit) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton(onClick = onNavigateBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                )
            }
        },
    )
}

/** 方案行还没到（首帧前）转圈；发过首帧仍是 null（行不存在）显示居中提示。两种情况顶栏返回键都可用。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CleanupPlanMissingScreen(
    loaded: Boolean,
    snackbarHostState: SnackbarHostState,
    onNavigateBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            CleanupPlanTopBar(title = stringResource(R.string.cleanup_plan_title), onNavigateBack = onNavigateBack)
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            if (loaded) {
                Text(
                    text = stringResource(R.string.cleanup_plan_not_found),
                    style = MaterialTheme.typography.bodyMedium,
                    color = organizeSecondaryText(),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(OrganizeHubTokens.cardPadding),
                )
            } else {
                CircularProgressIndicator()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CleanupPlanScreen(
    plan: CleanupPlan,
    uiState: CleanupPlanUiState,
    approveRequested: Boolean,
    snackbarHostState: SnackbarHostState,
    actions: CleanupPlanActions,
    /** D5 横幅的动作（横幅是草稿态才有的一行，单独下发）。 */
    dedupActions: CleanupPlanDedupActions,
) {
    Scaffold(
        topBar = { CleanupPlanTopBar(title = planTitle(plan), onNavigateBack = actions.onNavigateBack) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            // 系统导航栏透明悬浮：底栏自己避让（同 OrganizeCategoryScreen / OrganizeSourceScreen 先例）。
            // 真机：不避让时最后一个按钮（「放弃方案」/「完成」）压在导航手势区下面，点不准
            Box(modifier = Modifier.navigationBarsPadding()) {
                CleanupPlanBottomBar(
                    bar = uiState.bottomBar,
                    approveDisabled = approveRequested,
                    actions = actions,
                )
            }
        },
    ) { padding ->
        val editable = uiState.status == CleanupPlanStatus.DRAFT
        val buckets = remember(plan) { CleanupPlanBucketUi.bucketsOf(plan) }
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(OrganizeHubTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(OrganizeHubTokens.sectionGap),
        ) {
            item { CleanupPlanSummaryCard(uiState = uiState, onOpenSettings = actions.onOpenSettings) }
            // D5 横幅：摘要卡与分组列表之间的独立 item，随内容滚动；只在草稿态且有提示时存在
            uiState.dedupBanner?.let { banner ->
                item { CleanupPlanDedupBannerCard(banner = banner, actions = dedupActions) }
            }
            // 按节渲染（同类目 × 同来源）。真机教训：重复照片每个重复簇一组，直接平铺分组时上百组的列表 key
            // 撞成同一个（IllegalArgumentException: Key "EXACT_DUP" was already used）当场崩——节天然唯一，key 仍带序号兜底
            itemsIndexed(
                buckets,
                key = { index, bucket -> "${bucket.category.name}#${bucket.sourceApp?.name.orEmpty()}#$index" },
            ) { _, bucket ->
                CleanupPlanBucketSection(
                    bucket = bucket,
                    selected = plan.selectedUris,
                    editable = editable,
                    onToggleMember = actions.onToggleMember,
                    onToggleGroup = actions.onToggleGroup,
                    onToggleBucket = actions.onToggleBucket,
                )
            }
        }
    }
}

/** 摘要卡：标签 → 大数字 → 勾选摘要；受保护计数 > 0 加一行；静默不可用（草稿）加提示 + 「去开启」。 */
@Composable
internal fun CleanupPlanSummaryCard(uiState: CleanupPlanUiState, onOpenSettings: () -> Unit) {
    OrganizeHubCard(contentPadding = OrganizeHubTokens.cardPadding) {
        Column(verticalArrangement = Arrangement.spacedBy(SUMMARY_LINE_GAP)) {
            if (uiState.discarded) {
                // 被放弃的草稿：没有待执行的清理，不能再写「已勾选 N 项 · 移入回收站」（真机复核发现）
                Text(
                    text = stringResource(R.string.cleanup_plan_discarded_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = organizeSecondaryText(),
                )
            } else {
                CleanupPlanSummaryNumbers(uiState = uiState, done = uiState.bottomBar as? CleanupPlanBottomBar.Done)
            }
            if (!uiState.discarded && uiState.protectedCount > 0) {
                Text(
                    text = stringResource(R.string.cleanup_plan_protected_note, uiState.protectedCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = organizeSecondaryText(),
                )
            }
            if (uiState.showSilentHint) {
                CleanupPlanSilentHintRow(onOpenSettings = onOpenSettings)
            }
        }
    }
}

/** 摘要卡的数字段：完成态先给「清理完成」标题 → 标签 → 大数字 → 勾选摘要（完成态换成已释放 / 已回收）。 */
@Composable
private fun CleanupPlanSummaryNumbers(uiState: CleanupPlanUiState, done: CleanupPlanBottomBar.Done?) {
    Column(verticalArrangement = Arrangement.spacedBy(SUMMARY_LINE_GAP)) {
        if (done != null) {
            Text(
                text = stringResource(R.string.cleanup_plan_done_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            )
        }
        Text(
            text = stringResource(R.string.cleanup_plan_reclaim_label),
            style = organizeCaptionStyle(),
            color = organizeSecondaryText(),
        )
        Text(
            text = formatBytes(done?.freedBytes ?: uiState.reclaimBytes),
            style = MaterialTheme.typography.headlineMedium.copy(
                fontSize = RECLAIM_NUMBER_SIZE,
                fontWeight = FontWeight.Bold,
            ),
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = if (done != null) {
                stringResource(R.string.cleanup_plan_done_sub, formatBytes(done.freedBytes), done.trashedCount)
            } else {
                stringResource(R.string.cleanup_plan_summary, uiState.selectedCount)
            },
            style = MaterialTheme.typography.bodySmall,
            color = organizeSecondaryText(),
        )
    }
}

/** 静默回收提示行：图标 + 说明 + 右侧「去开启」。 */
@Composable
private fun CleanupPlanSilentHintRow(onOpenSettings: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HINT_ROW_GAP),
    ) {
        Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = null,
            tint = organizeSecondaryText(),
            modifier = Modifier.size(HINT_ICON_SIZE),
        )
        Text(
            text = stringResource(R.string.cleanup_plan_silent_hint),
            style = MaterialTheme.typography.bodySmall,
            color = organizeSecondaryText(),
            modifier = Modifier.weight(1f),
        )
        CleanupPlanTextAction(textRes = R.string.cleanup_plan_silent_action, onClick = onOpenSettings)
    }
}

/** 卡片右侧的 primary 色文字按钮（摘要卡「去开启」与 D5 横幅的动作共用）。 */
@Composable
private fun CleanupPlanTextAction(textRes: Int, onClick: () -> Unit) {
    Text(
        text = stringResource(textRes),
        style = organizeCaptionStyle(),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .clip(RoundedCornerShape(ACTION_CORNER))
            .clickable(onClick = onClick)
            .padding(ACTION_PADDING),
    )
}

/** D5 横幅文案：分析中 / 过旧 / 有新结果各一句。 */
private val CleanupPlanDedupBanner.textRes: Int
    get() = when (this) {
        CleanupPlanDedupBanner.ANALYZING -> R.string.cleanup_plan_dedup_analyzing
        CleanupPlanDedupBanner.STALE -> R.string.cleanup_plan_dedup_stale
        CleanupPlanDedupBanner.UPDATABLE -> R.string.cleanup_plan_dedup_updated
    }

/**
 * 重复照片分析横幅（D5）：与摘要卡同一套卡片。分析中只说明；结果过旧 / 有新结果在右侧给文字按钮——
 * 「开始分析」触发后台去重分析，「更新方案」原地重建这份草稿。
 */
@Composable
private fun CleanupPlanDedupBannerCard(banner: CleanupPlanDedupBanner, actions: CleanupPlanDedupActions) {
    OrganizeHubCard(contentPadding = OrganizeHubTokens.cardPadding) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(HINT_ROW_GAP),
        ) {
            Text(
                text = stringResource(banner.textRes),
                style = MaterialTheme.typography.bodySmall,
                color = organizeSecondaryText(),
                modifier = Modifier.weight(1f),
            )
            when (banner) {
                CleanupPlanDedupBanner.ANALYZING -> Unit // 分析中：只说明，没有动作
                CleanupPlanDedupBanner.STALE -> {
                    CleanupPlanTextAction(textRes = R.string.cleanup_plan_dedup_start, onClick = actions.onStartAnalysis)
                }
                CleanupPlanDedupBanner.UPDATABLE -> {
                    CleanupPlanTextAction(textRes = R.string.cleanup_plan_dedup_update, onClick = actions.onRefreshPlan)
                }
            }
        }
    }
}
