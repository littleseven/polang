package com.mamba.picme.domain.usertask

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class UserTaskRegistryTest {

    private class FakeStore : UserTaskStore {
        val rows = MutableStateFlow<List<UserTaskRow>>(emptyList())
        var trimCalls = 0
            private set
        var upsertCalls = 0
            private set
        var failOnUpsert = false

        override suspend fun upsert(row: UserTaskRow) {
            upsertCalls++
            if (failOnUpsert) error("disk full")
            rows.value = rows.value.filterNot { existing -> existing.id == row.id } + row
        }

        override fun observeAll(): Flow<List<UserTaskRow>> = rows

        override suspend fun getById(id: String): UserTaskRow? = rows.value.firstOrNull { row -> row.id == id }

        override suspend fun activeIdsOfKind(kind: String): List<String> =
            rows.value.filter { row -> row.kind == kind && row.status in setOf("PENDING", "RUNNING", "PAUSED") }
                .map { row -> row.id }

        override suspend fun trimHistory(keep: Int) {
            trimCalls++
            val terminal = rows.value.filter { row -> row.status in setOf("COMPLETED", "FAILED", "CANCELLED") }
                .sortedByDescending { row -> row.completedAt ?: 0L }
            val surplus = terminal.drop(keep).map { row -> row.id }.toSet()
            rows.value = rows.value.filterNot { row -> row.id in surplus }
        }
    }

    private class FakeAdapter(override val kind: UserTaskKind) : UserTaskAdapter {
        val performed = mutableListOf<Pair<String, UserTaskAction>>()
        var started = false
            private set
        var failOnPerform = false

        override fun start() {
            started = true
        }

        override suspend fun perform(taskId: String, action: UserTaskAction) {
            if (failOnPerform) error("FGS start rejected")
            performed += taskId to action
        }
    }

    private fun registry(store: FakeStore, testScheduler: TestCoroutineScheduler) =
        UserTaskRegistry(
            store = store,
            scope = TestScope(UnconfinedTestDispatcher(testScheduler)),
            clock = { 1000L },
        )

    @Test
    fun `upsertStatus 落库、合并与清除进度、activeCount 与历史修剪封顶 50`() = runTest {
        val store = FakeStore()
        val registry = registry(store, testScheduler)
        registry.upsertStatus("tagscan:main", UserTaskKind.TAG_SCAN, null, UserTaskStatus.RUNNING)
        registry.updateProgress("tagscan:main", TaskProgressSnapshot(0.5f, "10/20", 3000L))

        val task = registry.tasks.value.single()
        assertEquals(UserTaskStatus.RUNNING, task.status)
        assertEquals(0.5f, task.progress)
        assertEquals("10/20", task.progressText)
        assertEquals(3000L, task.etaMs)
        assertEquals(setOf(UserTaskAction.PAUSE, UserTaskAction.CANCEL), task.supportedActions)
        assertEquals(UserTaskDestination.TAG_SCAN_CONTROL, task.destination)

        registry.updateProgress("tagscan:main", null)
        assertNull(registry.tasks.value.single().progress)

        registry.upsertStatus("download:b", UserTaskKind.MODEL_DOWNLOAD, "b", UserTaskStatus.PAUSED)
        registry.upsertStatus("download:c", UserTaskKind.MODEL_DOWNLOAD, "c", UserTaskStatus.COMPLETED)
        assertEquals(2, registry.activeCount.value)

        val trimStore = FakeStore()
        val trimRegistry = registry(trimStore, testScheduler)
        repeat(55) { i ->
            trimRegistry.upsertStatus("download:m$i", UserTaskKind.MODEL_DOWNLOAD, "m$i", UserTaskStatus.COMPLETED)
        }
        assertTrue(trimStore.trimCalls >= 55)
        assertEquals(50, trimRegistry.tasks.value.size)
    }

    @Test
    fun `连续同态 upsertStatus 节流且写库失败降级不入缓存`() = runTest {
        val store = FakeStore()
        val registry = registry(store, testScheduler)
        repeat(5) {
            registry.upsertStatus("download:a", UserTaskKind.MODEL_DOWNLOAD, "a", UserTaskStatus.RUNNING)
        }
        assertEquals(1, store.upsertCalls)

        registry.upsertStatus("download:a", UserTaskKind.MODEL_DOWNLOAD, "a", UserTaskStatus.PAUSED)
        assertEquals(2, store.upsertCalls)

        store.failOnUpsert = true
        registry.upsertStatus("download:a", UserTaskKind.MODEL_DOWNLOAD, "a", UserTaskStatus.COMPLETED)
        registry.upsertStatus("download:b", UserTaskKind.MODEL_DOWNLOAD, "b", UserTaskStatus.RUNNING)
        assertEquals(4, store.upsertCalls)
        assertEquals(listOf("download:a"), registry.tasks.value.map { it.id })

        store.failOnUpsert = false
        registry.upsertStatus("download:a", UserTaskKind.MODEL_DOWNLOAD, "a", UserTaskStatus.COMPLETED)
        assertEquals(5, store.upsertCalls)
        assertEquals(UserTaskStatus.COMPLETED, registry.tasks.value.single().status)
    }

    @Test
    fun `perform 按 kind 分发并容错未知任务、未注册适配器、非法 kind 与适配器异常`() = runTest {
        val store = FakeStore()
        val registry = registry(store, testScheduler)
        val tagAdapter = FakeAdapter(UserTaskKind.TAG_SCAN)
        val downloadAdapter = FakeAdapter(UserTaskKind.MODEL_DOWNLOAD)
        registry.registerAdapter(tagAdapter)
        registry.registerAdapter(downloadAdapter)
        assertTrue(tagAdapter.started && downloadAdapter.started)

        store.rows.value = listOf(
            UserTaskRow("ghost-row", "GHOST", null, "RUNNING", null, null, "TAG_SCAN_CONTROL", 1000L, null),
        )
        registry.upsertStatus("download:a", UserTaskKind.MODEL_DOWNLOAD, "a", UserTaskStatus.RUNNING)
        registry.upsertStatus("cleanup:p1", UserTaskKind.CLEANUP_EXECUTE, null, UserTaskStatus.RUNNING)

        registry.perform("download:a", UserTaskAction.PAUSE)
        registry.perform("ghost", UserTaskAction.PAUSE)
        registry.perform("ghost-row", UserTaskAction.PAUSE)
        registry.perform("cleanup:p1", UserTaskAction.CANCEL) // 未注册适配器
        assertEquals(listOf("download:a" to UserTaskAction.PAUSE), downloadAdapter.performed)
        assertTrue(tagAdapter.performed.isEmpty())
        assertEquals(setOf("download:a", "cleanup:p1"), registry.tasks.value.map { it.id }.toSet())

        tagAdapter.failOnPerform = true
        registry.upsertStatus("tagscan:main", UserTaskKind.TAG_SCAN, null, UserTaskStatus.RUNNING)
        registry.perform("tagscan:main", UserTaskAction.PAUSE)
        assertEquals(UserTaskStatus.RUNNING, registry.tasks.value.first { it.id == "tagscan:main" }.status)
    }

    @Test
    fun `CLEANUP_EXECUTE 按 kind 与状态收窄 supportedActions`() = runTest {
        val store = FakeStore()
        val registry = registry(store, testScheduler)
        registry.upsertStatus("cleanup:p1", UserTaskKind.CLEANUP_EXECUTE, null, UserTaskStatus.RUNNING)
        registry.upsertStatus("dedupscan:main", UserTaskKind.DEDUP_SCAN, null, UserTaskStatus.RUNNING)

        val cleanup = registry.tasks.value.first { task -> task.id == "cleanup:p1" }
        assertEquals(setOf(UserTaskAction.CANCEL), cleanup.supportedActions)
        assertEquals(UserTaskDestination.CLEANUP_PLAN, cleanup.destination)
        assertEquals(
            setOf(UserTaskAction.PAUSE, UserTaskAction.CANCEL),
            registry.tasks.value.first { task -> task.id == "dedupscan:main" }.supportedActions,
        )

        registry.upsertStatus("cleanup:p1", UserTaskKind.CLEANUP_EXECUTE, null, UserTaskStatus.PAUSED)
        assertEquals(setOf(UserTaskAction.CANCEL), registry.tasks.value.first { it.id == "cleanup:p1" }.supportedActions)
        registry.upsertStatus("cleanup:p1", UserTaskKind.CLEANUP_EXECUTE, null, UserTaskStatus.FAILED)
        assertEquals(setOf(UserTaskAction.RETRY), registry.tasks.value.first { it.id == "cleanup:p1" }.supportedActions)
    }
}
