package com.mamba.picme.features.chat

import com.mamba.picme.agent.core.model.context.MediaAsset
import com.mamba.picme.agent.core.model.context.MediaType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatPhotoPickerViewModelTest {

    private fun asset(id: Long) = MediaAsset(
        id = id,
        uri = "content://media/external/images/media/$id",
        type = MediaType.PHOTO,
        captureDate = 0L,
        fileName = "img$id.jpg"
    )

    @Test
    fun `search debounces non-blank queries clears on blank and skips when unavailable`() = runTest {
        val fake = listOf(asset(1), asset(2))
        val calls = mutableListOf<String>()
        val vm = ChatPhotoPickerViewModel(
            search = { q -> calls.add(q); if (q == "cat") fake else emptyList() },
            searchAvailable = true,
            coroutineScope = backgroundScope
        )
        vm.setQuery("")
        advanceTimeBy(300); advanceUntilIdle()
        assertTrue(calls.isEmpty() && vm.results.value.isEmpty() && !vm.isSearching.value)

        vm.setQuery("cat")
        advanceTimeBy(300); advanceUntilIdle()
        assertEquals(fake, vm.results.value)
        assertFalse(vm.isSearching.value)

        vm.setQuery("")
        advanceTimeBy(300); advanceUntilIdle()
        assertTrue(vm.results.value.isEmpty())

        val unavailableCalls = mutableListOf<String>()
        val unavailableVm = ChatPhotoPickerViewModel(
            search = { q -> unavailableCalls.add(q); emptyList() },
            searchAvailable = false,
            coroutineScope = backgroundScope
        )
        unavailableVm.setQuery("cat")
        advanceTimeBy(300); advanceUntilIdle()
        assertTrue(unavailableCalls.isEmpty())
    }
}
