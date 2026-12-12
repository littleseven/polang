package com.mamba.picme.features.gallery.memories

import com.mamba.picme.agent.core.model.context.MediaAsset
import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.local.MediaDao
import com.mamba.picme.data.local.dao.PersonDao
import com.mamba.picme.data.local.entity.PersonEntity
import com.mamba.picme.data.model.MediaEntity
import com.mamba.picme.domain.memories.MemoriesGenerator
import com.mamba.picme.domain.memories.Memory
import com.mamba.picme.domain.memories.MemoryHiddenStore
import com.mamba.picme.domain.memories.MemoryType
import io.mockk.every
import io.mockk.mockk
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MemoriesViewModelTest {

    private val zone: ZoneId = ZoneId.systemDefault()
    private fun at(year: Int, month: Int, day: Int): Long =
        LocalDateTime.of(year, month, day, 12, 0).atZone(zone).toInstant().toEpochMilli()
    private val now: Long = at(2026, 9, 5)

    @Suppress("LongParameterList")
    private fun photo(
        uri: String,
        date: Long,
        score: Float? = null,
        city: String? = null,
        faceId: String? = null,
        hasFace: Boolean = false,
        fileName: String = "$uri.jpg",
        relativePath: String? = null,
        labelsEn: String? = null,
    ) = MediaEntity(
        uri = uri, type = MediaType.PHOTO, captureDate = date, fileName = fileName,
        hasFace = hasFace, aestheticScore = score, city = city, faceId = faceId,
        relativePath = relativePath, labelsEn = labelsEn,
    )

    private fun video(uri: String, date: Long) = MediaEntity(
        uri = uri, type = MediaType.VIDEO, captureDate = date, fileName = "$uri.mp4",
    )

    private class FakeHiddenStore : MemoryHiddenStore {
        val hidden = MutableStateFlow<Set<String>>(emptySet())
        override val ids: Flow<Set<String>> = hidden
        override suspend fun hide(id: String) {
            hidden.value = hidden.value + id
        }
    }

    private class FakeData {
        val media = MutableStateFlow<List<MediaEntity>>(emptyList())
        val persons = MutableStateFlow<List<PersonEntity>>(emptyList())
        val mediaDao: MediaDao = mockk { every { getAllMedia() } answers { media } }
        val personDao: PersonDao = mockk { every { observeAll() } answers { persons } }
    }

    private fun viewModel(
        scope: TestScope,
        data: FakeData,
        hiddenStore: FakeHiddenStore = FakeHiddenStore(),
    ): MemoriesViewModel = MemoriesViewModel(
        mediaDao = data.mediaDao,
        personDao = data.personDao,
        hiddenStore = hiddenStore,
        ioDispatcher = StandardTestDispatcher(scope.testScheduler),
        coroutineScope = TestScope(scope.testScheduler),
        nowMs = { now },
    )

    private fun TestScope.collectMemories(vm: MemoriesViewModel): MutableList<List<Memory>> {
        val values = mutableListOf<List<Memory>>()
        TestScope(testScheduler).launch { vm.memories.collect { values += it } }
        return values
    }

    private fun recentPhotos(count: Int, score: Float = 7f): List<MediaEntity> =
        (1..count).map { index -> photo("r$index", at(2026, 9, 1), score = score + index / 100f) }

    private fun onThisDayPhotos(count: Int = MemoriesGenerator.MIN_ON_THIS_DAY): List<MediaEntity> =
        (1..count).map { index -> photo("otd$index", at(2023, 9, 5), score = 8f) }

    @Test
    fun `recent highlights filter screenshots videos and old unscored photos and rank people and scenery first`() = runTest {
        val data = FakeData()
        val vm = viewModel(this, data)
        val values = collectMemories(vm)

        // Screenshots filtered out
        data.media.value = recentPhotos(4) + listOf(
            photo("path-screen", at(2026, 9, 2), score = 10f, relativePath = "DCIM/Screenshots/"),
            photo("name-screen", at(2026, 9, 3), score = 10f, fileName = "Screenshot_20260903_com.example.app.jpg"),
        )
        advanceUntilIdle()
        assertTrue(values.last().isEmpty())

        // Old unscored photos produce nothing
        data.media.value = (1..8).map { photo("old$it", at(2020, 3, 10)) }
        advanceUntilIdle()
        assertTrue(values.last().isEmpty())

        // Videos excluded; people & scenery ranked ahead of higher-scored plain photos
        data.media.value = listOf(
            photo("other", at(2026, 9, 1), score = 10f),
            photo("scenery", at(2026, 9, 1), score = 4f, labelsEn = """["landscape"]"""),
            photo("person", at(2026, 9, 1), score = 3f, hasFace = true),
            photo("person-scenery", at(2026, 9, 1), score = 2f, hasFace = true, labelsEn = """{"scene":"mountains"}"""),
            photo("pad1", at(2026, 9, 1), score = 1f),
            photo("pad2", at(2026, 9, 1), score = 0f),
            video("v1", at(2026, 9, 2)),
        )
        advanceUntilIdle()
        val memory = values.last().single { it.type == MemoryType.RECENT_HIGHLIGHTS }
        assertEquals(listOf("person-scenery", "scenery", "person", "other", "pad1", "pad2"), memory.itemUris)
    }

    @Test
    fun `named persons produce person memories and assetsByUri tracks reactive updates and deletions`() = runTest {
        val data = FakeData()
        val vm = viewModel(this, data)
        val memories = collectMemories(vm)
        val assets = mutableListOf<Map<String, MediaAsset>>()
        TestScope(testScheduler).launch { vm.assetsByUri.collect { assets += it } }
        advanceUntilIdle()
        assertTrue(memories.last().isEmpty())

        data.media.value = (1..6).map { photo("mom$it", at(2026, 6, 10), faceId = "11") } +
            (1..6).map { photo("anon$it", at(2026, 6, 11), faceId = "22") } +
            (1..6).map { photo("self$it", at(2026, 6, 12), faceId = "33") } +
            video("v1", at(2026, 9, 2))
        data.persons.value = listOf(
            PersonEntity(personId = 11L, name = "Mom"),
            PersonEntity(personId = 22L, name = null),
            PersonEntity(personId = 33L, name = "Me", isSelf = true),
        )
        advanceUntilIdle()

        val personMemory = memories.last().single()
        assertEquals(MemoryType.PERSON, personMemory.type)
        assertEquals("Mom", personMemory.label)
        assertEquals("person:11", personMemory.id)
        assertEquals(6, personMemory.hitCount)
        assertTrue(personMemory.itemUris.all { it.startsWith("mom") })
        assertEquals(MediaType.VIDEO, assets.last().getValue("v1").type)

        data.media.value = recentPhotos(6)
        advanceUntilIdle()
        assertTrue("v1" !in assets.last())
    }

    @Test
    fun `hideMemory removes from carousel persists id and remains resolvable via getMemory`() = runTest {
        val data = FakeData().apply { media.value = onThisDayPhotos() }
        val store = FakeHiddenStore()
        val vm = viewModel(this, data, store)
        val values = collectMemories(vm)
        advanceUntilIdle()
        val memory = values.last().single()
        assertEquals(MemoryType.ON_THIS_DAY, memory.type)

        vm.hideMemory(memory.id)
        advanceUntilIdle()
        assertTrue(values.last().isEmpty())
        assertTrue(store.hidden.value.contains(memory.id))
        assertEquals(memory, vm.getMemory(memory.id))
        assertNull(vm.getMemory("on_this_day:01-01"))
    }
}
