package com.mamba.picme.features.gallery.dedup

import android.content.IntentSender
import com.mamba.picme.domain.cleanup.CleanupProtectionSource
import com.mamba.picme.domain.dedup.DedupScanConfig
import com.mamba.picme.domain.dedup.DedupScanProgress
import com.mamba.picme.domain.dedup.DedupScanSession
import com.mamba.picme.domain.dedup.DedupTrashManager
import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.organize.CleanupSuggestion
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.organize.OrganizeItem
import com.mamba.picme.domain.repository.BackfillBatchResult
import com.mamba.picme.domain.repository.OrganizeRepository
import com.mamba.picme.domain.repository.UserSettingsRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 整理首页 hub 管线的保护信号接线（Agent 清理 M2）：[DedupViewModel.organizeHub] 的清理建议必须吃
 * [CleanupProtectionSource]——已命名 / 「我」人物聚类里的照片不进 App 转存行；保护信号变化时同一份
 * items 重算（首页行与清理方案同一处计算，账一致）。默认空源下行为与接线前相同。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DedupViewModelHubProtectionTest {

    @Test
    fun `protected person photo is dropped from the app noise row`() = runTest {
        val named = weChatPhoto(uri = "content://media/wx-named", sizeBytes = 90L, personPhotoCount = NAMED_CLUSTER_PHOTOS)
        val plain = weChatPhoto(uri = "content://media/wx-plain", sizeBytes = 70L)
        val vm = hubViewModel(
            items = listOf(named, plain),
            protectionSource = FakeProtectionSource(CleanupProtections(protectedPersonUris = setOf(named.uri))),
        )
        val job = launch { vm.organizeHub.collect { } }
        settle()

        val suggestions = vm.organizeHub.value.suggestions!!
        val noise = suggestions.rows.single { row -> row.kind == CleanupSuggestionKind.APP_NOISE }
        assertEquals(1, noise.count)
        assertEquals(70L, noise.bytes)
        // 受保护成员整张剔除：行封面 / Hero 都只剩未受保护的那张
        assertEquals(plain.uri, noise.coverUri)
        assertEquals(70L, suggestions.totalBytes)
        job.cancel()
    }

    @Test
    fun `default NONE source keeps both photos in the app noise row`() = runTest {
        val named = weChatPhoto(uri = "content://media/wx-named", sizeBytes = 90L, personPhotoCount = NAMED_CLUSTER_PHOTOS)
        val plain = weChatPhoto(uri = "content://media/wx-plain", sizeBytes = 70L)
        val vm = hubViewModel(items = listOf(named, plain))
        val job = launch { vm.organizeHub.collect { } }
        settle()

        val suggestions = vm.organizeHub.value.suggestions!!
        val noise = suggestions.rows.single { row -> row.kind == CleanupSuggestionKind.APP_NOISE }
        assertEquals(2, noise.count)
        assertEquals(160L, noise.bytes)
        assertEquals(named.uri, noise.coverUri)
        assertEquals(160L, suggestions.totalBytes)
        job.cancel()
    }

    @Test
    fun `hub recomputes suggestions when protections change`() = runTest {
        val named = weChatPhoto(uri = "content://media/wx-named", sizeBytes = 90L, personPhotoCount = NAMED_CLUSTER_PHOTOS)
        val plain = weChatPhoto(uri = "content://media/wx-plain", sizeBytes = 70L)
        val source = FakeProtectionSource(CleanupProtections.NONE)
        val vm = hubViewModel(items = listOf(named, plain), protectionSource = source)
        val job = launch { vm.organizeHub.collect { } }
        settle()
        assertEquals(2, appNoiseRow(vm).count)
        val boardBefore = vm.organizeHub.value.board

        // 人物被命名 / 标记「我」→ 保护信号变化 → 同一份 items 重算，Hero 数字随之收口
        source.protections.value = CleanupProtections(protectedPersonUris = setOf(named.uri))
        settle()

        val noise = appNoiseRow(vm)
        assertEquals(1, noise.count)
        assertEquals(70L, noise.bytes)
        assertEquals(70L, vm.organizeHub.value.suggestions!!.totalBytes)
        // 看板口径不随保护信号变化（保护只作用于清理建议）
        assertEquals(boardBefore.heroReclaimBytes, vm.organizeHub.value.board.heroReclaimBytes)
        assertEquals(boardBefore.heroReviewCount, vm.organizeHub.value.board.heroReviewCount)
        job.cancel()
    }

    private fun appNoiseRow(vm: DedupViewModel): CleanupSuggestion =
        vm.organizeHub.value.suggestions!!.rows.single { row -> row.kind == CleanupSuggestionKind.APP_NOISE }

    /** 排空协程（同 DedupViewModelTest.settle：先推进 1ms 再排空，兼顾 WhileSubscribed 启动）。 */
    private fun TestScope.settle() {
        advanceTimeBy(1)
        advanceUntilIdle()
    }

    private fun fakeTrashManager(): DedupTrashManager = mockk {
        every { isSupported } returns true
        every { buildTrashIntent(any()) } returns mockk<IntentSender>()
        every { buildRestoreIntent(any()) } returns mockk<IntentSender>()
        every { queryExisting(any()) } returns emptyList()
    }

    /** 建一个 hub 专用 VM：固定 items 一次发射，补算桩恒空批次，scope / dispatcher 走测试调度器。 */
    private fun TestScope.hubViewModel(
        items: List<OrganizeItem>,
        protectionSource: CleanupProtectionSource = CleanupProtectionSource.NONE,
    ): DedupViewModel {
        val organizeRepository = mockk<OrganizeRepository> {
            every { observeItems() } returns flowOf(items)
            coEvery { backfillQualitySignals(any(), any()) } returns BackfillBatchResult(attempted = 0, written = 0)
        }
        val settingsRepository = mockk<UserSettingsRepository> {
            every { organizePreAnalysisRanAtMsFlow } returns flowOf(0L)
            every { organizeAiCleanupEnabledFlow } returns flowOf(true)
        }
        return DedupViewModel(
            session = IdleSession(),
            trashManager = fakeTrashManager(),
            organizeRepository = organizeRepository,
            settingsRepository = settingsRepository,
            coroutineScope = backgroundScope,
            protectionSource = protectionSource,
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
    }

    /** 微信转存照片（App 转存候选）；[personPhotoCount] 非 null = 在某个人物聚类里。 */
    private fun weChatPhoto(uri: String, sizeBytes: Long, personPhotoCount: Int? = null) = OrganizeItem(
        uri = uri,
        isVideo = false,
        captureDate = NOW - 400L * 24 * 3600 * 1000,
        sizeBytes = sizeBytes,
        relativePath = "Pictures/WeChat/$uri.jpg",
        ocrText = null,
        pixelArea = null,
        labels = null,
        hasFace = false,
        aestheticScore = null,
        faceQualityScore = null,
        personPhotoCount = personPhotoCount,
    )

    /** 扫描会话替身：恒无会话（hub 只看 Config 态）。 */
    private class IdleSession : DedupScanSession {
        override val progress = MutableStateFlow<DedupScanProgress?>(null)

        override fun startScan(config: DedupScanConfig) = Unit

        override fun pauseScan() = Unit

        override fun resumeScan() = Unit

        override fun cancelScan() = Unit
    }

    /** 保护信号源替身：改 [protections] 即触发 hub 重算。 */
    private class FakeProtectionSource(initial: CleanupProtections) : CleanupProtectionSource {
        val protections = MutableStateFlow(initial)

        override fun observeProtections(): Flow<CleanupProtections> = protections

        override suspend fun snapshot(): CleanupProtections = protections.value
    }

    private companion object {
        /** 已命名人物的聚类张数（远超稀缺阈值 3，确保只由 protectedPersonUris 而非自带信号保护）。 */
        const val NAMED_CLUSTER_PHOTOS = 50
        val NOW: Long = System.currentTimeMillis()
    }
}
