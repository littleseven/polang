package com.mamba.picme.data.repository

import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.core.common.Logger
import com.mamba.picme.data.local.dao.PersonDao
import com.mamba.picme.domain.person.export.PERSON_EXPORT_ROOT
import com.mamba.picme.domain.person.export.PersonExportPhoto
import com.mamba.picme.domain.person.export.PersonExportPlan
import com.mamba.picme.domain.person.export.PersonExportProgress
import com.mamba.picme.domain.person.export.PersonExportResult
import com.mamba.picme.domain.person.export.personExportFolderName
import com.mamba.picme.domain.repository.PersonExportRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class PersonExportRepositoryImpl(
    private val personDao: PersonDao,
    private val storage: PersonExportStorage
) : PersonExportRepository {
    private val exportMutex = Mutex()

    override suspend fun prepare(personId: Long, personName: String?): PersonExportPlan {
        val photos = personDao.getMediaByPerson(personId)
            .filter { media -> media.type == MediaType.PHOTO }
            .map { media ->
                PersonExportPhoto(
                    sourceMediaId = media.id,
                    sourceUri = media.uri,
                    sourceFileName = media.fileName,
                    captureDate = media.captureDate
                )
            }
        val trimmedName = personName?.trim().orEmpty()
        val hasCollision = trimmedName.isNotEmpty() &&
            personDao.countOtherPersonsWithExactName(personId, trimmedName) > 0
        val folderName = personExportFolderName(personId, trimmedName, hasCollision)
        return PersonExportPlan(
            personId = personId,
            folderName = folderName,
            relativePath = "$PERSON_EXPORT_ROOT$folderName/",
            photos = photos
        )
    }

    override suspend fun export(
        plan: PersonExportPlan,
        onProgress: (PersonExportProgress) -> Unit
    ): PersonExportResult = exportMutex.withLock {
        var exported = 0
        var skipped = 0
        var failed = 0
        plan.photos.forEachIndexed { index, photo ->
            try {
                if (storage.findExisting(plan, photo) != null) {
                    skipped++
                } else {
                    storage.export(plan, photo)
                    exported++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++
                Logger.e("PersonExport", "Export item failed: ${photo.sourceMediaId}", e)
            }
            onProgress(PersonExportProgress(processed = index + 1, total = plan.totalCount))
        }
        PersonExportResult(
            plan = plan,
            exportedCount = exported,
            skippedCount = skipped,
            failedCount = failed,
            items = storage.list(plan)
        )
    }
}
