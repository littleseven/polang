package com.mamba.picme.features.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mamba.picme.R
import com.mamba.picme.domain.chat.CleanupPlanNotice
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.features.gallery.dedup.cleanupCategoryLabelRes
import com.mamba.picme.features.gallery.dedup.formatBytes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/** 方案是否已读到：Room 首帧前是 [Loading]，读到 null 才算「方案不存在」。 */
private sealed interface PlanLoad {
    data object Loading : PlanLoad
    data class Read(val plan: CleanupPlan?) : PlanLoad
}

/**
 * AI 清理方案摘要卡（Agent 清理 M2 对话路径）：`data_cleanup_plan` part 的原生渲染。
 * 数字不落 part——按 planId 实时读方案，用户在方案页改勾选、执行完成，卡片同步。
 */
@Composable
fun CleanupPlanPartBlock(
    part: MessagePart.CleanupPlan,
    planFlow: (String) -> Flow<CleanupPlan?>,
    onOpenPlan: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val load by remember(part.planId) {
        planFlow(part.planId)
            .map<CleanupPlan?, PlanLoad> { plan -> PlanLoad.Read(plan) }
            .onStart { emit(PlanLoad.Loading) }
            .catch { emit(PlanLoad.Read(null)) }
    }.collectAsStateWithLifecycle(initialValue = PlanLoad.Loading)
    val state = remember(part.notice, load) {
        CleanupPlanCardUi.stateOf(
            notice = part.notice,
            loaded = load is PlanLoad.Read,
            plan = (load as? PlanLoad.Read)?.plan,
        )
    }
    CleanupPlanCard(planId = part.planId, state = state, onOpenPlan = onOpenPlan, modifier = modifier)
}

@Composable
private fun CleanupPlanCard(
    planId: String,
    state: CleanupPlanCardState,
    onOpenPlan: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.CleaningServices,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.cleanup_plan_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
        when (state) {
            CleanupPlanCardState.Loading -> CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
            )
            is CleanupPlanCardState.Notice -> NoticeLine(noticeText(state.notice))
            CleanupPlanCardState.Missing -> NoticeLine(stringResource(R.string.cleanup_plan_not_found))
            is CleanupPlanCardState.Ready -> {
                if (state.updated) {
                    NoticeLine(stringResource(R.string.cleanup_chat_dedup_updated))
                }
                CleanupPlanCardHeadline(state)
                CleanupPlanCardRows(state)
                if (state.canOpen) {
                    TextButton(onClick = { onOpenPlan(planId) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.cleanup_report_open_plan))
                    }
                }
            }
        }
    }
}

@Composable
private fun noticeText(notice: CleanupPlanNotice): String = when (notice) {
    CleanupPlanNotice.FAILED -> stringResource(R.string.cleanup_chat_prepare_failed)
    CleanupPlanNotice.NOTHING_TO_CLEAN -> stringResource(R.string.cleanup_chat_nothing_to_clean)
    // D5：ANALYSIS_DONE 由 stateOf 改走 Ready(updated)——卡片照常渲染方案 + 「已更新」说明行；
    // 这里只为 when 穷尽，实际不会再被渲染成纯文字通知卡
    CleanupPlanNotice.ANALYSIS_DONE -> stringResource(R.string.cleanup_chat_dedup_updated)
}

/** 状态头条：草稿（预计释放大数字 + 勾选数）/ 执行中（进度 + 预计释放）/ 完成（实际释放）/ 已结束。 */
@Composable
private fun CleanupPlanCardHeadline(state: CleanupPlanCardState.Ready) {
    when (state.status) {
        CleanupPlanStatus.DRAFT -> {
            NoticeLine(stringResource(R.string.cleanup_plan_reclaim_label))
            Text(
                text = formatBytes(state.reclaimBytes),
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            NoticeLine(stringResource(R.string.cleanup_plan_summary, state.selectedCount))
        }
        CleanupPlanStatus.APPROVED, CleanupPlanStatus.EXECUTING -> {
            Text(
                text = stringResource(R.string.cleanup_plan_running, state.processedCount, state.selectedCount),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            NoticeLine(stringResource(R.string.cleanup_plan_reclaim_label) + " " + formatBytes(state.reclaimBytes))
        }
        CleanupPlanStatus.COMPLETED -> {
            Text(
                text = stringResource(R.string.cleanup_plan_done_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = formatBytes(state.freedBytes),
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            NoticeLine(stringResource(R.string.cleanup_plan_done_sub, formatBytes(state.freedBytes), state.processedCount))
        }
        CleanupPlanStatus.CANCELLED -> NoticeLine(stringResource(R.string.cleanup_plan_card_closed))
    }
}

/** 各类目一行（左标签右「N · 字节」）+ 受保护说明；草稿态另出大文件「只列出」说明。 */
@Composable
private fun CleanupPlanCardRows(state: CleanupPlanCardState.Ready) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    state.rows.forEach { row ->
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(cleanupCategoryLabelRes(row.category)),
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.cleanup_plan_card_row, row.count, formatBytes(row.bytes)),
                fontSize = 13.sp,
                color = secondary,
            )
        }
    }
    if (state.protectedCount > 0) {
        NoticeLine(stringResource(R.string.cleanup_plan_protected_note, state.protectedCount))
    }
    if (state.listedOnlyCount > 0 && state.status == CleanupPlanStatus.DRAFT) {
        NoticeLine(stringResource(R.string.cleanup_plan_listed_hint))
    }
}

@Composable
private fun NoticeLine(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
