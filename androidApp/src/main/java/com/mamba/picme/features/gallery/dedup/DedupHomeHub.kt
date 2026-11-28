package com.mamba.picme.features.gallery.dedup

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.mamba.picme.R
import com.mamba.picme.core.common.FormatBytes
import com.mamba.picme.core.designsystem.AppShapes
import com.mamba.picme.core.designsystem.ChatBubbleTokens
import com.mamba.picme.domain.dedup.DedupLevel
import com.mamba.picme.domain.dedup.DedupScanConfig
import com.mamba.picme.domain.dedup.DedupScanState
import com.mamba.picme.domain.dedup.KeepPolicy
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CategoryBoard
import com.mamba.picme.domain.organize.OrganizeBoard
import com.mamba.picme.domain.organize.OrganizeCategory
import com.mamba.picme.domain.organize.SignalCoverage
import com.mamba.picme.domain.organize.SourceLedger
import com.mamba.picme.domain.organize.SourceTier
import com.mamba.picme.domain.organize.StorageStory
import com.mamba.picme.domain.organize.defaultTier
import com.mamba.picme.domain.swipe.SwipeMonth
import com.mamba.picme.domain.swipe.SwipeMonths
import com.mamba.picme.features.gallery.organize.appSourceIcon
import com.mamba.picme.features.gallery.organize.appSourceLabelRes
import com.mamba.picme.features.gallery.organize.organizeCategoryIcon
import com.mamba.picme.features.gallery.organize.organizeCategoryLabelRes
import com.mamba.picme.features.gallery.swipe.swipeMonthLabel
import com.mamba.picme.service.dedup.DedupScanService

/** 品牌渐变（青玉）：hub 大数字 / 主按钮同源（与 tagcontrol 设计稿同一口径）。 */
private val orgBrandGradient: Brush
    get() = Brush.linearGradient(
        listOf(ChatBubbleTokens.brandGradientStart, ChatBubbleTokens.brandGradientEnd)
    )

/**
 * 整理中心 hub（F1，Pager 页 1 的 Config 态）：Hero 可释放估算（HIGH 置信非保护去重并集）→
 * 「滑动整理」(Swipe to tidy) 主按钮 → 类目卡列表（board 恒 6 卡，按 highBytes 建议优先级降序）。
 * 「重复与相似照片」卡固定渲染为可展开入口（展开 = 原去重 Config：尺度勾选 + 保留规则 +
 * 开始扫描），原功能零回归；board 的 DUPLICATES 卡由该卡承接（meta 行同源），列表内不重复渲染。
 *
 * 渲染契约（Task 7 审查修正）：零命中且信号 READY 的类目不渲染；NEEDS_SCAN 渲染底色降档
 * 引导卡（surfaceContainerLow，不压整卡 alpha；点击经 onOpenScan 切 SCAN tab）；board.categories 为空 = 看板未加载（stateIn
 * 初值），此时 Hero 与类目卡不渲染，避免 0B 假数据。
 *
 * 布局结构自上而下：
 * Hero 卡 → 存储叙事区（Agent 清理 M1，story 未加载不渲染）→ 渐变主按钮 → Categories 分组标题 →
 * 重复卡（可展开）→ 类目卡 → 隐私 caption。
 */
