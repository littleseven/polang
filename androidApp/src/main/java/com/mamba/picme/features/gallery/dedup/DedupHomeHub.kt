package com.mamba.picme.features.gallery.dedup

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.mamba.picme.R
import com.mamba.picme.core.designsystem.AppShapes
import com.mamba.picme.domain.dedup.DedupLevel
import com.mamba.picme.domain.dedup.DedupScanConfig
import com.mamba.picme.domain.dedup.KeepPolicy
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.organize.CleanupSuggestions
import com.mamba.picme.domain.organize.CategoryBoard
import com.mamba.picme.domain.organize.OrganizeBoard
import com.mamba.picme.domain.organize.OrganizeCategory
import com.mamba.picme.domain.organize.OrganizeHubProjections
import com.mamba.picme.domain.organize.OrganizeTile
import com.mamba.picme.domain.organize.SignalCoverage
import com.mamba.picme.domain.organize.StorageStory
import com.mamba.picme.domain.routine.CleanupSchedule
import com.mamba.picme.domain.swipe.SwipeMonth
import com.mamba.picme.features.gallery.routine.CleanupRoutineEntry
import com.mamba.picme.features.gallery.organize.OrganizeHubTokens
import com.mamba.picme.features.gallery.organize.organizeCategoryIcon
import com.mamba.picme.features.gallery.organize.organizeCategoryLabelRes
import kotlinx.coroutines.launch

/**
 * 整理中心 hub（主页面 Pager 页 1「整理」Tab 的 Config 态）。
 * 首页自上而下 =
 * Hero（可安全清理）→ 清理建议列表 → 索引就绪度状态带 → 自己整理封面瓷贴 → 空间去哪了 → 最近 → 隐私 caption。
 * 区块实现分散在同包 DedupHub*.kt；本文件只做组装（DedupHubContent）并保留随类目卡下移到
 * 「全部类目」页继续复用的类目卡 / 去重配置组件。
 * 「重复与相似照片」不在首页内联展开：点击瓷贴或清理建议的重复行弹出底部弹层
 * （DedupOptionsSheet），展开后是去重 Config 三件套（尺度勾选 + 保留规则 + 开始扫描）。
 */

/**
 * 整理首页：
 * Hero（可安全清理）→ 清理建议列表 → 索引就绪度状态带 → 自己整理瓷贴 → 空间去哪了 → 最近 → 隐私脚注。
 * Hero 数字与清理建议同源（CleanupSuggestions），逐行对账。看板未加载（stateIn 初值）时
 * Hero / 清理建议 / 瓷贴不渲染（防 0 假数据）；索引带与最近不依赖看板，恒渲染。
 * [quickTidyCover] 为既有 hub 投影字段；滑动整理已提升为 Hero 并列按钮，不再生成对应瓷贴；
 * 月份封面 [SwipeMonth.coverUri] 仍用于按月回顾瓷贴；
 * 「按月回顾」瓷贴封面取 [swipeMonths] 中第一个真正有封面的月份（整月只有截图的月份无封面）。
 */
