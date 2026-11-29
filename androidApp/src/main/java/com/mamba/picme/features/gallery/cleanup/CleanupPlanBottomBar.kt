package com.mamba.picme.features.gallery.cleanup

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mamba.picme.R
import com.mamba.picme.core.common.Logger
import com.mamba.picme.features.gallery.dedup.formatBytes
import com.mamba.picme.features.gallery.organize.organizeSecondaryText
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 主按钮高度与圆角（Ardot 帧：44dp 高、22dp 圆角的胶囊）。 */
private val PRIMARY_BUTTON_HEIGHT = 44.dp
private val PRIMARY_BUTTON_CORNER = 22.dp

/** 底栏内边距与元素间距。 */
private val BAR_PADDING_H = 16.dp
private val BAR_PADDING_V = 12.dp
private val BAR_GAP = 8.dp

/** 进度条高度。 */
private val PROGRESS_HEIGHT = 6.dp

/** 进度文案分隔符（执行器写的是「已处理/总数」）。 */
private const val PROGRESS_SEPARATOR = "/"

/** 「分享战报」渲染 / 落盘失败的日志标签（Logger 自带 `PoLang:` 前缀）。 */
private const val TAG = "CleanupPlan"

/** 执行进度文本「已处理/总数」拆成两个数；格式不对返回 null（界面退回显示原文）。 */
internal fun parseProgressCounts(progressText: String?): Pair<Int, Int>? {
    if (progressText == null) return null
    val parts = progressText.split(PROGRESS_SEPARATOR)
    if (parts.size != 2) return null
    val done = parts[0].trim().toIntOrNull() ?: return null
    val total = parts[1].trim().toIntOrNull() ?: return null
    return done to total
}

/** 进度条进度值：有数就用 已处理/总数；否则 null（不定态）。 */
internal fun progressFraction(progressText: String?): Float? {
    val (done, total) = parseProgressCounts(progressText) ?: return null
    if (total <= 0) return null
    return (done.toFloat() / total).coerceIn(0f, 1f)
}

/** 底栏：按 [bar] 形态渲染四种栏；批准栏额外受 [approveDisabled]（防双击期间）约束。 */
@Composable
internal fun CleanupPlanBottomBar(
    bar: CleanupPlanBottomBar,
    approveDisabled: Boolean,
    actions: CleanupPlanActions,
) {
    when (bar) {
        is CleanupPlanBottomBar.Approve -> CleanupPlanApproveBar(bar, approveDisabled, actions.onApprove, actions.onDiscard)
        is CleanupPlanBottomBar.Running -> CleanupPlanRunningBar(bar, actions.onCancel)
        is CleanupPlanBottomBar.Done -> CleanupPlanDoneBar(bar, actions.onNavigateBack)
        is CleanupPlanBottomBar.Stopped -> CleanupPlanStoppedBar(bar, actions.onRetry, actions.onNavigateBack)
    }
}

/** 草稿：主按钮「批准清理 N 项 · 释放 X」+ 文字按钮「放弃方案」。 */
@Composable
private fun CleanupPlanApproveBar(
    bar: CleanupPlanBottomBar.Approve,
    approveDisabled: Boolean,
    onApprove: () -> Unit,
    onDiscard: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = BAR_PADDING_H, vertical = BAR_PADDING_V),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(BAR_GAP),
    ) {
        Button(
            onClick = onApprove,
            enabled = bar.enabled && !approveDisabled,
            shape = RoundedCornerShape(PRIMARY_BUTTON_CORNER),
            contentPadding = PaddingValues(horizontal = BAR_PADDING_H, vertical = 0.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(PRIMARY_BUTTON_HEIGHT),
        ) {
            Text(
                text = stringResource(R.string.cleanup_plan_approve, bar.selectedCount, formatBytes(bar.reclaimBytes)),
                fontWeight = FontWeight.SemiBold,
            )
        }
        TextButton(onClick = onDiscard) {
            Text(text = stringResource(R.string.cleanup_plan_discard), color = organizeSecondaryText())
        }
    }
}

/** 执行中：进度条（等待系统确认时不定态）+ 进度文案 / 「请在系统弹窗中确认」+ 「停止」。 */
@Composable
private fun CleanupPlanRunningBar(bar: CleanupPlanBottomBar.Running, onCancel: () -> Unit) {
    val fraction = progressFraction(bar.progressText)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = BAR_PADDING_H, vertical = BAR_PADDING_V),
        verticalArrangement = Arrangement.spacedBy(BAR_GAP),
    ) {
        if (fraction == null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(PROGRESS_HEIGHT))
        } else {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(PROGRESS_HEIGHT),
            )
        }
        val counts = parseProgressCounts(bar.progressText)
        Text(
            text = if (counts != null) {
                stringResource(R.string.cleanup_plan_running, counts.first, counts.second)
            } else {
                stringResource(R.string.cleanup_plan_waiting_consent)
            },
            style = MaterialTheme.typography.bodySmall,
            color = organizeSecondaryText(),
        )
        TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.End)) {
            Text(text = stringResource(R.string.cleanup_plan_stop), color = MaterialTheme.colorScheme.error)
        }
    }
}

