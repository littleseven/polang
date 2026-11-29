package com.mamba.picme.features.gallery.dedup

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mamba.picme.R
import com.mamba.picme.core.common.FormatBytes
import com.mamba.picme.domain.dedup.DedupScanState
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.OrganizeHubProjections
import com.mamba.picme.domain.organize.SourceLedger
import com.mamba.picme.domain.organize.StorageStory
import com.mamba.picme.features.gallery.organize.OrganizeDataColors
import com.mamba.picme.features.gallery.organize.OrganizeHubTokens
import com.mamba.picme.features.gallery.organize.appSourceIcon
import com.mamba.picme.features.gallery.organize.appSourceLabelRes
import com.mamba.picme.features.gallery.organize.organizeSecondaryText
import com.mamba.picme.service.dedup.DedupScanService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 空间卡来源账 Top3 规则的唯一常量：来源行展示条数（bytes 降序截断，不含 OTHER）
 * 与「查看全部来源」入口阈值（来源总数 > N 才出，见 [shouldShowSourceListEntry]）共用。
 */
private const val SOURCE_TOP_N = 3

/** 来源行数值列宽（固定宽，防长数值挤压进度条）。 */
private val SOURCE_VALUE_WIDTH = 76.dp

/** 堆叠条与图例尺寸。 */
private val STORAGE_BAR_HEIGHT = 10.dp
private val STORAGE_BAR_CORNER = 5.dp
private val LEGEND_DOT_SIZE = 6.dp

/** 来源列表块「滚入视口」等待挂载的上限（毫秒）：正常下一帧重组即挂上；超时 = 空间卡已不在组合中。 */
private const val SOURCES_REVEAL_TIMEOUT_MS = 1_000L

/**
 * 来源列表块的滚动请求：清理建议「聊天转存」行 → 展开来源列表并把该块滚入视口。
 * [BringIntoViewRequester] 只在来源列表块组合期间挂在布局节点上（[attach] 由列表块内的
 * DisposableEffect 调用，离开组合自动复位）。[bringIntoView] 先等挂载再滚：展开态刚写入时列表块要到
 * 下一帧重组才出现，此时直接滚会抛 IllegalStateException（requester 未挂载）；空间卡不渲染（hub 未加载 /
 * 投影降级）时等不到挂载，超时后静默放弃。requester 不对外暴露，滚动必经 [bringIntoView]，守卫不可绕过。
 */
internal class SourcesListScroll {
    private val requester = BringIntoViewRequester()
    private val attached = MutableStateFlow(false)

    /** 来源列表块的 Modifier：requester 挂在列表块而非区块根——用户落到 IM 来源行，不是卡片脚注。 */
    val listModifier: Modifier = Modifier.bringIntoViewRequester(requester)

    /** 由来源列表块内的 DisposableEffect 调用：列表块进入组合 = requester 已挂到布局节点。 */
    fun attach() {
        attached.value = true
    }

    /** 同一 DisposableEffect 的 onDispose 调用：列表块离开组合，requester 随之卸载，复位。 */
    fun detach() {
        attached.value = false
    }

    /** 把来源列表块滚入视口；调用方先写展开态。等不到挂载（见类注释）则超时静默放弃。 */
    suspend fun bringIntoView() {
        val attachedInTime = withTimeoutOrNull(SOURCES_REVEAL_TIMEOUT_MS) {
            attached.first { isAttached -> isAttached }
        }
        if (attachedInTime == true) requester.bringIntoView()
    }
}

/** 堆叠条的一段 / 图例的一项：颜色 + 文案 + 字节。 */
private data class StorageSegment(val color: Color, val labelRes: Int, val bytes: Long)

/** 堆叠条与图例共用的三段清单：取 [StorageStory] 的互斥三段（口径归领域层），字节为 0 的段不出。 */
private fun storageSegmentsOf(story: StorageStory): List<StorageSegment> = listOf(
    StorageSegment(OrganizeDataColors.photo, R.string.org_kind_photo, story.photoPartBytes),
    StorageSegment(OrganizeDataColors.video, R.string.org_kind_video, story.videoPartBytes),
    StorageSegment(OrganizeDataColors.screenshot, R.string.org_source_screenshots, story.screenshotPartBytes),
).filter { segment -> segment.bytes > 0L }

