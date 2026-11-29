package com.mamba.picme.features.gallery.dedup

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mamba.picme.PoLangApplication
import com.mamba.picme.R
import com.mamba.picme.core.designsystem.StatusColor
import com.mamba.picme.domain.organize.OrganizeHubProjections
import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskStatus
import com.mamba.picme.features.chat.taskcenter.userTaskStatusRes
import com.mamba.picme.features.chat.taskcenter.userTaskTitleRes
import com.mamba.picme.features.gallery.organize.OrganizeHubTokens
import com.mamba.picme.features.gallery.organize.organizeSecondaryText

/** 状态圆点边长。 */
private val STATUS_DOT_SIZE = 8.dp

/**
 * 最近（整理首页 v3）：最多 3 行整理相关任务（进行中优先），点击进任务中心。
 * 无整理类任务时整个区块不渲染。
 * M2 接入 CLEANUP_EXECUTE 等新任务时：须扩展 `UserTaskLabels.kt` 的标题 / 状态映射，
 * 整理相关的新 kind 还要进 [OrganizeHubProjections] 的 `ORGANIZE_TASK_KINDS`，本区块代码才无需改。
 */
@Composable
internal fun RecentOrganizeTasksSection(onOpenTaskCenter: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as PoLangApplication
    val tasks by app.container.userTaskRegistry.tasks.collectAsState()
    val recent = remember(tasks) { OrganizeHubProjections.recentOrganizeTasks(tasks) }
    if (recent.isEmpty()) return
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(OrganizeHubTokens.headerGap),
    ) {
        OrganizeHubSectionHeader(
            title = stringResource(R.string.org_recent_title),
            actionLabel = stringResource(R.string.org_recent_all),
            onAction = onOpenTaskCenter,
        )
        OrganizeHubCard {
            recent.forEachIndexed { index, task ->
                if (index > 0) {
                    OrganizeHubHairline()
                }
                RecentTaskRow(task = task, onClick = onOpenTaskCenter)
            }
        }
    }
}

/** 任务行：状态圆点 + 任务名 / 状态文案（有进度文案则并列）+ chevron。 */
@Composable
private fun RecentTaskRow(task: UserTask, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(STATUS_DOT_SIZE)
                .clip(CircleShape)
                .background(taskDotColor(task.status)),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                // 与任务中心卡片同契约：任务自带 displayName 时优先
                text = task.displayName ?: stringResource(userTaskTitleRes(task.kind)),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val status = stringResource(userTaskStatusRes(task.status))
            Text(
                text = if (task.progressText.isNullOrBlank()) status else status + " · " + task.progressText,
                style = MaterialTheme.typography.bodySmall,
                color = organizeSecondaryText(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = OrganizeHubTokens.CHEVRON_ALPHA),
        )
    }
}

/** 状态圆点色：进行中绿、暂停琥珀、失败红、完成蓝；取消 = 中性（onSurface × CHEVRON_ALPHA，随主题走）。 */
@Composable
private fun taskDotColor(status: UserTaskStatus): Color = when (status) {
    UserTaskStatus.PENDING, UserTaskStatus.RUNNING -> StatusColor.success
    UserTaskStatus.PAUSED -> StatusColor.warningAmber
    UserTaskStatus.FAILED -> StatusColor.error
    UserTaskStatus.COMPLETED -> StatusColor.info
    UserTaskStatus.CANCELLED -> MaterialTheme.colorScheme.onSurface.copy(alpha = OrganizeHubTokens.CHEVRON_ALPHA)
}
