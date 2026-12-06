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
    private val viewModel by lazy { PersonExportViewModel(7, "张三", repository) }

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `prepare confirms plan and export reports progress then completes`() = runTest {
        viewModel.prepare()
        advanceUntilIdle()
        assertEquals(repository.plan, (viewModel.state.value as PersonExportUiState.Confirm).plan)

        val gate = CompletableDeferred<Unit>()
        repository.exportHandler = { onProgress ->
            onProgress(PersonExportProgress(1, 2))
            gate.await()
            repository.result
        }
        viewModel.confirmExport()
        advanceUntilIdle()
        assertEquals(1, (viewModel.state.value as PersonExportUiState.Running).processed)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(repository.result, (viewModel.state.value as PersonExportUiState.Completed).result)
    }

    @Test
    fun `empty plan has typed no-photo state`() = runTest {
        repository.plan = repository.plan.copy(photos = emptyList())
        viewModel.prepare()
        advanceUntilIdle()
        assertEquals(PersonExportError.NO_PHOTOS, (viewModel.state.value as PersonExportUiState.Failed).reason)
    }

    @Test
    fun `cancel returns to idle and stops export`() = runTest {
        viewModel.prepare()
        advanceUntilIdle()
        repository.exportHandler = { awaitCancellation() }
        viewModel.confirmExport()

        viewModel.cancel()

        assertTrue(viewModel.state.value is PersonExportUiState.Idle)
    }
    @Test
    fun `edited folder name is used for export`() = runTest {
        viewModel.prepare()
        advanceUntilIdle()
        repository.prepareHandler = { name ->
            repository.plan.copy(
                folderName = name.orEmpty(),
                relativePath = "Pictures/PoLang/Exports/${name}/"
            )
        }

        viewModel.confirmExport("抖音素材")
        advanceUntilIdle()

        assertEquals(listOf("张三", "抖音素材"), repository.requestedNames)
        assertEquals(
            "抖音素材",
            (viewModel.state.value as PersonExportUiState.Completed).result.plan.folderName
        )
    }

    @Test
    fun `blank edited folder name falls back to generated default`() = runTest {
        viewModel.prepare()
        advanceUntilIdle()
        repository.prepareHandler = { name ->
            repository.plan.copy(
                folderName = name.orEmpty(),
                relativePath = "Pictures/PoLang/Exports/${name}/"
            )
        }

        viewModel.confirmExport("  ")
        advanceUntilIdle()

        assertEquals(listOf("张三", "张三"), repository.requestedNames)
        assertEquals(
            "张三",
            (viewModel.state.value as PersonExportUiState.Completed).result.plan.folderName
        )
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
