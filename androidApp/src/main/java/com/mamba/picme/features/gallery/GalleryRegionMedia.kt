package com.mamba.picme.features.gallery

import com.mamba.picme.agent.core.model.context.MediaAsset
import com.mamba.picme.data.local.MediaDao
import com.mamba.picme.features.gallery.components.toMediaAsset

internal suspend fun loadGalleryRegionMedia(dao: MediaDao, mediaIds: List<Long>?): List<MediaAsset> {
    val ids = mediaIds.orEmpty().distinct()
    if (ids.isEmpty()) return emptyList()
    return ids.chunked(SQLITE_VARIABLE_LIMIT).flatMap { dao.getMediaByIds(it) }
        .map { it.toMediaAsset() }
        .sortedByDescending { it.captureDate }
}

private const val SQLITE_VARIABLE_LIMIT = 999
