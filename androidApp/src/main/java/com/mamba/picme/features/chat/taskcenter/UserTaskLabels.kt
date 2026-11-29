package com.mamba.picme.features.chat.taskcenter

import androidx.annotation.StringRes
import com.mamba.picme.R
import com.mamba.picme.domain.usertask.UserTaskKind
import com.mamba.picme.domain.usertask.UserTaskStatus

/**
 * 用户任务标题 / 状态文案映射的唯一出处：任务中心卡片与整理首页「最近」区块共用，改文案映射只改这里。
 *
 * - 新增 [UserTaskKind] 或 [UserTaskStatus] 时必须同步扩展下面的映射（`when` 对枚举穷举，漏项即编译失败）；
 *   整理相关的新 kind 还要进 `OrganizeHubProjections.ORGANIZE_TASK_KINDS` 才会在整理首页「最近」出现。
 * - 标题映射只是 `displayName` 为空时的兜底：调用方一律 `task.displayName ?: stringResource(userTaskTitleRes(task.kind))`。
 */
@StringRes
internal fun userTaskTitleRes(kind: UserTaskKind): Int = when (kind) {
    UserTaskKind.TAG_SCAN -> R.string.user_task_title_tag_scan
    // 不会走到：下载必有 displayName（modelId）；兜底语义独立成串，不复用扫描标题
    UserTaskKind.MODEL_DOWNLOAD -> R.string.user_task_title_model_download
    UserTaskKind.DEDUP_SCAN -> R.string.user_task_title_dedup_scan
    UserTaskKind.CLEANUP_EXECUTE -> R.string.user_task_title_cleanup_execute
}

@StringRes
internal fun userTaskStatusRes(status: UserTaskStatus): Int = when (status) {
    UserTaskStatus.PENDING -> R.string.user_task_status_pending
    UserTaskStatus.RUNNING -> R.string.user_task_status_running
    UserTaskStatus.PAUSED -> R.string.user_task_status_paused
    UserTaskStatus.COMPLETED -> R.string.user_task_status_completed
    UserTaskStatus.FAILED -> R.string.user_task_status_failed
    UserTaskStatus.CANCELLED -> R.string.user_task_status_cancelled
}
