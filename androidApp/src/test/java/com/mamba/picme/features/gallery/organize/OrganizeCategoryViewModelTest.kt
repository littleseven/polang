package com.mamba.picme.features.gallery.organize

import com.mamba.picme.domain.organize.ClassifiedItem
import com.mamba.picme.domain.organize.OrganizeCategory
import com.mamba.picme.domain.organize.OrganizeConfidence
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
class OrganizeCategoryViewModelTest {

    private fun shot(uri: String, sizeBytes: Long = 1_000_000L) = OrganizeItem(
        uri = uri, isVideo = false, captureDate = 1_000L, sizeBytes = sizeBytes,
        relativePath = "Pictures/Screenshots/", ocrText = null, pixelArea = 12_000_000L,
        labels = null, hasFace = false, aestheticScore = null, faceQualityScore = null,
    )

    private fun photo(uri: String) = shot(uri).copy(relativePath = "DCIM/Camera/")
    private val strongBlur: Float = OrganizeThresholds.BLUR_VARIANCE_LOW * OrganizeThresholds.STRONG_SIGNAL_FACTOR / 2
    private val borderlineBlur: Float = OrganizeThresholds.BLUR_VARIANCE_LOW * (1 + OrganizeThresholds.STRONG_SIGNAL_FACTOR) / 2
    private fun oldCaptureDate(now: Long): Long = now - (OrganizeThresholds.OLD_PHOTO_YEARS + 1) * 365L * 24 * 3600 * 1000
    private fun blurPhoto(uri: String, captureDate: Long, blurScore: Float) = photo(uri).copy(captureDate = captureDate, blurScore = blurScore)
    private fun dupPhoto(uri: String, groupKey: String, groupSize: Int, captureDate: Long = 1_000L) =
        photo(uri).copy(captureDate = captureDate, exactDupGroupSize = groupSize, exactDupGroupKey = groupKey)
    private fun classified(uri: String, confidence: OrganizeConfidence, protectReasons: Set<ProtectReason> = emptySet()) =
        ClassifiedItem(photo(uri), OrganizeCategory.SCREEN_CONTENT, confidence, protectReasons)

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
        category: OrganizeCategory = OrganizeCategory.SCREEN_CONTENT,
    ): OrganizeCategoryViewModel = OrganizeCategoryViewModel(
        category = category,
        organizeRepository = repo.mock,
        trashBackend = backend,
        coroutineScope = TestScope(scope.testScheduler),
        ioDispatcher = StandardTestDispatcher(scope.testScheduler),
    )

    private fun ready(vm: OrganizeCategoryViewModel): OrganizeCategoryUiState.Ready =
        vm.uiState.value as OrganizeCategoryUiState.Ready

    @Test
    fun `init filters dedupes handles empty toggles aiPreselect and toSections splits disjointly`() = runTest {
        val repo = FakeRepo().apply { items = listOf(shot("a"), shot("a"), shot("b"), photo("c")) }
        val vm = viewModel(this, repo, FakeBackend())
        vm.setAiPreselect(false)
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), ready(vm).items.map { it.item.uri })
        assertTrue(ready(vm).selected.isEmpty() && !vm.aiPreselectEnabled.value)

        vm.setAiPreselect(true)
        assertEquals(setOf("a", "b"), ready(vm).selected)

        val emptyVm = viewModel(this, FakeRepo().apply { items = listOf(photo("c")) }, FakeBackend())
        advanceUntilIdle()
        assertTrue(ready(emptyVm).items.isEmpty() && ready(emptyVm).selected.isEmpty() && !ready(emptyVm).trashed)

        val sections = listOf(
            classified("a", OrganizeConfidence.HIGH),
            classified("b", OrganizeConfidence.MEDIUM),
            classified("c", OrganizeConfidence.LOW),
            classified("d", OrganizeConfidence.HIGH, setOf(ProtectReason.OLD_PHOTO)),
            classified("e", OrganizeConfidence.MEDIUM, setOf(ProtectReason.USER_ENGAGED)),
        ).toSections()
        assertEquals(listOf("a"), sections.suggested.map { it.item.uri })
        assertEquals(listOf("b", "c"), sections.review.map { it.item.uri })
        assertEquals(listOf("d", "e"), sections.protectedItems.map { it.item.uri })
    }

    @Test
    fun `preselect toggle and selectAll respect confidence and never select protected items`() = runTest {
        val now = System.currentTimeMillis()
        val repo = FakeRepo().apply {
            items = listOf(
                blurPhoto("high", captureDate = now, blurScore = strongBlur),
                blurPhoto("medium", captureDate = now, blurScore = borderlineBlur),
                blurPhoto("old", captureDate = oldCaptureDate(now), blurScore = strongBlur),
            )
        }
        val vm = viewModel(this, repo, FakeBackend(), OrganizeCategory.LOW_QUALITY_PHOTOS)
        advanceUntilIdle()
        assertEquals(setOf("high"), ready(vm).selected)

        vm.toggle("old")
        assertEquals(setOf("high"), ready(vm).selected)
        vm.toggle("high")
        assertTrue(ready(vm).selected.isEmpty())
        vm.selectAll()
        assertEquals(setOf("high", "medium"), ready(vm).selected)
        vm.deselectAll()
        assertTrue(ready(vm).selected.isEmpty())
    }

    @Test
    fun `duplicates preselect and selectAll keep latest keeper per exact group while selecting keyless similar`() = runTest {
        val repo = FakeRepo().apply {
            items = listOf(
                dupPhoto("d1", "md5a", 3, captureDate = 100L),
                dupPhoto("d2", "md5a", 3, captureDate = 200L),
                dupPhoto("d3", "md5a", 3, captureDate = 300L),
                photo("s1").copy(similarDupGroupSize = 3),
            )
        }
        val vm = viewModel(this, repo, FakeBackend(), OrganizeCategory.DUPLICATES)
        advanceUntilIdle()
        assertEquals(setOf("d1", "d2"), ready(vm).selected)

        vm.deselectAll()
        vm.selectAll()
        assertEquals(setOf("d1", "d2", "s1"), ready(vm).selected)
    }

    @Test
    fun `full trash enters completion state unaffected by aiPreselect and undo restores`() = runTest {
        val repo = FakeRepo().apply { items = listOf(shot("a", 100L), shot("b", 200L)) }
        val backend = FakeBackend()
        val vm = viewModel(this, repo, backend)
        advanceUntilIdle()
        vm.deleteSelected(); advanceUntilIdle()
        val pending = vm.trashController.pendingRequest.value
        assertEquals(listOf("a", "b"), pending?.uris)
        assertEquals(OrganizeCategory.SCREEN_CONTENT.name, pending?.tag)

        backend.trashed.addAll(listOf("a", "b"))
        vm.onTrashResult(ok = true); advanceUntilIdle()
        val completed = ready(vm)
        assertTrue(completed.trashed && completed.items.isEmpty())
        assertEquals(2, completed.trashedCount)
        assertEquals(300L, completed.trashedBytes)
        assertNull(vm.trashController.pendingRequest.value)

        vm.setAiPreselect(true)
        assertTrue(ready(vm).selected.isEmpty())

        vm.undoLastTrash(); advanceUntilIdle()
        assertTrue(vm.trashController.pendingRequest.value?.isRestore ?: false)
        backend.trashed.clear()
        vm.onRestoreResult(ok = true); advanceUntilIdle()
        val restored = ready(vm)
        assertFalse(restored.trashed)
        assertEquals(listOf("a", "b"), restored.items.map { it.item.uri })
        assertEquals(setOf("a", "b"), restored.selected)
        assertEquals(0, restored.trashedCount)
        assertEquals(0L, restored.trashedBytes)
        assertTrue(restored.lastTrashedUris.isEmpty())
    }

    @Test
    fun `partial trash removes only trashed items and user denial leaves list unchanged`() = runTest {
        val repo = FakeRepo().apply { items = listOf(shot("a"), shot("b")) }
        val backend = FakeBackend()
        val vm = viewModel(this, repo, backend)
        advanceUntilIdle()
        vm.deleteSelected(); advanceUntilIdle()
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

        val subsetVm = viewModel(
            this,
            FakeRepo().apply { items = listOf(shot("c"), shot("d")) },
            FakeBackend(),
        )
        advanceUntilIdle()
        subsetVm.toggle("d")
        subsetVm.deleteSelected()
        advanceUntilIdle()
        val subsetPending = subsetVm.trashController.pendingRequest.value
        assertEquals(listOf("c"), subsetPending?.uris)
        assertEquals(OrganizeCategory.SCREEN_CONTENT.name, subsetPending?.tag)
        assertFalse(subsetPending?.isRestore ?: true)
    }
}
