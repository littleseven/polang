package com.mamba.picme.features.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mamba.picme.R
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.features.gallery.dedup.formatBytes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch

private data class CleanupReportActions(
    val openPlan: () -> Unit,
    val undo: () -> Unit,
)

/**
 * AI 清理回联战报卡（`MessagePart.CleanupReport` 的渲染，2026-12-05 Ardot 重设计，
 * chat.yaml §3.2 cleanup_report / 设计稿 chat/cleanup_done）：
 * header（✓ 圆标 + 标题 + 副行）+ 回收站 30 天说明 + 主按钮「撤销」+ 次级「查看方案」。
 * 计数与释放量冻结在 part 里（端侧直建、不经 LLM）；撤销钮按 [planFlow] 实时读方案的
 * executedUris 显隐——全部恢复后自动消失，部分恢复时剩余项仍可再撤销。
 * 「分享战报」2026-12-05 随重设计移除（设计未画；方案页分享不受影响）。
 */
@Composable
fun CleanupReportPartBlock(
    part: MessagePart.CleanupReport,
    planFlow: (String) -> Flow<CleanupPlan?>,
    onOpenPlan: (String) -> Unit,
    onUndo: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val plan by remember(part.planId) {
        planFlow(part.planId).catch { emit(null) }
    }.collectAsStateWithLifecycle(initialValue = null)
    val actions = CleanupReportActions(
        openPlan = { onOpenPlan(part.planId) },
        undo = { onUndo(part.planId) },
    )
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            CleanupReportHeader(part = part)
            Text(
                text = stringResource(R.string.cleanup_report_trash_note),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            if (!plan?.executedUris.isNullOrEmpty()) {
                CleanupReportUndoButton(onUndo = actions.undo)
            }
            TextButton(
                onClick = actions.openPlan,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            ) {
                Text(text = stringResource(R.string.cleanup_report_open_plan))
            }
        }
    }
}

@Composable
private fun CleanupReportHeader(part: MessagePart.CleanupReport) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(32.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
        ) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(
                text = stringResource(R.string.cleanup_report_done_title),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(
                    R.string.cleanup_report_done_sub,
                    part.trashedCount,
                    formatBytes(part.freedBytes),
                ),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CleanupReportUndoButton(onUndo: () -> Unit) {
    Button(
        onClick = onUndo,
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .height(40.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Undo,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.cleanup_report_undo),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
