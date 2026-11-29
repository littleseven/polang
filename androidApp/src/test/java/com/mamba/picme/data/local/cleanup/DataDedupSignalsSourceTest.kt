package com.mamba.picme.data.local.cleanup

import com.mamba.picme.domain.dedup.DedupGroup
import com.mamba.picme.domain.dedup.DedupLevel
import com.mamba.picme.domain.dedup.DedupScanProgress
import com.mamba.picme.domain.dedup.DedupScanState
import com.mamba.picme.domain.usertask.DedupScanTaskAdapter
import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskDestination
import com.mamba.picme.domain.usertask.UserTaskKind
import com.mamba.picme.domain.usertask.UserTaskStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** D5 信号源：任务注册表里的 `DEDUP_SCAN` 行 → 上次完成时间；服务会话流 → 是否在跑。 */
@OptIn(ExperimentalCoroutinesApi::class)
class DataDedupSignalsSourceTest {

    private val tasks = MutableStateFlow<List<UserTask>>(emptyList())
    private val progress = MutableStateFlow<DedupScanProgress?>(null)
    private val source = DataDedupSignalsSource(tasks = tasks, scanProgress = progress)

    @Test
    fun `只认 COMPLETED 的去重任务且去重`() = runTest {
        assertNull(source.lastCompletedAt.first()) // 没有任何任务行

        // 别的任务行（同状态）不算
        tasks.value = listOf(dedupTask(id = "tagscan:main", status = UserTaskStatus.COMPLETED))
        assertNull(source.lastCompletedAt.first())

        // 失败 / 取消 / 进行中的去重任务不算有效结果（与后台预分析同口径）
        for (status in listOf(UserTaskStatus.FAILED, UserTaskStatus.CANCELLED, UserTaskStatus.RUNNING)) {
            tasks.value = listOf(dedupTask(status = status))
            assertNull("status=$status", source.lastCompletedAt.first())
        }

        // COMPLETED：完成时间 = 该行的 updatedAt（列表里别的任务行不碍事）
        tasks.value = listOf(
            dedupTask(id = "tagscan:main", status = UserTaskStatus.RUNNING, updatedAt = 43L),
            dedupTask(status = UserTaskStatus.COMPLETED, updatedAt = 42L),
        )
        assertEquals(42L, source.lastCompletedAt.first())

        // 去重：别的任务行变了（如 TAG 扫描推进）、去重行没变 → 不再发射
        val seen = mutableListOf<Long?>()
        val collector = backgroundScope.launch { source.lastCompletedAt.toList(seen) }
        settle()
        assertEquals(listOf(42L), seen)
        // TAG 扫描那行推进了（别的任务行变了）
        tasks.value = listOf(
            dedupTask(id = "tagscan:main", status = UserTaskStatus.PAUSED, updatedAt = 44L),
            dedupTask(status = UserTaskStatus.COMPLETED, updatedAt = 42L),
        )
        settle()
        assertEquals(listOf(42L), seen)
        // 去重行自己变了（重新跑起来 → 不再是 COMPLETED）才发射
        tasks.value = listOf(dedupTask(status = UserTaskStatus.RUNNING, updatedAt = 45L))
        settle()
        assertEquals(listOf(42L, null), seen)
        collector.cancel()
    }

    /** 排空调度器：backgroundScope 里的收集协程要先推进虚拟时间才会订阅与处理发射。 */
    private fun TestScope.settle() {
        advanceTimeBy(1)
        advanceUntilIdle()
    }

    @Test
    fun `RUNNING 与 PAUSED 为在跑，COMPLETED 与 null 为没在跑`() = runTest {
        assertEquals(false, source.scanning.first()) // 没有会话

        progress.value = progressOf(DedupScanState.RUNNING)
        assertEquals(true, source.scanning.first())
        progress.value = progressOf(DedupScanState.PAUSED)
        assertEquals(true, source.scanning.first())
        progress.value = progressOf(DedupScanState.COMPLETED)
        assertEquals(false, source.scanning.first())
        progress.value = null
        assertEquals(false, source.scanning.first())
    }

    private fun dedupTask(
        id: String = DedupScanTaskAdapter.TASK_ID,
        status: UserTaskStatus,
        updatedAt: Long = 10L,
    ): UserTask = UserTask(
        id = id,
        kind = UserTaskKind.DEDUP_SCAN,
        displayName = null,
        status = status,
        progress = null,
        progressText = null,
        etaMs = null,
        errorCode = null,
        errorDetail = null,
        supportedActions = emptySet(),
        destination = UserTaskDestination.ORGANIZE_HUB,
        updatedAt = updatedAt,
    )

    private fun progressOf(state: DedupScanState): DedupScanProgress = DedupScanProgress(
        state = state,
        phase = DedupLevel.EXACT,
        phaseIndex = 0,
        phaseCount = 1,
        scanned = 0,
        total = 0,
        foundGroups = emptyList<DedupGroup>(),
    )
}
