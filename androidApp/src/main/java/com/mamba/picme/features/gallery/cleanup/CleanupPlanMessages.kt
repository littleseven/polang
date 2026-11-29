package com.mamba.picme.features.gallery.cleanup

import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskErrorCode

/** 事件 → 文案（在组合作用域里先解析好，collect 里只查表）。 */
internal data class CleanupPlanMessages(
    val busy: String,
    val nothingSelected: String,
    val unsupported: String,
    val notFound: String,
    val notDraft: String,
    val expired: String,
    val actionFailed: String,
) {
    fun text(event: CleanupPlanEvent): String = when (event) {
        CleanupPlanEvent.BUSY -> busy
        CleanupPlanEvent.NOTHING_SELECTED -> nothingSelected
        CleanupPlanEvent.UNSUPPORTED -> unsupported
        CleanupPlanEvent.NOT_FOUND -> notFound
        CleanupPlanEvent.NOT_DRAFT -> notDraft
        CleanupPlanEvent.EXPIRED -> expired
        CleanupPlanEvent.FAILED -> actionFailed
    }
}

/** 任务的 errorDetail 存的是「未能删除数」（见 CleanupExecuteTaskAdapter）。 */
internal fun UserTask?.partialFailureCount(): Int =
    this?.takeIf { task -> task.errorCode == UserTaskErrorCode.PARTIAL_FAILURES }
        ?.errorDetail
        ?.toIntOrNull()
        ?: 0
