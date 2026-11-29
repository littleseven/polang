package com.mamba.picme.data.local.cleanup

import com.mamba.picme.domain.cleanup.DedupSignalsSource
import com.mamba.picme.domain.dedup.DedupScanProgress
import com.mamba.picme.domain.dedup.DedupScanState
import com.mamba.picme.domain.usertask.DedupScanTaskAdapter
import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * [DedupSignalsSource] 的生产实现：任务注册表里的 `DEDUP_SCAN` 行 + 去重服务的进程级会话流。
 * 上次完成时间 = 该行处于 COMPLETED 时的 `updatedAt`（状态迁移才落库，`updatedAt` 即完成时刻；
 * 与 `PreAnalysisScheduler` 读 Room 行 `completedAt` 同义）。
 */
class DataDedupSignalsSource(
    tasks: Flow<List<UserTask>>,
    scanProgress: StateFlow<DedupScanProgress?>,
) : DedupSignalsSource {

    /** 只认 COMPLETED：失败 / 取消的任务行不算有效结果（与后台预分析同口径）。 */
    override val lastCompletedAt: Flow<Long?> = tasks
        .map { list ->
            list
                .firstOrNull { task -> task.id == DedupScanTaskAdapter.TASK_ID }
                ?.takeIf { task -> task.status == UserTaskStatus.COMPLETED }
                ?.updatedAt
        }
        .distinctUntilChanged()

    override val scanning: Flow<Boolean> = scanProgress
        .map { progress -> progress?.state == DedupScanState.RUNNING || progress?.state == DedupScanState.PAUSED }
        .distinctUntilChanged()
}
