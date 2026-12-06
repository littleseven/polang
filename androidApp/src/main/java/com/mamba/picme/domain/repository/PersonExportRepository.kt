package com.mamba.picme.domain.repository

import com.mamba.picme.domain.person.export.PersonExportPlan
import com.mamba.picme.domain.person.export.PersonExportProgress
import com.mamba.picme.domain.person.export.PersonExportResult

interface PersonExportRepository {
    suspend fun prepare(personId: Long, personName: String?): PersonExportPlan

    suspend fun export(
        plan: PersonExportPlan,
        onProgress: (PersonExportProgress) -> Unit
    ): PersonExportResult
}