@Suppress("LongParameterList") // hub 出口回调集（同 DedupHomeRoute 先例），聚合收口代价高于参数拆包
@Composable
fun DedupHubContent(
    board: OrganizeBoard,
    suggestions: CleanupSuggestions,
    swipeMonths: List<SwipeMonth>,
    quickTidyCover: String?,
    storageStory: StorageStory?,
    preAnalysisRanAt: Long,
    onQuickTidy: () -> Unit,
    onOpenMonthReview: (Long) -> Unit,
    onOpenCategory: (OrganizeCategory) -> Unit,
    onOpenSource: (AppSource) -> Unit,
    onOpenScan: () -> Unit,
    onOpenAllCategories: () -> Unit,
    onOpenTaskCenter: () -> Unit,
    onOpenDedupSheet: () -> Unit,
    onAnalyzeNow: () -> Unit,
    /** AI 清理入口开启（开关开 且 平台支持）：显示 Hero 主按钮 +「方案详情 ›」；建议行点击进只含该类的方案页。 */
    aiCleanupEnabled: Boolean = false,
    /** 正在打开方案（openPlan 读全量媒体行 1–3 s）：主按钮转圈、方案详情忽略点击。 */
    aiCleanupOpening: Boolean = false,
    /** Hero 主按钮「让 AI 整理」出口。 */
    onStartAiCleanup: () -> Unit = {},
    /** 方案出口（入口开启时）：null = 整份方案（「方案详情 ›」）；非 null = 点建议行进只含这一类的方案页。 */
    onOpenPlan: (CleanupSuggestionKind?) -> Unit = { _ -> },
    routineSchedule: CleanupSchedule = CleanupSchedule(),
    onOpenRoutine: () -> Unit = {},
) {
    val boardLoaded = board.categories.isNotEmpty()
    var sourcesExpanded by rememberSaveable { mutableStateOf(false) }
    var showMonthPicker by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // 来源列表块的滚动请求：清理建议「聊天转存」行先写展开态，列表块要到下一帧重组才组合，
    // bringIntoView 内部等它挂上 requester 再滚（见 SourcesListScroll），不会滚到未挂载的 requester
    val sourcesScroll = remember { SourcesListScroll() }
    val tiles = rememberOrganizeTiles(board, boardLoaded, quickTidyCover, swipeMonths)
    // 两个 opener 以出口回调为 remember 键：回调实例不变则 opener 实例不变（强跳过下调用方的
    // lambda 实例稳定），父级重组不再换实例，瓷贴网格 / 建议列表不跟着重组。路由表见 DedupHubRouting.kt
    val openTarget = remember(onOpenDedupSheet, onOpenCategory) {
        suggestionTargetOpener(
            onOpenDedupSheet = onOpenDedupSheet,
            onOpenCategory = onOpenCategory,
            expandSources = {
                sourcesExpanded = true
                scope.launch { sourcesScroll.bringIntoView() }
            },
        )
    }
    val openTile = remember(onQuickTidy, onOpenDedupSheet, onOpenCategory, onOpenScan, onOpenAllCategories) {
        tileOpener(
            onQuickTidy = onQuickTidy,
            onOpenDedupSheet = onOpenDedupSheet,
            onOpenCategory = onOpenCategory,
            onOpenScan = onOpenScan,
            onOpenAllCategories = onOpenAllCategories,
        ) { showMonthPicker = true }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            // Config 态无 bottomBar（Scaffold Unit）：滚动内容自行让出底部虚拟导航栏
            .navigationBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(OrganizeHubTokens.sectionGap),
    ) {
        if (boardLoaded) {
            OrganizeHubHero(
                suggestions, showAiButton = aiCleanupEnabled && suggestions.totalBytes > 0L,
                onStartAiCleanup = onStartAiCleanup, aiCleanupOpening = aiCleanupOpening,
                onQuickTidy = onQuickTidy,
            )
            CleanupSuggestionsSection(
                suggestions, onOpenTarget = openTarget, showPlanLink = aiCleanupEnabled,
                onOpenPlan = onOpenPlan, aiCleanupOpening = aiCleanupOpening,
            )
        }
        CleanupRoutineEntry(schedule = routineSchedule, onOpenRoutine = onOpenRoutine)
        IndexReadinessStrip(onOpenScan = onOpenScan)
        if (tiles.isNotEmpty()) {
            OrganizeHubSectionHeader(
                title = stringResource(R.string.org_tools_title),
                actionLabel = stringResource(R.string.org_tools_all),
                onAction = onOpenAllCategories,
            )
            OrganizeTileGrid(tiles = tiles, onOpenTile = openTile)
        }
        storageStory?.let { story ->
            OrganizeStorageSection(
                story = story,
                preAnalysisRanAt = preAnalysisRanAt,
                sourcesExpanded = sourcesExpanded,
                onToggleSources = { sourcesExpanded = !sourcesExpanded },
                onOpenSource = onOpenSource,
                onAnalyzeNow = onAnalyzeNow,
                sourcesScroll = sourcesScroll,
            )
        }
        RecentOrganizeTasksSection(onOpenTaskCenter = onOpenTaskCenter)
        OrganizePrivacyNote()
    }
    if (showMonthPicker) {
        SwipeMonthPickerDialog(
            swipeMonths = swipeMonths,
            onPick = onOpenMonthReview,
            onDismiss = { showMonthPicker = false },
        )
    }
}

/**
 * 瓷贴清单只在输入变化时重算（父级重组不换实例）。月份封面取第一个真正有封面的月份——
 * 最新月份整月只有截图时 coverUri 为 null，不能直接取 first；hasMonths 仍按月份列表非空判定。
 * 看板未加载（[boardLoaded] = false）→ 空清单，瓷贴网格不渲染。
 */
