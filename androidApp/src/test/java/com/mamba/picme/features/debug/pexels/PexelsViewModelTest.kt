package com.mamba.picme.features.debug.pexels

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException

@OptIn(ExperimentalCoroutinesApi::class)
class PexelsViewModelTest {

    private val api: PexelsApi = mockk()
    private val keyStore: PexelsKeyStore = mockk(relaxUnitFun = true)
    private val imageSaver: PexelsImageSaver = mockk()
    private lateinit var scope: TestScope

    private fun photo(id: Long) = PexelsPhoto(
        id = id,
        src = PexelsSrc(large2x = "https://img/$id/large2x.jpg", medium = "https://img/$id/medium.jpg")
    )

    private fun response(ids: List<Long>, nextPage: String? = "next") =
        PexelsSearchResponse(photos = ids.map(::photo), page = 1, nextPage = nextPage)

    @Before
    fun setUp() {
        scope = TestScope(UnconfinedTestDispatcher())
    }

    private fun newViewModel(): PexelsViewModel = PexelsViewModel(api, keyStore, imageSaver, scope)

    @Test
    fun `startup saveKey search blankSearch and pagination lifecycle`() {
        every { keyStore.getKey() } returns null andThen "key"
        coEvery { api.curated("key", 1) } returns response(listOf(1L, 2L))
        coEvery { api.curated("key", 2) } returns response(listOf(3L), nextPage = null)
        coEvery { api.search("key", "雪山", 1) } returns response(listOf(9L))

        val vm = newViewModel()
        assertEquals(PexelsUiState.NoKey(), vm.uiState.value)

        vm.saveKey("  key  ")
        verify { keyStore.saveKey("  key  ") }
        val loaded = vm.uiState.value as PexelsUiState.Ready
        assertEquals(listOf(1L, 2L), loaded.photos.map { it.id })
        assertFalse(loaded.endReached)

        vm.loadMore()
        val paged = vm.uiState.value as PexelsUiState.Ready
        assertEquals(listOf(1L, 2L, 3L), paged.photos.map { it.id })
        assertTrue(paged.endReached)
        vm.loadMore() // no-op when endReached
        coVerify(exactly = 1) { api.curated("key", 2) }

        vm.search("雪山")
        assertEquals(listOf(9L), (vm.uiState.value as PexelsUiState.Ready).photos.map { it.id })

        vm.search("   ")
        coVerify(exactly = 2) { api.curated("key", 1) }
    }

    @Test
    fun `toggleSelect downloadSelected and downloadBatch save photos and clear selection`() {
        every { keyStore.getKey() } returns "key"
        coEvery { api.curated("key", 1) } returns response(listOf(1L, 2L))
        coEvery { api.curated("key", 2) } returns response(listOf(3L), nextPage = null)
        coEvery { imageSaver.save(any(), any()) } returns true

        val vm = newViewModel()
        vm.toggleSelect(1L)
        assertEquals(setOf(1L), (vm.uiState.value as PexelsUiState.Ready).selectedIds)
        vm.toggleSelect(1L)
        assertTrue((vm.uiState.value as PexelsUiState.Ready).selectedIds.isEmpty())

        vm.toggleSelect(2L)
        vm.downloadSelected()
        coVerify(exactly = 1) { imageSaver.save(2L, "https://img/2/large2x.jpg") }
        val afterSelected = vm.uiState.value as PexelsUiState.Ready
        assertTrue(afterSelected.selectedIds.isEmpty() && !afterSelected.downloading)

        vm.downloadBatch(3)
        coVerify(exactly = 1) { imageSaver.save(1L, any()) }
        coVerify(exactly = 1) { imageSaver.save(3L, any()) }
    }

    @Test
    fun `download events report full and partial success counts`() {
        every { keyStore.getKey() } returns "key"
        coEvery { api.curated("key", 1) } returns response(listOf(1L, 2L))
        coEvery { imageSaver.save(1L, any()) } returns true
        coEvery { imageSaver.save(2L, any()) } returns true andThen false

        val vm = newViewModel()
        val received = mutableListOf<PexelsEvent>()
        scope.launch { vm.events.toList(received) }

        vm.toggleSelect(1L)
        vm.toggleSelect(2L)
        vm.downloadSelected()

        vm.toggleSelect(1L)
        vm.toggleSelect(2L)
        vm.downloadSelected()

        assertEquals(listOf(PexelsEvent.DownloadCompleted(2, 2), PexelsEvent.DownloadCompleted(1, 2)), received)
    }

    @Test
    fun `401 429 and network errors map to expected UI states`() {
        every { keyStore.getKey() } returns "bad"
        coEvery { api.curated("bad", 1) } throws mockk<HttpException> { every { code() } returns 401 }
        assertEquals(PexelsUiState.NoKey(invalidPrevious = true), newViewModel().uiState.value)
        verify { keyStore.clear() }

        every { keyStore.getKey() } returns "key"
        coEvery { api.curated("key", 1) } throws mockk<HttpException> { every { code() } returns 429 }
        assertEquals(PexelsUiState.Error(PexelsErrorKind.RATE_LIMITED), newViewModel().uiState.value)

        coEvery { api.curated("key", 1) } throws java.io.IOException("timeout")
        assertEquals(PexelsUiState.Error(PexelsErrorKind.NETWORK), newViewModel().uiState.value)
    }
}
