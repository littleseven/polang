package com.mamba.picme.features.chat.components

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.R
import com.mamba.picme.core.common.Logger
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.features.gallery.cleanup.CleanupPlanReportCard
import com.mamba.picme.features.gallery.dedup.cleanupCategoryLabelRes
import com.mamba.picme.features.gallery.dedup.formatBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "ChatCleanupReport"

/** 类目行的张数前缀（乘号 + 空格；语言无关的记法，数字本身不需本地化）。 */
private const val CATEGORY_COUNT_PREFIX = "× "

/** 战报卡的一行类目：类目 + 该类目已移入回收站的张数。 */
internal data class CleanupReportCategoryRow(val kind: CleanupSuggestionKind, val count: Int)

/**
 * [MessagePart.CleanupReport.byCategory]（键 = `CleanupCategory.name`）→ 展示行。
 * 未识别的键（未来版本新增的类目名）与 ≤0 的计数跳过；行序沿 map 迭代序（发布侧按方案分组序写入）。
 */
internal fun MessagePart.CleanupReport.categoryRows(): List<CleanupReportCategoryRow> =
    byCategory.mapNotNull { (name, count) ->
        val kind = runCatching { CleanupSuggestionKind.valueOf(name) }.getOrNull()
        if (kind == null || count <= 0) {
            null
        } else {
            CleanupReportCategoryRow(kind = kind, count = count)
        }
    }

/**
 * AI 清理回联战报卡（`MessagePart.CleanupReport` 的渲染，Agent 清理 spec §9）：
 * `CLEANUP_EXECUTE` 任务终态后端侧插进当前会话的 data part——标题 + 释放量大数字 + 回收计数 +
 * 各类目一行 + 动作行（「查看方案」进方案详情页；「分享战报」出与方案页同款的分享图）。
 * 数字由引擎算好落在 part 里，本件只渲染、不查方案仓库（方案被替换 / 删除后卡仍自洽；
 * 「查看方案」落到方案页取不到时由方案页提示）。
 */
@Composable
fun CleanupReportPartBlock(
    part: MessagePart.CleanupReport,
    onOpenPlan: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.cleanup_report_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            )
            Text(
                text = formatBytes(part.freedBytes),
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                text = stringResource(R.string.org_cleaned_meta, part.trashedCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CleanupReportCategoryLines(part)
            Row(modifier = Modifier.align(Alignment.End)) {
                TextButton(onClick = { onOpenPlan(part.planId) }) {
                    Text(text = stringResource(R.string.cleanup_report_open_plan))
                }
                TextButton(onClick = { shareReport(context, scope, part) }) {
                    Text(text = stringResource(R.string.swipe_share_report))
                }
            }
        }
    }
}

/** 各类目一行：左标签（首页清理建议行同一文案）右「× N」；没有类目计数时整段不占位。 */
@Composable
private fun CleanupReportCategoryLines(part: MessagePart.CleanupReport) {
    val rows = part.categoryRows()
    if (rows.isEmpty()) return
    Column(
        modifier = Modifier.padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        rows.forEach { row ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(cleanupCategoryLabelRes(row.kind)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = CATEGORY_COUNT_PREFIX + row.count,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 分享图渲染 + PNG 落盘放 IO 线程（1080×1350 位图）；渲染 / 落盘与发起分享失败都只记日志（不炸聊天页）。 */
private fun shareReport(context: Context, scope: CoroutineScope, part: MessagePart.CleanupReport) {
    scope.launch {
        val file: File? = runCatching {
            withContext(Dispatchers.IO) {
                CleanupPlanReportCard.render(
                    context = context,
                    freedBytes = part.freedBytes,
                    trashedCount = part.trashedCount,
                    dateMs = part.completedAt,
                )
            }
        }.onFailure { error -> Logger.w(TAG, "render cleanup report card failed", error) }.getOrNull()
        if (file != null) {
            runCatching { CleanupPlanReportCard.share(context, file) }
                .onFailure { error -> Logger.w(TAG, "share cleanup report card failed", error) }
        }
    }
}