@Composable
private fun rememberOrganizeTiles(
    board: OrganizeBoard,
    boardLoaded: Boolean,
    quickTidyCover: String?,
    swipeMonths: List<SwipeMonth>,
): List<OrganizeTile> = remember(board, quickTidyCover, swipeMonths) {
    if (!boardLoaded) return@remember emptyList()
    OrganizeHubProjections.organizeTilesOf(
        board = board,
        quickTidyCover = quickTidyCover,
        monthReviewCover = swipeMonths.firstOrNull { month -> month.coverUri != null }?.coverUri,
        hasMonths = swipeMonths.isNotEmpty(),
    )
}

/** 隐私脚注（原 hub 内联 caption，文案与样式零改动）。 */
@Composable
private fun OrganizePrivacyNote() {
    Text(
        text = stringResource(R.string.org_privacy_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 去重配置底部弹层：原 hub 可展开卡里的三件套（尺度 / 保留规则 / 开始扫描），内容零改动。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DedupOptionsSheet(
    config: DedupScanConfig,
    policy: KeepPolicy,
    onStartScan: (DedupScanConfig) -> Unit,
    onOpenKeepRules: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.org_cat_duplicates),
                style = MaterialTheme.typography.titleMedium,
            )
            DedupScanOptions(
                config = config,
                policy = policy,
                onStartScan = onStartScan,
                onOpenKeepRules = onOpenKeepRules,
            )
        }
    }
}

/**
 * 「重复与相似照片」单行卡（64dp 紧凑行）：图标块 + 标题/摘要 + chevron；点击展开/收起。
 * 摘要行同源 board 的 DUPLICATES 卡：已有扫描结果时显示真实统计，否则沿用「从未扫描」口径。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DedupCategoryCard(
    expanded: Boolean,
    onToggle: () -> Unit,
    board: CategoryBoard?,
) {
    Card(
        onClick = onToggle,
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.card,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OrgCategoryIconBlock(icon = organizeCategoryIcon(OrganizeCategory.DUPLICATES))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.org_cat_duplicates),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                // dedup 摘要：board 已有重复组统计时显示真实口径，否则沿用「从未扫描」
                Text(
                    text = if (board != null && board.totalCount > 0) {
                        stringResource(
                            R.string.org_cat_meta,
                            board.totalCount,
                            formatBytes(board.totalBytes)
                        )
                    } else {
                        stringResource(R.string.dedup_never_scanned)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = if (expanded) {
                    Icons.Rounded.KeyboardArrowDown
                } else {
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * 类目卡（竖向分行，治真机挤压折行）：卡内 Column 四行结构——
 * Row1 图标块 + 标题（weight 1f）+ chevron；Row2 meta 行（weight 1f）+ 右侧「可释放 X」；
 * Row3 置信度徽标行（● 高置信 / ○ 需确认 / N 受保护，FlowRow 按徽标粒度折行）；
 * Row4 4 缩略图条（独占一行，文字永不与缩略图竞争横向宽度）。
 * NEEDS_SCAN 引导态：底色降档（surfaceContainerLow）+「需先扫描」副行，点击跳 SCAN tab
 * （需扫描的类目不得静默消失）；不压整卡 alpha，标题/引导文案保持全不透明（WCAG AA 对比度）。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun OrganizeCategoryCard(
    card: CategoryBoard,
    onClick: () -> Unit,
) {
    val needsScan = card.coverage == SignalCoverage.NEEDS_SCAN
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.card,
        colors = CardDefaults.cardColors(
            containerColor = if (needsScan) {
                MaterialTheme.colorScheme.surfaceContainerLow
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Row1：图标块 + 标题（独占剩余宽度）+ chevron
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OrgCategoryIconBlock(icon = organizeCategoryIcon(card.category))
                Text(
                    text = stringResource(organizeCategoryLabelRes(card.category)),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (needsScan) {
                Text(
                    text = stringResource(R.string.org_needs_scan),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1
                )
            } else {
                // Row2：meta 行（weight 1f 保完整显示）+ 右侧「可释放 X」
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(
                            R.string.org_cat_meta,
                            card.totalCount,
                            formatBytes(card.totalBytes)
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (card.highBytes > 0) {
                        Text(
                            text = stringResource(R.string.org_cat_reclaim, formatBytes(card.highBytes)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                // Row3：置信度徽标行——高置信（primary 实心点）+ 需确认（空心点）+ 保护数。
                // FlowRow 按徽标粒度整体折行；每徽标 dot+文案为不可拆单元（softWrap=false 防逐字竖排）。
                if (card.highCount > 0 || card.reviewCount > 0 || card.protectedCount > 0) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (card.highCount > 0) {
                            OrgConfidenceBadge(
                                dot = OrgBadgeDot.FILLED,
                                text = stringResource(R.string.org_confidence_high, card.highCount),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (card.reviewCount > 0) {
                            OrgConfidenceBadge(
                                dot = OrgBadgeDot.OUTLINE,
                                text = stringResource(R.string.org_confidence_review, card.reviewCount),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (card.protectedCount > 0) {
                            OrgConfidenceBadge(
                                dot = OrgBadgeDot.NONE,
                                text = stringResource(R.string.org_protected_count, card.protectedCount),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                // Row4：缩略图条独占一行
                if (card.previewUris.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        card.previewUris.forEach { uri -> OrgPreviewThumb(uri = uri) }
                    }
                }
            }
        }
    }
}

/** 置信度徽标圆点三态：FILLED=高置信（primary 实心）、OUTLINE=待确认（描边空心）、NONE=无圆点（保护数纯文案）。 */
private enum class OrgBadgeDot { FILLED, OUTLINE, NONE }

