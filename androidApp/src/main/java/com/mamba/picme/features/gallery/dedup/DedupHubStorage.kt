package com.mamba.picme.features.gallery.dedup

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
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
import com.mamba.picme.features.gallery.organize.appSourceLabelRes
import com.mamba.picme.features.gallery.organize.organizeSecondaryText
import com.mamba.picme.service.dedup.DedupScanService

/** 空间卡里来源行的展示条数（来源账 Top3，不含 OTHER）。 */
private const val SOURCE_TOP_N = 3

/** 来源行数值列宽（固定宽，防长数值挤压进度条）。 */
private val SOURCE_VALUE_WIDTH = 76.dp

/** 堆叠条与图例尺寸。 */
private val STORAGE_BAR_HEIGHT = 10.dp
private val STORAGE_BAR_CORNER = 5.dp
private val LEGEND_DOT_SIZE = 6.dp

/**
 * 空间去哪了（整理首页 v3）：堆叠条（照片 / 视频 / 截图）+ 图例 + 来源 Top3 行 +
 * 「查看全部来源」展开完整来源列表 + 新鲜度脚注。视频只统计不出建议（口径见 StorageStory）。
 * [sourcesExpanded] 由调用方持有（清理建议「聊天转存」行与本卡开关共用同一展开态）。
 */
@Composable
internal fun OrganizeStorageSection(
    story: StorageStory,
    preAnalysisRanAt: Long,
    sourcesExpanded: Boolean,
    onToggleSources: () -> Unit,
    onOpenSource: (AppSource) -> Unit,
    onAnalyzeNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(OrganizeHubTokens.headerGap),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.org_storage_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.org_storage_used, FormatBytes.format(story.totalBytes)),
                style = organizeCaptionStyle(),
                color = organizeSecondaryText(),
            )
        }
        OrganizeHubCard(
            contentPadding = OrganizeHubTokens.cardCorner,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StorageBar(story)
            StorageLegend(story)
            OrganizeHubHairline()
            StorageSources(story = story, onOpenSource = onOpenSource)
            SourcesToggle(story = story, sourcesExpanded = sourcesExpanded, onToggleSources = onToggleSources)
            if (sourcesExpanded) {
                Text(
                    text = stringResource(R.string.org_sources_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = organizeSecondaryText(),
                )
                story.sourceLedgers.forEach { ledger ->
                    SourceLedgerRow(ledger = ledger, onOpenSource = onOpenSource)
                }
            }
            OrganizeHubHairline()
            FreshnessRow(preAnalysisRanAt = preAnalysisRanAt, onAnalyzeNow = onAnalyzeNow)
        }
    }
}

/** 堆叠条：照片 / 视频 / 截图按字节占比分段（占比为 0 的段不出）。 */
@Composable
private fun StorageBar(story: StorageStory) {
    val parts = listOf(
        StorageSegment(OrganizeDataColors.photo, story.photoBytes),
        StorageSegment(OrganizeDataColors.video, story.videoBytes),
        StorageSegment(OrganizeDataColors.screenshot, story.screenshotBytes),
    )
    val shares = OrganizeHubProjections.sharesOf(parts.map { part -> part.bytes })
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(STORAGE_BAR_HEIGHT),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        parts.forEachIndexed { index, part ->
            val share = shares.getOrNull(index) ?: 0f
            if (share > 0f) {
                Box(
                    modifier = Modifier
                        .weight(share)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(STORAGE_BAR_CORNER))
                        .background(part.color),
                )
            }
        }
    }
}

/** 堆叠条的一段：颜色 + 字节。 */
private data class StorageSegment(val color: Color, val bytes: Long)

/** 图例：色点 + 「类别 大小」。 */
@Composable
private fun StorageLegend(story: StorageStory) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LegendItem(color = OrganizeDataColors.photo, labelRes = R.string.org_kind_photo, bytes = story.photoBytes)
        LegendItem(color = OrganizeDataColors.video, labelRes = R.string.org_kind_video, bytes = story.videoBytes)
        LegendItem(
            color = OrganizeDataColors.screenshot,
            labelRes = R.string.org_source_screenshots,
            bytes = story.screenshotBytes,
        )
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

/** 「查看全部来源 / 收起」入口：来源种类 > 3 才出（含 OTHER——完整列表是 OTHER 的唯一入口）。 */
@Composable
private fun SourcesToggle(
    story: StorageStory,
    sourcesExpanded: Boolean,
    onToggleSources: () -> Unit,
) {
    if (!shouldShowSourceListEntry(story.sourceLedgers)) return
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

/** 来源行：来源名 + 迷你进度条 + 数值（右对齐），整行可点进来源详情页。 */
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
        OrganizeProgressBar(fraction = fraction, modifier = Modifier.weight(1f))
        Text(
            text = FormatBytes.format(ledger.bytes),
            style = organizeCaptionStyle(),
            color = organizeSecondaryText(),
            maxLines = 1,
            textAlign = TextAlign.End,
            modifier = Modifier.width(SOURCE_VALUE_WIDTH),
        )
    }
}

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
