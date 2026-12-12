package com.mamba.picme.features.person

import com.mamba.picme.domain.person.export.PersonExportPhoto
import com.mamba.picme.domain.person.export.PersonExportPlan
import com.mamba.picme.domain.person.export.PersonExportProgress
import com.mamba.picme.domain.person.export.PersonExportResult
import com.mamba.picme.domain.repository.PersonExportRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PersonExportViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val repository = FakePersonExportRepository()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `prepare progress complete and custom or blank folder names`() = runTest {
        val vm = PersonExportViewModel(7, "张三", repository)
        vm.prepare()
        advanceUntilIdle()
        assertEquals(repository.plan, (vm.state.value as PersonExportUiState.Confirm).plan)

        val gate = CompletableDeferred<Unit>()
        repository.exportHandler = { onProgress ->
            onProgress(PersonExportProgress(1, 2))
            gate.await()
            repository.result
        }
        vm.confirmExport()
        advanceUntilIdle()
        assertEquals(1, (vm.state.value as PersonExportUiState.Running).processed)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(repository.result, (vm.state.value as PersonExportUiState.Completed).result)

        repository.exportHandler = { repository.result }
        repository.prepareHandler = { name ->
            repository.plan.copy(folderName = name.orEmpty(), relativePath = "Pictures/PoLang/Exports/${name}/")
        }
        val customVm = PersonExportViewModel(7, "张三", repository)
        customVm.prepare(); advanceUntilIdle()
        customVm.confirmExport("抖音素材"); advanceUntilIdle()
        assertEquals("抖音素材", (customVm.state.value as PersonExportUiState.Completed).result.plan.folderName)

        val blankVm = PersonExportViewModel(7, "张三", repository)
        blankVm.prepare(); advanceUntilIdle()
        blankVm.confirmExport("  "); advanceUntilIdle()
        assertEquals("张三", (blankVm.state.value as PersonExportUiState.Completed).result.plan.folderName)
    }

    @Test
    fun `empty plan fails with NO_PHOTOS and cancel returns to idle`() = runTest {
        val cancelVm = PersonExportViewModel(7, "张三", repository)
        cancelVm.prepare(); advanceUntilIdle()
        repository.exportHandler = { awaitCancellation() }
        cancelVm.confirmExport()
        cancelVm.cancel()
        assertTrue(cancelVm.state.value is PersonExportUiState.Idle)

        repository.plan = repository.plan.copy(photos = emptyList())
        val emptyVm = PersonExportViewModel(7, "张三", repository)
        emptyVm.prepare(); advanceUntilIdle()
        assertEquals(PersonExportError.NO_PHOTOS, (emptyVm.state.value as PersonExportUiState.Failed).reason)
    }
}

private class FakePersonExportRepository : PersonExportRepository {
    var plan = PersonExportPlan(
        7,
        "张三",
        "Pictures/PoLang/Exports/张三/",
        photos = listOf(
            PersonExportPhoto(1, "content://1", "1.jpg", 1000),
            PersonExportPhoto(2, "content://2", "2.jpg", 2000)
        )
    )
    var result = PersonExportResult(plan, 1, 0, 0, emptyList())
    var exportHandler: suspend ((PersonExportProgress) -> Unit) -> PersonExportResult = { result }
    val requestedNames = mutableListOf<String?>()
    var prepareHandler: (String?) -> PersonExportPlan = { plan }

    override suspend fun prepare(personId: Long, personName: String?): PersonExportPlan {
        requestedNames += personName
        return prepareHandler(personName)
    }

    override suspend fun export(
        plan: PersonExportPlan,
        onProgress: (PersonExportProgress) -> Unit
    ): PersonExportResult = exportHandler(onProgress).copy(plan = plan)
}