/**
 * 空间去哪了（整理首页 v3）：堆叠条（照片 / 视频 / 截图，互斥三段）+ 图例 + 来源 Top3 行 +
 * 「查看全部来源」展开完整来源列表 + 新鲜度脚注。视频只统计不出建议（口径见 StorageStory）。
 * [sourcesExpanded] 由调用方持有（清理建议「聊天转存」行与本卡开关共用同一展开态）。
 * [sourcesScroll] 只作用于展开后的来源列表块（小标题 + 全部来源行）：清理建议「聊天转存」行经它把
 * 列表块滚入视口，用户落到 IM 来源行而不是卡片脚注；区块根不收 modifier。
 */
@Composable
internal fun OrganizeStorageSection(
    story: StorageStory,
    preAnalysisRanAt: Long,
    sourcesExpanded: Boolean,
    onToggleSources: () -> Unit,
    onOpenSource: (AppSource) -> Unit,
    onAnalyzeNow: () -> Unit,
    sourcesScroll: SourcesListScroll,
) {
    val segments = storageSegmentsOf(story)
    Column(verticalArrangement = Arrangement.spacedBy(OrganizeHubTokens.headerGap)) {
        OrganizeHubSectionHeader(
            title = stringResource(R.string.org_storage_title),
            trailing = {
                // 「已用 X」钉在 story 总账（含截图），不随三段互斥口径变
                Text(
                    text = stringResource(R.string.org_storage_used, FormatBytes.format(story.totalBytes)),
                    style = organizeCaptionStyle(),
                    color = organizeSecondaryText(),
                )
            },
        )
        OrganizeHubCard(
            contentPadding = OrganizeHubTokens.cardPadding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 三段全为 0（所有尺寸未知）：堆叠条与图例整体不出，不留空条 + 分隔线
            if (segments.isNotEmpty()) {
                StorageBar(segments)
                StorageLegend(segments)
                OrganizeHubHairline()
            }
            StorageSources(story = story, onOpenSource = onOpenSource)
            SourcesToggle(story = story, sourcesExpanded = sourcesExpanded, onToggleSources = onToggleSources)
            if (sourcesExpanded) {
                // 列表块进入组合 = requester 已挂到布局节点（展开请求的滚动等的就是这一刻），离开组合复位。
                // 列表块独立成 Column 以承接 modifier；行距沿用卡内 12dp，视觉与拆出前零差异
                DisposableEffect(sourcesScroll) {
                    sourcesScroll.attach()
                    onDispose { sourcesScroll.detach() }
                }
                Column(
                    modifier = sourcesScroll.listModifier,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.org_sources_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = organizeSecondaryText(),
                    )
                    story.sourceLedgers.forEach { ledger ->
                        SourceLedgerRow(ledger = ledger, onOpenSource = onOpenSource)
                    }
                }
            }
            OrganizeHubHairline()
            FreshnessRow(preAnalysisRanAt = preAnalysisRanAt, onAnalyzeNow = onAnalyzeNow)
        }
    }
}

/** 堆叠条：互斥三段按字节占比分段（占比为 0 的段不在清单里，自然不出）。 */
@Composable
private fun StorageBar(segments: List<StorageSegment>) {
    // 清单内每段字节 > 0 → 总和 > 0，shares 与 segments 同序同长，无需再判 0 占比
    val shares = OrganizeHubProjections.sharesOf(segments.map { segment -> segment.bytes })
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(STORAGE_BAR_HEIGHT),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        segments.forEachIndexed { index, segment ->
            Box(
                modifier = Modifier
                    .weight(shares[index])
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(STORAGE_BAR_CORNER))
                    .background(segment.color),
            )
        }
    }
}

/**
 * 图例：色点 + 「类别 大小」，与堆叠条同一清单。FlowRow 按项折行（项间距 / 行距取 OrganizeHubTokens）：
 * EN / ES / FR 等长文案语言三项一行放不下时，放不下的项整体换到下一行（Ardot 英文正典帧即两行），中文仍单行；
 * 每项 maxLines 1 + 省略号只作兜底（单项本身比整行宽时才触发）。
 */
@Composable
private fun StorageLegend(segments: List<StorageSegment>) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OrganizeHubTokens.legendItemGap),
        verticalArrangement = Arrangement.spacedBy(OrganizeHubTokens.legendLineGap),
    ) {
        segments.forEach { segment ->
            LegendItem(color = segment.color, labelRes = segment.labelRes, bytes = segment.bytes)
        }
    }
}

