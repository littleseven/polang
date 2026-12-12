package com.mamba.picme.features.gallery.organize

import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.OrganizeItem
import com.mamba.picme.domain.organize.OrganizeThresholds
import com.mamba.picme.domain.organize.ProtectReason
import com.mamba.picme.domain.repository.OrganizeRepository
import com.mamba.picme.domain.trash.TrashBackend
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OrganizeSourceViewModelTest {

    private fun wechatItem(uri: String, sizeBytes: Long = 1_000_000L, captureDate: Long = 1_000L) =
        OrganizeItem(
            uri = uri, isVideo = false, captureDate = captureDate, sizeBytes = sizeBytes,
            relativePath = "Android/data/com.tencent.mm/MicroMsg/attachment/",
            ocrText = null, pixelArea = 12_000_000L, labels = null,
            hasFace = false, aestheticScore = null, faceQualityScore = null,
        )

    private fun cameraItem(uri: String) = wechatItem(uri).copy(relativePath = "DCIM/Camera/")
    private fun screenshotItem(uri: String) = wechatItem(uri).copy(relativePath = "Pictures/Screenshots/")
    private val strongBlur: Float = OrganizeThresholds.BLUR_VARIANCE_LOW * OrganizeThresholds.STRONG_SIGNAL_FACTOR / 2
    private fun oldCaptureDate(now: Long): Long = now - (OrganizeThresholds.OLD_PHOTO_YEARS + 1) * 365L * 24 * 3600 * 1000
    private fun wechatBlur(uri: String, captureDate: Long) = wechatItem(uri).copy(captureDate = captureDate, blurScore = strongBlur)

    private class FakeBackend : TrashBackend {
        override val isSupported: Boolean = true
        val trashed = mutableSetOf<String>()
        override fun buildTrashToken(uris: List<String>): Any = "trash-token"
        override fun buildRestoreToken(uris: List<String>): Any = "restore-token"
        override fun queryExisting(uris: List<String>): List<String> = uris.filter { it !in trashed }
        override suspend fun trySilentTrash(uris: List<String>): List<String>? = null
    }

    private class FakeRepo {
        var items: List<OrganizeItem> = emptyList()
        val mock: OrganizeRepository = mockk { coEvery { loadItems() } answers { items } }
    }

    private fun viewModel(
        scope: TestScope,
        repo: FakeRepo,
        backend: FakeBackend,
        source: AppSource = AppSource.WECHAT,
    ): OrganizeSourceViewModel = OrganizeSourceViewModel(
        source = source,
        organizeRepository = repo.mock,
        trashBackend = backend,
        coroutineScope = TestScope(scope.testScheduler),
        ioDispatcher = StandardTestDispatcher(scope.testScheduler),
    )

    private fun ready(vm: OrganizeSourceViewModel): OrganizeSourceUiState.Ready =
        vm.uiState.value as OrganizeSourceUiState.Ready

    @Test
    fun `init filters target source includes videos dedupes uris starts unselected and handles empty`() = runTest {
        val repo = FakeRepo().apply {
            items = listOf(
                wechatItem("w1"),
                wechatItem("w1"),
                wechatItem("w2").copy(isVideo = true),
                cameraItem("c1"),
                screenshotItem("s1"),
                wechatItem("o1").copy(relativePath = "Pictures/random/"),
            )
        }
        val vm = viewModel(this, repo, FakeBackend())
        advanceUntilIdle()
        val state = ready(vm)
        assertEquals(listOf("w1", "w2"), state.items.map { it.item.uri })
        assertTrue(state.items[1].item.isVideo)
        assertTrue(state.selected.isEmpty())
        assertTrue(state.items.none { it.isProtected })

        val emptyVm = viewModel(this, FakeRepo().apply { items = listOf(cameraItem("c1")) }, FakeBackend())
        advanceUntilIdle()
        val emptyState = ready(emptyVm)
        assertTrue(emptyState.items.isEmpty() && emptyState.selected.isEmpty() && !emptyState.trashed)
    }

    @Test
    fun `protected entries cannot be selected or deleted and toSourceSections splits by date`() = runTest {
        val now = System.currentTimeMillis()
        val repo = FakeRepo().apply {
            items = listOf(wechatBlur("old", captureDate = oldCaptureDate(now)), wechatItem("plain"))
        }
        val vm = viewModel(this, repo, FakeBackend())
        advanceUntilIdle()
        val protected = ready(vm).items.first { it.item.uri == "old" }
        assertTrue(protected.isProtected)
        assertEquals(setOf(ProtectReason.OLD_PHOTO), protected.protectReasons)

        vm.toggle("old")
        assertTrue(ready(vm).selected.isEmpty())
        vm.toggle("plain")
        assertEquals(setOf("plain"), ready(vm).selected)
        vm.toggle("plain")
        assertTrue(ready(vm).selected.isEmpty())

        vm.toggle("plain")
        vm.deleteSelected()
        advanceUntilIdle()
        val pending = vm.trashController.pendingRequest.value
        assertEquals(listOf("plain"), pending?.uris)
        assertEquals(AppSource.WECHAT.name, pending?.tag)
        assertFalse(pending?.isRestore ?: true)

        val entries = listOf(
            SourceEntry(wechatItem("a", captureDate = 100L), emptySet()),
            SourceEntry(wechatItem("b", captureDate = 300L), emptySet()),
            SourceEntry(wechatItem("c", captureDate = 200L), emptySet()),
            SourceEntry(wechatItem("p1", captureDate = 500L), setOf(ProtectReason.SCARCE_PERSON)),
            SourceEntry(wechatItem("p2", captureDate = 400L), setOf(ProtectReason.OLD_PHOTO)),
        )
        val sections = entries.toSourceSections()
        assertEquals(listOf("b", "c", "a"), sections.recentFirst.map { it.item.uri })
        assertEquals(listOf("p1", "p2"), sections.protectedItems.map { it.item.uri })
    }

    @Test
    fun `full trash enters completion state and undo restores grid`() = runTest {
        val repo = FakeRepo().apply {
            items = listOf(wechatItem("a", sizeBytes = 100L), wechatItem("b", sizeBytes = 200L))
        }
        val backend = FakeBackend()
        val vm = viewModel(this, repo, backend)
        advanceUntilIdle()
        vm.toggle("a"); vm.toggle("b"); vm.deleteSelected(); advanceUntilIdle()
        backend.trashed.addAll(listOf("a", "b"))
        vm.onTrashResult(ok = true); advanceUntilIdle()

        val state = ready(vm)
        assertTrue(state.trashed && state.items.isEmpty())
        assertEquals(2, state.trashedCount)
        assertEquals(300L, state.trashedBytes)
        assertEquals(listOf("a", "b"), state.lastTrashedUris)
        assertNull(vm.trashController.pendingRequest.value)

        vm.undoLastTrash(); advanceUntilIdle()
        assertTrue(vm.trashController.pendingRequest.value?.isRestore ?: false)
        backend.trashed.clear()
        vm.onRestoreResult(ok = true); advanceUntilIdle()
        val restored = ready(vm)
        assertFalse(restored.trashed)
        assertEquals(listOf("a", "b"), restored.items.map { it.item.uri })
        assertTrue(restored.selected.isEmpty())
        assertEquals(0, restored.trashedCount)
    }

    @Test
    fun `partial trash keeps remaining items and user denial leaves list unchanged`() = runTest {
        val repo = FakeRepo().apply { items = listOf(wechatItem("a"), wechatItem("b")) }
        val backend = FakeBackend()
        val vm = viewModel(this, repo, backend)
        advanceUntilIdle()
        vm.toggle("a"); vm.toggle("b"); vm.deleteSelected(); advanceUntilIdle()
        vm.onTrashResult(ok = false); advanceUntilIdle()
        assertEquals(listOf("a", "b"), ready(vm).items.map { it.item.uri })
        assertEquals(setOf("a", "b"), ready(vm).selected)

        vm.deleteSelected(); advanceUntilIdle()
        backend.trashed.add("a")
        vm.onTrashResult(ok = true); advanceUntilIdle()
        val state = ready(vm)
        assertFalse(state.trashed)
        assertEquals(listOf("b"), state.items.map { it.item.uri })
        assertEquals(setOf("b"), state.selected)
        assertTrue(vm.trashController.partialNotice.value)
    }
}
