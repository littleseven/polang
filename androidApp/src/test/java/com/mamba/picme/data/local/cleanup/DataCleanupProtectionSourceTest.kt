package com.mamba.picme.data.local.cleanup

import com.mamba.picme.domain.cleanup.CleanupProtectionSource
import com.mamba.picme.domain.cleanup.NamedOrSelfPersonUris
import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.swipe.SwipeKeepHistory
import com.mamba.picme.domain.swipe.SwipeKeepHistoryStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [DataCleanupProtectionSource] 单测：KEEP 抑制条目按 TTL 裁剪、人物 uri 原样透传；
 * observeProtections 在 KEEP 历史 / 人物任一变化时重发、同值不重发；snapshot 一次性读取两路来源；
 * [CleanupProtectionSource.NONE] 恒空。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DataCleanupProtectionSourceTest {

    @Test
    fun `buildProtections drops expired keep entries and passes person uris through`() {
        val now = 1_800_000_000_000L
        val entries = setOf(
            SwipeKeepHistory.encode("fresh", now - 1000L),
            SwipeKeepHistory.encode("stale", now - SwipeKeepHistory.TTL_MS),
        )
        val protections = DataCleanupProtectionSource.buildProtections(entries, setOf("named"), now)
        assertEquals(setOf("fresh"), protections.keepSuppressedUris)
        assertEquals(setOf("named"), protections.protectedPersonUris)
        assertTrue(protections.userKeptUris.isEmpty())
    }

    @Test
    fun `observeProtections emits whenever keep history or persons change`() = runTest {
        val keep = MutableStateFlow(setOf(SwipeKeepHistory.encode("a", 1L)))
        val persons = MutableStateFlow(listOf("p"))
        val source = source(keepFlow = keep, personsFlow = persons)
        val collected = mutableListOf<CleanupProtections>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            source.observeProtections().collect { protections -> collected += protections }
        }
        settle()
        assertEquals(setOf("p"), collected.last().protectedPersonUris)

        // 人物变化（命名 / 标记「我」）→ 重发
        persons.value = listOf("p", "q")
        settle()
        assertEquals(setOf("p", "q"), collected.last().protectedPersonUris)

        // KEEP 历史变化 → 重发：a 已过期不入集，新 KEEP 的 b 进入抑制集
        keep.value = setOf(SwipeKeepHistory.encode("b", NOW - 1000L))
        settle()
        assertEquals(setOf("b"), collected.last().keepSuppressedUris)
        assertEquals(setOf("p", "q"), collected.last().protectedPersonUris)
        job.cancel()
    }

    @Test
    fun `observeProtections does not re-emit equal protections`() = runTest {
        // 上游连发两次同内容的人物列表（非 StateFlow，不去重）：combine 会算两次，distinctUntilChanged 只放行一次
        val source = source(
            keepFlow = flowOf(emptySet()),
            personsFlow = flow {
                emit(listOf("p"))
                emit(listOf("p"))
            },
        )
        val collected = mutableListOf<CleanupProtections>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            source.observeProtections().collect { protections -> collected += protections }
        }
        settle()

        assertEquals(1, collected.size)
        job.cancel()
    }

    @Test
    fun `snapshot loads keep history and persons once`() = runTest {
        val source = DataCleanupProtectionSource(
            keepHistory = FakeKeepStore(MutableStateFlow(setOf(SwipeKeepHistory.encode("k", NOW - 1000L)))),
            personUris = FakePersonUris(MutableStateFlow(listOf("p"))),
            ioDispatcher = StandardTestDispatcher(testScheduler),
            clock = { NOW },
        )

        val protections = source.snapshot()

        assertEquals(setOf("k"), protections.keepSuppressedUris)
        assertEquals(setOf("p"), protections.protectedPersonUris)
    }

    @Test
    fun `NONE source emits and snapshots empty protections`() = runTest {
        assertEquals(CleanupProtections.NONE, CleanupProtectionSource.NONE.observeProtections().first())
        assertEquals(CleanupProtections.NONE, CleanupProtectionSource.NONE.snapshot())
    }

    /** 排空协程（同 DedupViewModelTest.settle：先推进 1ms 再排空，flowOn 的测试调度器上游才会被驱动）。 */
    private fun TestScope.settle() {
        advanceTimeBy(1)
        advanceUntilIdle()
    }

    private fun TestScope.source(
        keepFlow: Flow<Set<String>>,
        personsFlow: Flow<List<String>>,
    ): CleanupProtectionSource = DataCleanupProtectionSource(
        keepHistory = FakeKeepStore(keepFlow),
        personUris = FakePersonUris(personsFlow),
        ioDispatcher = StandardTestDispatcher(testScheduler),
        clock = { NOW },
    )

    /** KEEP 历史替身：[observe] 直接暴露注入的流，load 取首值。 */
    private class FakeKeepStore(private val entries: Flow<Set<String>>) : SwipeKeepHistoryStore {
        override suspend fun load(): Set<String> = entries.first()

        override suspend fun save(entries: Set<String>) = Unit

        override fun observe(): Flow<Set<String>> = entries
    }

    /** 「已命名 / 我」人物聚类成员 uri 替身：[observeUris] 直接暴露注入的流，loadUris 取首值。 */
    private class FakePersonUris(private val uris: Flow<List<String>>) : NamedOrSelfPersonUris {
        override fun observeUris(): Flow<List<String>> = uris

        override suspend fun loadUris(): List<String> = uris.first()
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