/**
 * 置信度徽标单元：dot + 文案为不可拆整体（FlowRow 内按徽标粒度折行）；
 * 文案 maxLines=1 + softWrap=false，杜绝逐字竖排。dot=NONE 时无圆点（保护数纯文案）。
 */
@Composable
private fun OrgConfidenceBadge(dot: OrgBadgeDot, text: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        when (dot) {
            OrgBadgeDot.FILLED -> ConfidenceDot(filled = true)
            OrgBadgeDot.OUTLINE -> ConfidenceDot(filled = false)
            OrgBadgeDot.NONE -> Unit
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            softWrap = false
        )
    }
}

/** 置信度小圆点：filled=高置信（primary 实色），否则描边空心。 */
@Composable
private fun ConfidenceDot(filled: Boolean) {
    Box(
        modifier = Modifier
            .size(6.dp)
            .clip(CircleShape)
            .background(
                if (filled) MaterialTheme.colorScheme.primary else Color.Transparent
            )
            .border(1.dp, MaterialTheme.colorScheme.primary, CircleShape)
    )
}

/** 类目图标块：surfaceVariant 圆角方块 + Material Icon。 */
@Composable
private fun OrgCategoryIconBlock(icon: ImageVector) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
    }
}

/** 类目卡 44dp 预览缩略图（Coil 铁律：size(360) + crossfade(false) 防 recycled bitmap 崩溃）。 */
@Composable
private fun OrgPreviewThumb(uri: String) {
    AsyncImage(
        model = ImageRequest.Builder(LocalContext.current)
            .data(uri)
            .size(360)
            .crossfade(false)
            .build(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        placeholder = ColorPainter(MaterialTheme.colorScheme.surfaceVariant),
        error = ColorPainter(MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    )
}

// ---------- 重复卡展开态：原去重 Config 三件套（尺度勾选 + 保留规则 + 开始扫描） ----------

/** 原 DedupConfigContent 去 Hero/隐私 caption 后的扫描配置区，功能与文案零回归。 */
@Composable
internal fun DedupScanOptions(
    config: DedupScanConfig,
    policy: KeepPolicy,
    onStartScan: (DedupScanConfig) -> Unit,
    onOpenKeepRules: () -> Unit,
) {
    // Set<DedupLevel> 非 Bundle 可存类型，沿用原 Config 的 remember（进程重建回默认勾选）
    var selectedLevels by remember { mutableStateOf(config.levels) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(R.string.dedup_scale_section),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        DedupLevel.entries.forEach { level ->
            DedupLevelRow(
                level = level,
                selected = level in selectedLevels,
                onToggle = { checked ->
                    selectedLevels = if (checked) {
                        selectedLevels + level
                    } else {
                        selectedLevels - level
                    }
                }
            )
        }

        // 保留规则入口（打开规则弹层，当前值为 VM 级 policy）
        Card(
            onClick = onOpenKeepRules,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.dedup_keep_rule),
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = stringResource(keepPolicyLabelRes(policy)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Button(
            onClick = { onStartScan(config.copy(levels = selectedLevels)) },
            modifier = Modifier.fillMaxWidth(),
            enabled = selectedLevels.isNotEmpty()
        ) {
            Text(stringResource(R.string.dedup_start_scan))
        }
    }
}

/** 尺度勾选行（自原 DedupConfigContent 迁入，视觉/交互零改动）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DedupLevelRow(
    level: DedupLevel,
    selected: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Card(
        onClick = { onToggle(!selected) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = dedupLevelIcon(level),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(dedupLevelLabelRes(level)),
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = stringResource(dedupLevelDescRes(level)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Checkbox(checked = selected, onCheckedChange = onToggle)
        }
    }
}