@Composable
private fun LegendItem(color: Color, labelRes: Int, bytes: Long) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(LEGEND_DOT_SIZE)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = stringResource(labelRes) + " " + FormatBytes.format(bytes),
            style = organizeCaptionStyle(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 来源 Top3 行（不含 OTHER；空则不出）。进度条长度相对第一名的字节数。 */
@Composable
private fun StorageSources(story: StorageStory, onOpenSource: (AppSource) -> Unit) {
    val named = story.sourceLedgers
        .filter { ledger -> ledger.source != AppSource.OTHER }
        .take(SOURCE_TOP_N)
    if (named.isEmpty()) return
    val maxBytes = named.maxOf { ledger -> ledger.bytes }.coerceAtLeast(1L)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        named.forEach { ledger ->
            SourceBarRow(
                ledger = ledger,
                fraction = ledger.bytes.toFloat() / maxBytes,
                onClick = { onOpenSource(ledger.source) },
            )
        }
    }
}

/**
 * 「查看全部来源 / 收起」入口：来源种类 > 3 才出（含 OTHER——完整列表是 OTHER 的唯一入口）；
 * 已展开时恒出——清理建议「聊天转存」行会把 [sourcesExpanded] 置真，来源 ≤ 3 时若没有开关就收不回来。
 */
@Composable
private fun SourcesToggle(
    story: StorageStory,
    sourcesExpanded: Boolean,
    onToggleSources: () -> Unit,
) {
    val visible = sourcesExpanded || shouldShowSourceListEntry(story.sourceLedgers)
    if (!visible) return
    Text(
        text = stringResource(
            if (sourcesExpanded) R.string.org_sources_collapse else R.string.org_sources_view_all,
        ),
        style = organizeCaptionStyle(),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onToggleSources)
            .padding(vertical = 4.dp),
    )
}

/** 来源行：来源名 + 迷你进度条 + 数值（右对齐，定宽单行），整行可点进来源详情页。 */
@Composable
private fun SourceBarRow(ledger: SourceLedger, fraction: Float, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(text = stringResource(appSourceLabelRes(ledger.source)), style = MaterialTheme.typography.bodyMedium)
        OrganizeProgressBar(
            fraction = fraction,
            // 迷你条填充用照片数据色（与堆叠条 / 图例同一组数据色，对齐 Ardot 帧）；primary 只留给动作
            color = OrganizeDataColors.photo,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = FormatBytes.format(ledger.bytes),
            style = organizeCaptionStyle(),
            color = organizeSecondaryText(),
            maxLines = 1,
            // 定宽 76dp：超长数值省略号收尾，绝不换行把行撑高
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
            textAlign = TextAlign.End,
            modifier = Modifier.width(SOURCE_VALUE_WIDTH),
        )
    }
}

/** 来源列表行（「查看全部来源」展开态）：图标 + 来源名 + N items · X + chevron，点击进来源详情页。 */
@Composable
private fun SourceLedgerRow(ledger: SourceLedger, onOpenSource: (AppSource) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onOpenSource(ledger.source) }
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = appSourceIcon(ledger.source),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = stringResource(appSourceLabelRes(ledger.source)),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(
                R.string.org_cat_meta,
                ledger.count,
                FormatBytes.format(ledger.bytes),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 「查看全部来源」入口判定（fix round 1 收口为纯函数可测）：非零来源总数（含 OTHER）>
 * [SOURCE_TOP_N] 即出现。计数含 OTHER——完整列表是 OTHER 的唯一入口，
 * 命名来源 ≤3 且无 IM（LOW_VALUE 行不渲染）时不能让 OTHER 不可达。
 */
internal fun shouldShowSourceListEntry(ledgers: List<SourceLedger>): Boolean =
    ledgers.size > SOURCE_TOP_N

/** 新鲜度脚注：上次分析相对时间 + 「立即分析」（去重扫描活性时禁用，口径不变）。 */
@Composable
private fun FreshnessRow(preAnalysisRanAt: Long, onAnalyzeNow: () -> Unit) {
    val sessionProgress by DedupScanService.sessionProgress.collectAsState()
    val dedupScanActive = when (sessionProgress?.state) {
        DedupScanState.RUNNING, DedupScanState.PAUSED -> true
        else -> false
    }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (preAnalysisRanAt > 0L) {
            Text(
                text = stringResource(
                    R.string.org_story_last_analysis,
                    DateUtils.getRelativeTimeSpanString(preAnalysisRanAt).toString(),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = organizeSecondaryText(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
        TextButton(onClick = onAnalyzeNow, enabled = !dedupScanActive) {
            Text(stringResource(R.string.org_story_analyze_now), style = organizeCaptionStyle())
        }
    }
}
