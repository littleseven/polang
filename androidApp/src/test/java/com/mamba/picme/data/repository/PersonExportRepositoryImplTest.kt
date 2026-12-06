package com.mamba.picme.data.repository

import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.data.local.dao.PersonDao
import com.mamba.picme.data.model.MediaEntity
import com.mamba.picme.domain.person.export.PersonExportPhoto
import com.mamba.picme.domain.person.export.PersonExportPlan
import com.mamba.picme.domain.person.export.PersonExportedMedia
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PersonExportRepositoryImplTest {
    private val dao = mockk<PersonDao>()
    private val storage = FakePersonExportStorage()
    private val repository = PersonExportRepositoryImpl(dao, storage)

    @Test
    fun `plan uses only cluster photos and disambiguates duplicate names`() = runTest {
        coEvery { dao.getMediaByPerson(7) } returns listOf(
            media(1, MediaType.PHOTO),
            media(2, MediaType.VIDEO),
            media(3, MediaType.PHOTO)
        )
        coEvery { dao.countOtherPersonsWithExactName(7, "张三") } returns 1

        val plan = repository.prepare(7, "张三")

        assertEquals("张三-7", plan.folderName)
        assertEquals(listOf(1L, 3L), plan.photos.map { photo -> photo.sourceMediaId })
        assertEquals("Pictures/PoLang/Exports/张三-7/", plan.relativePath)
    }

    @Test
    fun `existing outputs are skipped and failures do not stop later photos`() = runTest {
        val plan = planOfThreePhotos()
        storage.existing += 1L
        storage.failures += 2L

        val progress = mutableListOf<Int>()
        val result = repository.export(plan) { item -> progress += item.processed }

        assertEquals(1, result.exportedCount)
        assertEquals(1, result.skippedCount)
        assertEquals(1, result.failedCount)
        assertEquals(listOf(2L, 3L), storage.attemptedSourceIds)
        assertEquals(listOf(1, 2, 3), progress)
        assertEquals(2, result.items.size)
    }

    @Test(expected = CancellationException::class)
    fun `cancellation is not swallowed as an item failure`() = runTest {
        storage.cancellation = CancellationException("stop")
        repository.export(planOfThreePhotos()) { }
    }

    private suspend fun planOfThreePhotos(): PersonExportPlan {
        coEvery { dao.getMediaByPerson(7) } returns listOf(
            media(1, MediaType.PHOTO),
            media(2, MediaType.PHOTO),
            media(3, MediaType.PHOTO)
        )
        coEvery { dao.countOtherPersonsWithExactName(7, "张三") } returns 0
        return repository.prepare(7, "张三")
    }

    private fun media(id: Long, type: MediaType) = MediaEntity(
        id = id,
        uri = "content://media/$id",
        type = type,
        captureDate = 1000L + id,
        fileName = "$id.jpg"
    )
}

private class FakePersonExportStorage : PersonExportStorage {
    val existing = mutableSetOf<Long>()
    val failures = mutableSetOf<Long>()
    var cancellation: CancellationException? = null
    val attemptedSourceIds = mutableListOf<Long>()
    private val written = mutableMapOf<Long, PersonExportedMedia>()

    override suspend fun findExisting(
        plan: PersonExportPlan,
        photo: PersonExportPhoto
    ): PersonExportedMedia? = written[photo.sourceMediaId]
        ?: if (photo.sourceMediaId in existing) exported(photo) else null

    override suspend fun export(
        plan: PersonExportPlan,
        photo: PersonExportPhoto
    ): PersonExportedMedia {
        attemptedSourceIds += photo.sourceMediaId
        cancellation?.let { error -> throw error }
        if (photo.sourceMediaId in failures) throw IOException("write failed")
        return exported(photo).also { media -> written[photo.sourceMediaId] = media }
    }

    override suspend fun list(plan: PersonExportPlan): List<PersonExportedMedia> =
        (existing + written.keys).distinct().sorted().map { id ->
            PersonExportedMedia("content://exported/$id", "$id.jpg", 1000L + id)
        }

    private fun exported(photo: PersonExportPhoto) = PersonExportedMedia(
        uri = "content://exported/${photo.sourceMediaId}",
        displayName = "${photo.sourceMediaId}.jpg",
        captureDate = photo.captureDate
    )
}
