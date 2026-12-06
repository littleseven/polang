package com.mamba.picme.data.repository

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.mamba.picme.domain.person.export.PersonExportPhoto
import com.mamba.picme.domain.person.export.PersonExportPlan
import com.mamba.picme.domain.person.export.PersonExportedMedia
import com.mamba.picme.domain.person.export.personExportFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal fun personExportSortOrder(limitOne: Boolean): String =
    if (limitOne) {
        "${MediaStore.Images.Media._ID} DESC"
    } else {
        "${MediaStore.Images.Media.DATE_TAKEN} DESC, ${MediaStore.Images.Media.DATE_ADDED} DESC"
    }

@Suppress("DEPRECATION")
class MediaStorePersonExportStorage(
    private val context: Context
) : PersonExportStorage {
    private val resolver = context.contentResolver

    override suspend fun findExisting(
        plan: PersonExportPlan,
        photo: PersonExportPhoto
    ): PersonExportedMedia? = withContext(Dispatchers.IO) {
        val displayName = personExportFileName(photo.sourceMediaId, photo.sourceFileName)
        val selection: String
        val args: Array<String>
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            selection = "${MediaStore.Images.Media.RELATIVE_PATH} = ? AND " +
                "${MediaStore.Images.Media.DISPLAY_NAME} = ? AND " +
                "${MediaStore.Images.Media.IS_PENDING} = 0"
            args = arrayOf(plan.relativePath, displayName)
        } else {
            selection = "${MediaStore.Images.Media.DATA} = ?"
            args = arrayOf(File(legacyDirectory(plan), displayName).absolutePath)
        }
        query(selection, args, limitOne = true).firstOrNull()
    }

    override suspend fun export(
        plan: PersonExportPlan,
        photo: PersonExportPhoto
    ): PersonExportedMedia = withContext(Dispatchers.IO) {
        val displayName = personExportFileName(photo.sourceMediaId, photo.sourceFileName)
        val sourceUri = Uri.parse(photo.sourceUri)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(
                MediaStore.Images.Media.MIME_TYPE,
                resolver.getType(sourceUri) ?: "image/jpeg"
            )
            if (photo.captureDate > 0) {
                put(MediaStore.Images.Media.DATE_TAKEN, photo.captureDate)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, plan.relativePath)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            } else {
                val directory = legacyDirectory(plan)
                if (!directory.exists() && !directory.mkdirs()) {
                    throw IOException("Cannot create export directory")
                }
                put(MediaStore.Images.Media.DATA, File(directory, displayName).absolutePath)
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val itemUri = resolver.insert(collection, values)
            ?: throw IOException("Cannot create exported media")
        var completed = false
        try {
            val input = resolver.openInputStream(sourceUri)
                ?: throw IOException("Cannot read source media")
            input.use { source ->
                val output = resolver.openOutputStream(itemUri, "w")
                    ?: throw IOException("Cannot write exported media")
                output.use { outputStream -> source.copyTo(outputStream) }
            }
            val publish = ContentValues().apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                if (photo.captureDate > 0) {
                    put(MediaStore.Images.Media.DATE_TAKEN, photo.captureDate)
                }
            }
            if (resolver.update(itemUri, publish, null, null) != 1) {
                throw IOException("Cannot publish exported media")
            }
            completed = true
            PersonExportedMedia(itemUri.toString(), displayName, photo.captureDate)
        } finally {
            if (!completed) {
                resolver.delete(itemUri, null, null)
            }
        }
    }

    override suspend fun list(plan: PersonExportPlan): List<PersonExportedMedia> =
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                query(
                    "${MediaStore.Images.Media.RELATIVE_PATH} = ? AND " +
                        "${MediaStore.Images.Media.IS_PENDING} = 0",
                    arrayOf(plan.relativePath)
                )
            } else {
                val directoryPrefix = legacyDirectory(plan).absolutePath
                    .replace("\\", "\\\\")
                    .replace("%", "\\%")
                    .replace("_", "\\_")
                query(
                    "${MediaStore.Images.Media.DATA} LIKE ? ESCAPE '\\'",
                    arrayOf("$directoryPrefix/%")
                )
            }
        }

    private fun query(
        selection: String,
        args: Array<String>,
        limitOne: Boolean = false
    ): List<PersonExportedMedia> {
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.DATA
        )
        val sortOrder = personExportSortOrder(limitOne)
        val items = mutableListOf<PersonExportedMedia>()
        resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            args,
            sortOrder
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val takenIndex = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
            val addedIndex = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
            while (cursor.moveToNext()) {
                val uri = ContentUris.withAppendedId(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    cursor.getLong(idIndex)
                )
                items += cursor.toExportedMedia(uri, nameIndex, takenIndex, addedIndex)
                if (limitOne) break
            }
        }
        return items
    }

    private fun Cursor.toExportedMedia(
        uri: Uri,
        nameIndex: Int,
        takenIndex: Int,
        addedIndex: Int
    ): PersonExportedMedia {
        val taken = if (takenIndex >= 0 && !isNull(takenIndex)) getLong(takenIndex) else 0L
        val added = if (addedIndex >= 0 && !isNull(addedIndex)) getLong(addedIndex) * 1000 else 0L
        return PersonExportedMedia(
            uri = uri.toString(),
            displayName = getString(nameIndex),
            captureDate = if (taken > 0) taken else added
        )
    }

    private fun legacyDirectory(plan: PersonExportPlan): File {
        val pictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        return File(pictures, "PoLang/Exports/${plan.folderName}")
    }
}