/** 完成：「清理完成」+「已释放 X · 移入回收站 N 项」（+ 失败数）+ 描边「分享战报」+ 主按钮「完成」。 */
@Composable
private fun CleanupPlanDoneBar(bar: CleanupPlanBottomBar.Done, onNavigateBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = BAR_PADDING_H, vertical = BAR_PADDING_V),
        verticalArrangement = Arrangement.spacedBy(BAR_GAP),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.cleanup_plan_done_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                )
                Text(
                    text = stringResource(R.string.cleanup_plan_done_sub, formatBytes(bar.freedBytes), bar.trashedCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = organizeSecondaryText(),
                )
                if (bar.failedCount > 0) {
                    Text(
                        text = stringResource(R.string.cleanup_plan_partial, bar.failedCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        OutlinedButton(
            onClick = {
                // 点击即禁用：渲染 + 落盘 + 发起分享期间不响应第二次点击
                sharing = true
                shareReport(context, scope, bar.freedBytes, bar.trashedCount) { sharing = false }
            },
            enabled = !sharing,
            shape = RoundedCornerShape(PRIMARY_BUTTON_CORNER),
            contentPadding = PaddingValues(horizontal = BAR_PADDING_H, vertical = 0.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(PRIMARY_BUTTON_HEIGHT),
        ) {
            Text(text = stringResource(R.string.swipe_share_report), color = MaterialTheme.colorScheme.primary)
        }
        Button(
            onClick = onNavigateBack,
            shape = RoundedCornerShape(PRIMARY_BUTTON_CORNER),
            contentPadding = PaddingValues(horizontal = BAR_PADDING_H, vertical = 0.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(PRIMARY_BUTTON_HEIGHT),
        ) {
            Text(text = stringResource(R.string.done), fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * 分享图渲染 + PNG 落盘放 IO 线程（1080×1350 位图，同聊天战报卡 `CleanupReportPartBlock.shareReport`）：
 * 渲染 / 落盘与发起分享（`FileProvider` / `startActivity`）失败都只记日志（不炸方案页），出了文件才发起分享；
 * 无论成败最后回调 [onFinished] 恢复按钮。
 */
private fun shareReport(
    context: Context,
    scope: CoroutineScope,
    freedBytes: Long,
    trashedCount: Int,
    onFinished: () -> Unit,
) {
    scope.launch {
        try {
            val file: File? = runCatching {
                withContext(Dispatchers.IO) {
                    CleanupPlanReportCard.render(context = context, freedBytes = freedBytes, trashedCount = trashedCount)
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                Logger.w(TAG, "render cleanup report card failed", error)
            }.getOrNull()
            if (file != null) {
                runCatching { CleanupPlanReportCard.share(context, file) }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        Logger.w(TAG, "share cleanup report card failed", error)
                    }
            }
        } finally {
            onFinished()
        }
    }
}

/** 停止 / 被中断 / 被放弃：标题 + 说明 +（有剩余才给）「继续清理剩余项」+ 「完成」。 */
@Composable
private fun CleanupPlanStoppedBar(
    bar: CleanupPlanBottomBar.Stopped,
    onRetry: () -> Unit,
    onNavigateBack: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = BAR_PADDING_H, vertical = BAR_PADDING_V),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(BAR_GAP),
    ) {
        // 被放弃的草稿：什么都没跑过，不是「已停止 / 被中断」——只给中性的结束文案
        Text(
            text = stringResource(
                if (bar.discarded) R.string.cleanup_plan_card_closed else R.string.cleanup_plan_stopped_title,
            ),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        )
        if (!bar.discarded) {
            if (bar.interrupted) {
                Text(
                    text = stringResource(R.string.cleanup_plan_interrupted),
                    style = MaterialTheme.typography.bodySmall,
                    color = organizeSecondaryText(),
                    textAlign = TextAlign.Center,
                )
            }
            Text(
                text = stringResource(R.string.org_cleaned_meta, bar.trashedCount),
                style = MaterialTheme.typography.bodySmall,
                color = organizeSecondaryText(),
            )
        }
        if (bar.canRetry) {
            Button(
                onClick = onRetry,
                shape = RoundedCornerShape(PRIMARY_BUTTON_CORNER),
                contentPadding = PaddingValues(horizontal = BAR_PADDING_H, vertical = 0.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(PRIMARY_BUTTON_HEIGHT),
            ) {
                Text(text = stringResource(R.string.cleanup_plan_continue), fontWeight = FontWeight.SemiBold)
            }
        }
        TextButton(onClick = onNavigateBack) {
            Text(text = stringResource(R.string.done))
        }
    }
}
