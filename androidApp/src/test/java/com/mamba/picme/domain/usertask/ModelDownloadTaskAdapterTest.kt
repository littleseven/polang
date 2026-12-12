package com.mamba.picme.domain.usertask

import com.mamba.picme.data.download.DownloadState
import com.mamba.picme.data.download.DownloadStatus
import com.mamba.picme.data.local.RoomUserTaskStore
import com.mamba.picme.data.local.dao.UserTaskDao
import com.mamba.picme.data.local.entity.UserTaskEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModelDownloadTaskAdapterTest {

    private class FakeDao : UserTaskDao {
        val rows = MutableStateFlow<List<UserTaskEntity>>(emptyList())
        override suspend fun upsert(task: UserTaskEntity) {
            rows.value = rows.value.filterNot { it.id == task.id } + task
        }
        override fun observeAll(): Flow<List<UserTaskEntity>> = rows
        override suspend fun getById(id: String): UserTaskEntity? = rows.value.firstOrNull { it.id == id }
        override suspend fun activeIdsOfKind(kind: String): List<String> =
            rows.value.filter { it.kind == kind && it.status in setOf("PENDING", "RUNNING", "PAUSED") }.map { it.id }
        override suspend fun trimHistory(keep: Int) = Unit
    }

    private class FakeControl : ModelDownloadControl {
        override val downloadStates = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
        val calls = mutableListOf<Pair<String, String>>()
        val displayNames = mutableMapOf<String, String>()
        override fun pause(modelId: String) { calls += "pause" to modelId }
        override fun resume(modelId: String) { calls += "resume" to modelId }
        override fun cancel(modelId: String) { calls += "cancel" to modelId }
        override fun retry(modelId: String) { calls += "retry" to modelId }
        override suspend fun displayNameOf(modelId: String): String? = displayNames[modelId]
    }

    private fun fixture(scheduler: TestCoroutineScheduler): Triple<UserTaskRegistry, ModelDownloadTaskAdapter, FakeControl> {
        val scope = TestScope(UnconfinedTestDispatcher(scheduler))
        val registry = UserTaskRegistry(store = RoomUserTaskStore(FakeDao()), scope = scope, clock = { 1000L })
        val control = FakeControl()
        val adapter = ModelDownloadTaskAdapter(registry = registry, control = control, scope = scope)
        return Triple(registry, adapter, control)
    }

    @Test
    fun `sync projects multi-task progress, clamps bounds, clears terminal snapshot, and caches displayName`() = runTest {
        val (registry, adapter, control) = fixture(testScheduler)
        adapter.sync(
            mapOf(
                "m1" to DownloadState("m1", DownloadStatus.DOWNLOADING, 10_000_000L, 40_000_000L),
                "m2" to DownloadState("m2", DownloadStatus.PAUSED, 5_000_000L, 10_000_000L),
            )
        )
        val tasks = registry.tasks.value.sortedBy { it.id }
        assertEquals(2, tasks.size)
        assertEquals("download:m1", tasks[0].id)
        assertEquals("m1", tasks[0].displayName)
        assertEquals(0.25f, tasks[0].progress)
        assertEquals(UserTaskStatus.PAUSED, tasks[1].status)

        // Display name resolution and caching
        control.displayNames["m1"] = "Qwen3-VL-2B"
        adapter.sync(mapOf("m1" to DownloadState("m1", DownloadStatus.DOWNLOADING, 0L, 0L)))
        val zeroTotal = registry.tasks.value.first { it.id == "download:m1" }
        assertEquals("Qwen3-VL-2B", zeroTotal.displayName)
        assertNull(zeroTotal.progress)
        assertNull(zeroTotal.progressText)

        control.displayNames["m1"] = "Other Name"
        adapter.sync(mapOf("m1" to DownloadState("m1", DownloadStatus.DOWNLOADING, 20L, 10L)))
        val clamped = registry.tasks.value.first { it.id == "download:m1" }
        assertEquals("Qwen3-VL-2B", clamped.displayName)
        assertEquals(1f, clamped.progress)

        adapter.sync(mapOf("m1" to DownloadState("m1", DownloadStatus.COMPLETED, 10L, 10L)))
        val done = registry.tasks.value.first { it.id == "download:m1" }
        assertEquals(UserTaskStatus.COMPLETED, done.status)
        assertNull(done.progress)
    }

    @Test
    fun `reconcile marks orphan ghosts FAILED and vanishing live downloads CANCELLED`() = runTest {
        val (registry, adapter, control) = fixture(testScheduler)
        registry.upsertStatus("download:ghost", UserTaskKind.MODEL_DOWNLOAD, "ghost", UserTaskStatus.RUNNING)
        registry.updateProgress("download:ghost", TaskProgressSnapshot(0.5f, "5.0 MB / 10.0 MB", null))
        registry.upsertStatus("download:done", UserTaskKind.MODEL_DOWNLOAD, "done", UserTaskStatus.COMPLETED)
        control.downloadStates.value = mapOf("live" to DownloadState("live", DownloadStatus.DOWNLOADING, 0L, 100L))

        adapter.reconcile()
        val afterReconcile = registry.tasks.value.associateBy { it.id }
        assertEquals(UserTaskStatus.FAILED, afterReconcile.getValue("download:ghost").status)
        assertEquals(UserTaskErrorCode.PROCESS_TERMINATED, afterReconcile.getValue("download:ghost").errorCode)
        assertNull(afterReconcile.getValue("download:ghost").progress)
        assertEquals(UserTaskStatus.COMPLETED, afterReconcile.getValue("download:done").status)
        assertEquals(UserTaskStatus.RUNNING, afterReconcile.getValue("download:live").status)

        // Subsequent empty sync cancels live download without overwriting ghost FAILED
        adapter.sync(emptyMap())
        val afterEmpty = registry.tasks.value.associateBy { it.id }
        assertEquals(UserTaskStatus.FAILED, afterEmpty.getValue("download:ghost").status)
        assertEquals(UserTaskStatus.CANCELLED, afterEmpty.getValue("download:live").status)
        assertTrue(afterEmpty.getValue("download:live").supportedActions.isEmpty())
    }

    @Test
    fun `perform forwards unified actions by modelId`() = runTest {
        val (_, adapter, control) = fixture(testScheduler)
        adapter.perform("download:m1", UserTaskAction.PAUSE)
        adapter.perform("download:m1", UserTaskAction.RESUME)
        adapter.perform("download:m1", UserTaskAction.CANCEL)
        adapter.perform("download:m1", UserTaskAction.RETRY)
        assertEquals(listOf("pause" to "m1", "resume" to "m1", "cancel" to "m1", "retry" to "m1"), control.calls)
    }
}
