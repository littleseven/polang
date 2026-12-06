package com.mamba.picme.data.repository

import com.mamba.picme.domain.person.export.PersonExportPhoto
import com.mamba.picme.domain.person.export.PersonExportPlan
import com.mamba.picme.domain.person.export.PersonExportedMedia

interface PersonExportStorage {
    suspend fun findExisting(
        plan: PersonExportPlan,
        photo: PersonExportPhoto
    ): PersonExportedMedia?

    suspend fun export(
        plan: PersonExportPlan,
        photo: PersonExportPhoto
    ): PersonExportedMedia

    suspend fun list(plan: PersonExportPlan): List<PersonExportedMedia>
}