@Composable
fun DedupHubContent(
    config: DedupScanConfig,
    policy: KeepPolicy,
    board: OrganizeBoard,
    swipeMonths: List<SwipeMonth>,
    storageStory: StorageStory?,
    preAnalysisRanAt: Long,
    onQuickTidy: () -> Unit,
    onOpenMonthReview: (Long) -> Unit,
    onOpenCategory: (OrganizeCategory) -> Unit,
    /** hub 来源账行点击（Task 7.5：organize_source/{source} 路由进来源详情页）。 */
    onOpenSource: (AppSource) -> Unit = {},
    onOpenScan: () -> Unit,
    onStartScan: (DedupScanConfig) -> Unit,
    onOpenKeepRules: () -> Unit,
    onAnalyzeNow: () -> Unit,
) {
    var dedupExpanded by rememberSaveable { mutableStateOf(false) }
    // 看板未加载（stateIn 初值空列表）：Hero 与类目卡不渲染，防 0B 假 Hero
    val boardLoaded = board.categories.isNotEmpty()
    val duplicatesCard = board.categories.firstOrNull { card ->
        card.category == OrganizeCategory.DUPLICATES
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            // Config 态无 bottomBar（Scaffold Unit）：滚动内容自行让出底部虚拟导航栏
            .navigationBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (boardLoaded) {
            OrgHeroCard(board = board)
        }

        // 存储叙事区（Agent 清理 M1）：boardLoaded 同款守卫，null = stateIn 初值未加载不渲染
        if (storageStory != null) {
            StorageStorySection(
                story = storageStory,
                preAnalysisRanAt = preAnalysisRanAt,
                onOpenCategory = onOpenCategory,
                onOpenSource = onOpenSource,
                onAnalyzeNow = onAnalyzeNow,
            )
        }

        // 「滑动整理」(Swipe to tidy) 渐变主按钮（F2 已点亮：onQuickTidy 经 MainPagerHost 接 swipe_review 路由）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(orgBrandGradient)
                .clickable(onClick = onQuickTidy),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.org_quick_tidy),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
        }

        // 「按月回顾」入口（P0-3）：有可用月份才渲染；选中经 onOpenMonthReview 带月份进滑动整理
        if (swipeMonths.isNotEmpty()) {
            SwipeMonthReviewEntry(
                swipeMonths = swipeMonths,
                onOpenMonthReview = onOpenMonthReview,
            )
        }

        Text(
            text = stringResource(R.string.org_categories),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // 「重复与相似照片」卡固定渲染：收起 = 单行摘要卡；展开 = 原去重 Config 三件套
        DedupCategoryCard(
            expanded = dedupExpanded,
            onToggle = { dedupExpanded = !dedupExpanded },
            board = duplicatesCard,
        )
        if (dedupExpanded) {
            DedupScanOptions(
                config = config,
                policy = policy,
                onStartScan = onStartScan,
                onOpenKeepRules = onOpenKeepRules,
            )
        }

        if (boardLoaded) {
            board.categories.forEach { card ->
                // DUPLICATES 由上方可展开卡承接，列表内不重复渲染
                if (card.category == OrganizeCategory.DUPLICATES) return@forEach
                // 零命中且信号已就绪的类目不渲染（已扫描无内容）；NEEDS_SCAN 渲染引导卡
                if (card.totalCount == 0 && card.coverage == SignalCoverage.READY) return@forEach
                OrganizeCategoryCard(
                    card = card,
                    onClick = {
                        if (card.coverage == SignalCoverage.NEEDS_SCAN) {
                            onOpenScan()
                        } else {
                            onOpenCategory(card.category)
                        }
                    }
                )
            }
        }

        Text(
            text = stringResource(R.string.org_privacy_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** 「按月回顾」入口（P0-3）：OutlinedButton 唤起月份选择对话框，选中带月份起点进滑动整理。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeMonthReviewEntry(
    swipeMonths: List<SwipeMonth>,
    onOpenMonthReview: (Long) -> Unit,
) {
    var showMonthPicker by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(
        onClick = { showMonthPicker = true },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp)
    ) {
        Text(stringResource(R.string.swipe_month_entry))
    }
    if (showMonthPicker) {
        AlertDialog(
            onDismissRequest = { showMonthPicker = false },
            title = { Text(stringResource(R.string.swipe_month_pick_title)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    swipeMonths.forEach { month ->
                        Text(
                            text = swipeMonthLabel(month.year, month.month) +
                                " · " + pluralStringResource(
                                    R.plurals.swipe_month_photos, month.count, month.count
                                ),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showMonthPicker = false
                                    onOpenMonthReview(
                                        SwipeMonths.startMsOf(month.year, month.month)
                                    )
                                }
                                .padding(vertical = 12.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMonthPicker = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

/** Hero 卡：label + 品牌渐变大数字（HIGH 置信非保护去重并集）+ 待确认副行 + 有内容的覆盖类目数。 */
@Composable
private fun OrgHeroCard(board: OrganizeBoard) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.lg,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = stringResource(R.string.org_hero_label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = formatBytes(board.heroReclaimBytes),
                style = TextStyle(
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    brush = orgBrandGradient
                )
            )
            // board 恒 6 卡后 size 恒为 6 语义失真；口径改为有内容的类目数
            // （原 +1 是固定重复卡的旧口径，v2 重复卡已并入 board，不再 +1）
            val heroAcrossCount = board.categories.count { card -> card.totalCount > 0 }
            if (heroAcrossCount > 0) {
                Text(
                    text = pluralStringResource(
                        R.plurals.org_hero_across,
                        heroAcrossCount,
                        heroAcrossCount
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (board.heroReviewCount > 0) {
                Text(
                    text = stringResource(R.string.org_hero_review, board.heroReviewCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * 存储叙事区（Agent 清理 M1）：总账行（照片/视频/截图字节）→ 来源账 Top3（bytes 降序，
 * OTHER 不展示；逐行可点进来源详情页，Task 7.5）→ 建议行（过期截图可点进 SCREEN_CONTENT
 * 类目；LOW_VALUE 档来源账可点展开来源列表）→ 来源列表（hub 内展开形态：全部非零来源
 * 完整行，种类 >3 时「查看全部/收起」入口）→ 新鲜度行（上次分析相对时间 + 「立即分析」
 * 手动入口，去重扫描活性时禁用）。数据口径 = StorageStory（与 hub 看板共享一次 board() 计算）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StorageStorySection(
    story: StorageStory,
    preAnalysisRanAt: Long,
    onOpenCategory: (OrganizeCategory) -> Unit,
    onOpenSource: (AppSource) -> Unit,
    onAnalyzeNow: () -> Unit,
) {
    val sessionProgress by DedupScanService.sessionProgress.collectAsState()
    val dedupScanActive = when (sessionProgress?.state) {
        DedupScanState.RUNNING, DedupScanState.PAUSED -> true
        else -> false
    }
    var sourcesExpanded by rememberSaveable { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.lg,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 总账行：照片 · 视频 · 截图（视频只统计不出建议，口径见 StorageStory）
            Text(
                text = stringResource(
                    R.string.org_story_ledger,
                    FormatBytes.format(story.photoBytes),
                    FormatBytes.format(story.videoBytes),
                    FormatBytes.format(story.screenshotBytes),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            // 来源账区（Task 7.5 可点导航 + 内嵌来源列表）
            StorageStorySourcesArea(
                story = story,
                sourcesExpanded = sourcesExpanded,
                onToggleExpanded = { sourcesExpanded = !sourcesExpanded },
                onOpenSource = onOpenSource,
            )
            // 建议行 1（冗余确定性序更高）：过期截图 → SCREEN_CONTENT 类目详情
            if (story.staleScreenshotCount > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenCategory(OrganizeCategory.SCREEN_CONTENT) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(
                            R.string.org_story_stale_screenshots,
                            story.staleScreenshotCount,
                            FormatBytes.format(story.staleScreenshotBytes),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            // 建议行 2：LOW_VALUE 档来源账（IM 六家转存合计），可点展开/收起来源列表
            val lowValueBytes = story.sourceLedgers
                .filter { ledger -> ledger.source.defaultTier == SourceTier.LOW_VALUE }
                .sumOf { ledger -> ledger.bytes }
            if (lowValueBytes > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { sourcesExpanded = !sourcesExpanded },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(
                            R.string.org_story_app_noise,
                            FormatBytes.format(lowValueBytes)
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = if (sourcesExpanded) {
                            Icons.Rounded.KeyboardArrowDown
                        } else {
                            Icons.AutoMirrored.Rounded.KeyboardArrowRight
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            // 新鲜度行：上次分析相对时间（0 = 从未，只留右侧手动入口）+「立即分析」
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (preAnalysisRanAt > 0) {
                    Text(
                        text = stringResource(
                            R.string.org_story_last_analysis,
                            DateUtils.getRelativeTimeSpanString(preAnalysisRanAt).toString(),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                TextButton(
                    onClick = onAnalyzeNow,
                    enabled = !dedupScanActive
                ) {
                    Text(stringResource(R.string.org_story_analyze_now))
                }
            }
        }
    }
}

/**
 * 来源账区（Task 7.5）：Top3 chip（bytes 降序，OTHER 不展示，逐行可点进来源详情页）+
 * 种类 >3 时「查看全部/收起」入口 + 展开态全量来源行。展开态由调用方持有
 * （LOW_VALUE 建议行共用同一开关）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StorageStorySourcesArea(
    story: StorageStory,
    sourcesExpanded: Boolean,
    onToggleExpanded: () -> Unit,
    onOpenSource: (AppSource) -> Unit,
) {
    val namedSources = story.sourceLedgers.filter { ledger -> ledger.source != AppSource.OTHER }
    if (namedSources.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            namedSources.take(STORY_SOURCE_TOP_N).forEach { ledger ->
                Text(
                    text = stringResource(appSourceLabelRes(ledger.source)) + " " +
                        FormatBytes.format(ledger.bytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenSource(ledger.source) }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
            // 来源种类 > 3：查看全部/收起入口（与 LOW_VALUE 行共用同一展开态）。
            // 计数含 OTHER（fix round 1）：完整列表是 OTHER 的唯一入口，命名来源 ≤3 且无 IM
            // 时不能让 OTHER 不可达
            if (shouldShowSourceListEntry(story.sourceLedgers)) {
                Text(
                    text = stringResource(
                        if (sourcesExpanded) {
                            R.string.org_sources_collapse
                        } else {
                            R.string.org_sources_view_all
                        }
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onToggleExpanded)
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        }
        // 来源列表（hub 内展开形态，Task 7.5 裁定）：全部非零来源完整行（含 OTHER），每行进详情页
        if (sourcesExpanded) {
            Text(
                text = stringResource(R.string.org_sources_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            story.sourceLedgers.forEach { ledger ->
                SourceLedgerRow(
                    ledger = ledger,
                    onOpenSource = onOpenSource,
                )
            }
        }
    }
}

/** 来源列表行（hub 内展开形态）：图标 + 来源名 + N items · X + chevron，点击进来源详情页。 */
@Composable
internal fun SourceLedgerRow(
    ledger: SourceLedger,
    onOpenSource: (AppSource) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onOpenSource(ledger.source) }
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = appSourceIcon(ledger.source),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = stringResource(appSourceLabelRes(ledger.source)),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = stringResource(
                R.string.org_cat_meta,
                ledger.count,
                FormatBytes.format(ledger.bytes)
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false
        )
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 来源账 Top3 展示条数（bytes 降序截断）。 */
private const val STORY_SOURCE_TOP_N = 3

/**
 * 「查看全部」入口判定（fix round 1 收口为纯函数可测）：非零来源总数（含 OTHER）>
 * [STORY_SOURCE_TOP_N] 即出现。计数含 OTHER——完整列表是 OTHER 的唯一入口，
 * 命名来源 ≤3 且无 IM（LOW_VALUE 行不渲染）时不能让 OTHER 不可达。
 */
internal fun shouldShowSourceListEntry(ledgers: List<SourceLedger>): Boolean =
    ledgers.size > STORY_SOURCE_TOP_N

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
 * 类目卡 v3（竖向分行，治真机挤压折行）：卡内 Column 四行结构——
 * Row1 图标块 + 标题（weight 1f）+ chevron；Row2 meta 行（weight 1f）+ 右侧「可释放 X」；
 * Row3 置信度徽标行（● 高置信 / ○ 需确认 / N 受保护，FlowRow 按徽标粒度折行）；
 * Row4 4 缩略图条（独占一行，文字永不与缩略图竞争横向宽度）。
 * NEEDS_SCAN 引导态：底色降档（surfaceContainerLow）+「需先扫描」副行，点击跳 SCAN tab
 * （修复 v1 类目静默消失）；不压整卡 alpha，标题/引导文案保持全不透明（WCAG AA 对比度）。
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
