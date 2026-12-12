package com.mamba.picme.features.chat.mcp

import com.mamba.picme.data.repository.McpAppArtifactRepository
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.mcp.PhotoMapLinks
import com.mamba.picme.features.gallery.GalleryViewFilter
import com.mamba.picme.features.gallery.GalleryViewRequest

object PhotoMapActions {
    fun isLocalRegionLink(part: MessagePart.InteractiveApp, url: String): Boolean =
        part.serverId == "polang" && PhotoMapLinks.regionId(url) != null

    suspend fun galleryRequest(
        part: MessagePart.InteractiveApp,
        url: String,
        repository: McpAppArtifactRepository,
    ): GalleryViewRequest? {
        if (!isLocalRegionLink(part, url)) return null
        val regionId = PhotoMapLinks.regionId(url) ?: return null
        val region = repository.readPhotoRegion(part, regionId) ?: return null
        return GalleryViewRequest(filter = GalleryViewFilter.REGION, mediaIds = region.mediaIds)
    }
}
