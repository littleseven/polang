package com.mamba.picme.domain.person.export

const val PERSON_EXPORT_ROOT = "Pictures/PoLang/Exports/"
private const val MAX_FOLDER_CODE_POINTS = 48
private val unsafeFolderCharacters = Regex("[/\\\\:*?\"<>|\\p{Cntrl}]")
private val safeExtension = Regex("[A-Za-z0-9]{1,5}")

data class PersonExportPhoto(
    val sourceMediaId: Long,
    val sourceUri: String,
    val sourceFileName: String,
    val captureDate: Long
)

data class PersonExportPlan(
    val personId: Long,
    val folderName: String,
    val relativePath: String,
    val photos: List<PersonExportPhoto>
) {
    val totalCount: Int get() = photos.size
}

data class PersonExportedMedia(
    val uri: String,
    val displayName: String,
    val captureDate: Long
)

data class PersonExportResult(
    val plan: PersonExportPlan,
    val exportedCount: Int,
    val skippedCount: Int,
    val failedCount: Int,
    val items: List<PersonExportedMedia>
)

data class PersonExportProgress(
    val processed: Int,
    val total: Int
)

fun personExportFolderName(
    personId: Long,
    proposedName: String?,
    hasNameCollision: Boolean = false
): String {
    val sanitized = proposedName.orEmpty()
        .trim()
        .replace(unsafeFolderCharacters, "_")
        .trimEnd('.', ' ')
        .takeUnless { name -> name.isBlank() || name == "." || name == ".." }
        ?: "Person-$personId"
    val suffix = if (hasNameCollision) "-$personId" else ""
    return sanitized.limitCodePoints(MAX_FOLDER_CODE_POINTS - suffix.length) + suffix
}

fun personExportFileName(sourceMediaId: Long, sourceFileName: String): String {
    val extension = sourceFileName.substringAfterLast('.', "")
        .takeIf { extension -> extension.matches(safeExtension) }
        ?.let { extension -> ".$extension" }
        ?: ".jpg"
    return "PoLang_$sourceMediaId$extension"
}

fun isPersonExportPath(path: String): Boolean {
    val normalized = path.replace('\\', '/').trimStart('/')
    val root = PERSON_EXPORT_ROOT.trimEnd('/')
    return normalized.startsWith("$root/") || normalized.contains("/$root/")
}

private fun String.limitCodePoints(limit: Int): String {
    val count = codePointCount(0, length)
    if (count <= limit) return this
    return substring(0, offsetByCodePoints(0, limit))
}
